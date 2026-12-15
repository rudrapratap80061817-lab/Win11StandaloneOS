package com.rudra.win11os

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.*
import androidx.core.app.NotificationCompat

class VmForegroundService : Service() {
    companion object {
        const val CHANNEL_ID = "win11_vm_channel"
        const val NOTIF_ID = 1101
        const val ACTION_START = "START_VM"
        const val ACTION_STOP = "STOP_VM"
        const val EXTRA_ISO = "iso"
        const val EXTRA_RAM = "ram"
        const val EXTRA_CORES = "cores"
        const val EXTRA_SNAP = "snap"
    }

    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var monitorRunning = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Win11 VM Engine", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            monitorRunning = false
            VmState.isRunning = false
            Thread { RootEngine.stopQemu() }.start()
            cleanupSelf()
            return START_NOT_STICKY
        }

        if (monitorRunning) return START_NOT_STICKY

        val iso = intent?.getStringExtra(EXTRA_ISO) ?: RootEngine.DEFAULT_ISO
        val ram = intent?.getIntExtra(EXTRA_RAM, 3072) ?: 3072
        val cores = intent?.getIntExtra(EXTRA_CORES, 4) ?: 4
        val snap = intent?.getBooleanExtra(EXTRA_SNAP, false) ?: false

        val notif = buildNotification("Starting Win11 Engine...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Win11OS::VmWakeLock").apply { acquire() }

        VmState.isRunning = true
        VmState.phase = "Booting QEMU + UEFI..."
        VmState.progressPct = 5
        VmState.etaText = "Calculating..."
        VmState.lastError = ""
        VmState.elapsedSec = 0

        monitorRunning = true
        Thread {
            val (ok, msg) = RootEngine.startQemu(iso, ram, cores, snap)
            if (!ok) {
                VmState.isRunning = false
                VmState.phase = "Failed to start"
                VmState.lastError = msg
                VmState.etaText = "Error"
                updateNotification("VM Failed: check log")
                monitorRunning = false
                cleanupSelf()
                return@Thread
            }

            val startMs = System.currentTimeMillis()
            var unpackDoneSec = -1L
            val targetUnpackMb = 740L
            val kernelInitSec = 150L
            var downCount = 0

            while (monitorRunning) {
                val sec = (System.currentTimeMillis() - startMs) / 1000L
                VmState.elapsedSec = sec

                if (!snap && sec in 5..45) {
                    RootEngine.sendMonitorCmd("sendkey ret")
                }

                val (up, readMb, ramMb) = RootEngine.readStats()
                if (!up) {
                    downCount++
                    if (downCount >= 3) {
                        VmState.isRunning = false
                        VmState.phase = "VM Stopped"
                        VmState.lastError = RootEngine.readLogTail()
                        VmState.etaText = "Stopped"
                        break
                    }
                } else {
                    downCount = 0
                    VmState.readMb = readMb
                    VmState.ramMb = ramMb

                    if (snap) {
                        val pct = minOf(100, (sec * 100 / 12).toInt())
                        VmState.progressPct = pct
                        VmState.phase = if (pct < 100) "Resuming Snapshot..." else "Windows Ready!"
                        val left = maxOf(0L, 12L - sec)
                        VmState.etaText = if (left > 0) "~${left}s left" else "Ready!"
                    } else if (readMb < targetUnpackMb) {
                        val unpackPct = (readMb * 65 / targetUnpackMb).toInt().coerceIn(5, 65)
                        VmState.progressPct = unpackPct
                        VmState.phase = "Unpacking boot.wim (${readMb}/${targetUnpackMb} MB)"
                        val rate = if (sec > 3 && readMb > 50) readMb.toDouble() / sec.toDouble() else 12.0
                        val remUnpack = ((targetUnpackMb - readMb) / maxOf(rate, 2.0)).toLong()
                        VmState.etaText = formatEta(remUnpack + kernelInitSec)
                    } else {
                        if (unpackDoneSec < 0) unpackDoneSec = sec
                        val kElapsed = sec - unpackDoneSec
                        val kPct = 65 + (kElapsed * 35 / kernelInitSec).toInt().coerceIn(0, 35)
                        VmState.progressPct = kPct
                        val rem = maxOf(0L, kernelInitSec - kElapsed)
                        if (rem > 0) {
                            VmState.phase = "Starting Windows Kernel & Setup..."
                            VmState.etaText = formatEta(rem)
                        } else {
                            VmState.phase = "Windows Active"
                            VmState.etaText = "Ready!"
                        }
                    }
                    updateNotification("${VmState.progressPct}% • ${VmState.phase} • RAM ${VmState.ramMb}MB")
                }

                val sleepMs = if (sec < 50) 2000L else 4000L
                try { Thread.sleep(sleepMs) } catch (_: Exception) { break }
            }
            monitorRunning = false
            cleanupSelf()
        }.start()

        return START_NOT_STICKY
    }

    private fun formatEta(sec: Long): String {
        val m = sec / 60
        val s = sec % 60
        return if (m > 0) "~${m}m ${s}s left" else "~${s}s left"
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, VmDisplayActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, VmForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Win11 OS v2.1 (Protected)")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop VM", stopIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    private fun cleanupSelf() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        monitorRunning = false
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
