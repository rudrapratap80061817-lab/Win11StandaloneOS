package com.rudra.win11os

import android.graphics.Bitmap
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket

class VncClient(
    private val host: String = "127.0.0.1",
    private val port: Int = RootEngine.VNC_PORT,
    private val onStatus: (String) -> Unit,
    private val onFrame: (Bitmap, Int, Int) -> Unit
) {
    @Volatile private var running = false
    private var socket: Socket? = null
    private var out: BufferedOutputStream? = null
    private val writeLock = Any()

    @Volatile var fbWidth = 800
    @Volatile var fbHeight = 600
    private var bitmap: Bitmap? = null

    fun start() {
        running = true
        Thread {
            while (running) {
                try {
                    onStatus("Connecting VNC...")
                    val s = Socket()
                    s.connect(InetSocketAddress(host, port), 2000)
                    s.tcpNoDelay = true
                    socket = s
                    val dis = DataInputStream(s.getInputStream())
                    val bos = BufferedOutputStream(s.getOutputStream())
                    out = bos

                    val ver = ByteArray(12)
                    dis.readFully(ver)
                    synchronized(writeLock) {
                        bos.write("RFB 003.008\n".toByteArray())
                        bos.flush()
                    }

                    val numSec = dis.readUnsignedByte()
                    if (numSec == 0) throw Exception("Server rejected")
                    val secTypes = ByteArray(numSec)
                    dis.readFully(secTypes)
                    synchronized(writeLock) {
                        bos.write(1)
                        bos.flush()
                    }
                    val secRes = dis.readInt()
                    if (secRes != 0) throw Exception("Auth failed")

                    synchronized(writeLock) {
                        bos.write(1)
                        bos.flush()
                    }

                    fbWidth = dis.readUnsignedShort()
                    fbHeight = dis.readUnsignedShort()
                    skipExact(dis, 16)
                    val nameLen = dis.readInt()
                    if (nameLen > 0) skipExact(dis, nameLen)

                    bitmap = Bitmap.createBitmap(fbWidth, fbHeight, Bitmap.Config.ARGB_8888)
                    sendSetPixelFormat()
                    sendSetEncodings()
                    sendUpdateRequest(false, 0, 0, fbWidth, fbHeight)
                    onStatus("Live ${fbWidth}x${fbHeight}")

                    var frames = 0L
                    while (running) {
                        val msgType = dis.readUnsignedByte()
                        when (msgType) {
                            0 -> {
                                dis.readUnsignedByte()
                                val numRects = dis.readUnsignedShort()
                                var resized = false
                                for (i in 0 until numRects) {
                                    val rx = dis.readUnsignedShort()
                                    val ry = dis.readUnsignedShort()
                                    val rw = dis.readUnsignedShort()
                                    val rh = dis.readUnsignedShort()
                                    val enc = dis.readInt()
                                    if (enc == -223) {
                                        fbWidth = maxOf(1, rw)
                                        fbHeight = maxOf(1, rh)
                                        bitmap = Bitmap.createBitmap(fbWidth, fbHeight, Bitmap.Config.ARGB_8888)
                                        resized = true
                                        onStatus("Live ${fbWidth}x${fbHeight}")
                                    } else if (enc == 0) {
                                        val count = rw * rh
                                        val raw = ByteArray(count * 4)
                                        dis.readFully(raw)
                                        val pixels = IntArray(count)
                                        var idx = 0
                                        var p = 0
                                        while (p < count) {
                                            val b = raw[idx].toInt() and 0xFF
                                            val g = raw[idx + 1].toInt() and 0xFF
                                            val r = raw[idx + 2].toInt() and 0xFF
                                            pixels[p] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                                            idx += 4
                                            p++
                                        }
                                        val bmp = bitmap
                                        if (bmp != null && rx + rw <= bmp.width && ry + rh <= bmp.height) {
                                            bmp.setPixels(pixels, 0, rw, rx, ry, rw, rh)
                                        }
                                    }
                                }
                                frames++
                                VmState.vncFrames = frames
                                bitmap?.let { onFrame(it, fbWidth, fbHeight) }
                                sendUpdateRequest(!resized, 0, 0, fbWidth, fbHeight)
                            }
                            1 -> {
                                dis.readUnsignedByte()
                                dis.readUnsignedShort()
                                val count = dis.readUnsignedShort()
                                skipExact(dis, count * 6)
                            }
                            2 -> {}
                            3 -> {
                                skipExact(dis, 3)
                                val len = dis.readInt()
                                if (len > 0) skipExact(dis, len)
                            }
                            else -> break
                        }
                    }
                } catch (_: Exception) {
                    onStatus(if (VmState.isRunning) "Waiting for Display..." else "VM Stopped")
                    try { socket?.close() } catch (_: Exception) {}
                    try { Thread.sleep(1500) } catch (_: Exception) { break }
                }
            }
        }.start()
    }

    fun stop() {
        running = false
        try { socket?.close() } catch (_: Exception) {}
    }

    private fun skipExact(dis: DataInputStream, n: Int) {
        val buf = ByteArray(minOf(n, 4096))
        var rem = n
        while (rem > 0) {
            val c = minOf(rem, buf.size)
            dis.readFully(buf, 0, c)
            rem -= c
        }
    }

    private fun sendSetPixelFormat() {
        val msg = byteArrayOf(
            0, 0, 0, 0,
            32, 24, 0, 1,
            0, 255.toByte(), 0, 255.toByte(), 0, 255.toByte(),
            16, 8, 0,
            0, 0, 0
        )
        synchronized(writeLock) { out?.write(msg); out?.flush() }
    }

    private fun sendSetEncodings() {
        val msg = byteArrayOf(
            2, 0, 0, 2,
            0, 0, 0, 0,
            (-1).toByte(), (-1).toByte(), (-1).toByte(), 33
        )
        synchronized(writeLock) { out?.write(msg); out?.flush() }
    }

    private fun sendUpdateRequest(inc: Boolean, x: Int, y: Int, w: Int, h: Int) {
        val msg = byteArrayOf(
            3, if (inc) 1 else 0,
            (x shr 8).toByte(), x.toByte(),
            (y shr 8).toByte(), y.toByte(),
            (w shr 8).toByte(), w.toByte(),
            (h shr 8).toByte(), h.toByte()
        )
        synchronized(writeLock) { out?.write(msg); out?.flush() }
    }

    fun sendPointer(x: Int, y: Int, mask: Int) {
        val cx = x.coerceIn(0, maxOf(0, fbWidth - 1))
        val cy = y.coerceIn(0, maxOf(0, fbHeight - 1))
        val msg = byteArrayOf(
            5, mask.toByte(),
            (cx shr 8).toByte(), cx.toByte(),
            (cy shr 8).toByte(), cy.toByte()
        )
        Thread {
            try { synchronized(writeLock) { out?.write(msg); out?.flush() } } catch (_: Exception) {}
        }.start()
    }

    fun sendKey(keysym: Int, down: Boolean) {
        val msg = byteArrayOf(
            4, if (down) 1 else 0, 0, 0,
            (keysym shr 24).toByte(), (keysym shr 16).toByte(),
            (keysym shr 8).toByte(), keysym.toByte()
        )
        Thread {
            try { synchronized(writeLock) { out?.write(msg); out?.flush() } } catch (_: Exception) {}
        }.start()
    }
}
