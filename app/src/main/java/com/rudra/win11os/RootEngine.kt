package com.rudra.win11os

import java.net.Socket

object RootEngine {
    const val ENGINE_DIR = "/data/local/tmp/win11_engine"
    const val BYPASS_DIR = "$ENGINE_DIR/bypass"
    const val DISK_PATH = "$ENGINE_DIR/win11.qcow2"
    const val VIRTIO_PATH = "$ENGINE_DIR/virtio-win.iso"
    const val UEFI_PATH = "$ENGINE_DIR/edk2-aarch64-code.fd"
    const val LOG_PATH = "$ENGINE_DIR/qemu.log"
    const val PID_PATH = "$ENGINE_DIR/qemu.pid"
    const val DEFAULT_ISO = "/sdcard/Download/Win11_ARM64.iso"
    const val MONITOR_PORT = 4444
    const val VNC_PORT = 5900

    fun runSu(cmd: String): Pair<Int, String> {
        return try {
            val p = ProcessBuilder("su", "-mm", "-c", cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            val code = p.waitFor()
            if (code != 0 && (out.contains("unknown", true) || out.contains("invalid", true) || out.contains("usage", true))) {
                val p2 = ProcessBuilder("su", "-mm", "-c", cmd).redirectErrorStream(true).start()
                val out2 = p2.inputStream.bufferedReader().readText()
                return Pair(p2.waitFor(), out2.trim())
            }
            Pair(code, out.trim())
        } catch (e: Exception) {
            Pair(-1, e.message ?: "su failed")
        }
    }

    fun hasRoot(): Boolean = runSu("id").second.contains("uid=0")

    fun isEngineReady(): Boolean {
        val r = runSu("[ -x $ENGINE_DIR/bin/qemu-system-aarch64 ] && [ -f $UEFI_PATH ] && echo OK")
        return r.second.contains("OK")
    }

    fun prepareEngine(): Pair<Boolean, String> {
        if (isEngineReady()) return Pair(true, "Engine already ready!")
        return Pair(false, "Run the Termux copy command once to copy QEMU + UEFI.")
    }

    fun startQemu(isoPath: String, ramMb: Int, cpuCores: Int, loadSnapshot: Boolean): Pair<Boolean, String> {
        val snapArg = if (loadSnapshot) "-loadvm quickboot" else ""
        val cmd = buildString {
            append("pkill -9 -f '[q]emu-system-aarch64' 2>/dev/null || true; ")
            append("rm -f $LOG_PATH $PID_PATH; ")
            append("sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null || true; ")
            append("export LD_LIBRARY_PATH=$ENGINE_DIR/lib:/data/data/com.termux/files/usr/lib; ")
            append("export QEMU_AUDIO_DRV=none; ")
            append("VIO=''; [ -f $VIRTIO_PATH ] && VIO='-device usb-storage,drive=vio -drive if=none,id=vio,format=raw,media=cdrom,file=$VIRTIO_PATH'; ")
            append("$ENGINE_DIR/bin/qemu-system-aarch64 ")
            append("-L $ENGINE_DIR/share/qemu ")
            append("-M virt ")
            append("-accel tcg,thread=multi,tb-size=256 ")
            append("-cpu max,pauth-impdef=on ")
            append("-smp $cpuCores -m $ramMb ")
            append("-bios $UEFI_PATH ")
            append("-boot menu=on ")
            append("-device ramfb ")
            append("-device qemu-xhci -device usb-kbd -device usb-tablet ")
            append("-netdev user,id=net0 -device e1000e,netdev=net0 ")
            append("-drive file=$DISK_PATH,if=virtio,format=qcow2,cache=unsafe,aio=threads ")
            append("-device usb-storage,drive=winiso -drive if=none,id=winiso,format=raw,media=cdrom,cache=writeback,aio=threads,file=$isoPath ")
            append("-device usb-storage,drive=bypass -drive if=none,id=bypass,format=raw,file=fat:rw:$BYPASS_DIR ")
            append("\$VIO $snapArg ")
            append("-vnc 127.0.0.1:0 ")
            append("-monitor tcp:127.0.0.1:$MONITOR_PORT,server,nowait ")
            append("</dev/null >$LOG_PATH 2>&1 & ")
            append("QPID=\$!; echo \$QPID > $PID_PATH; ")
            append("renice -n -15 -p \$QPID 2>/dev/null || true; ")
            append("echo -1000 > /proc/\$QPID/oom_score_adj 2>/dev/null || true; ")
            append("sleep 2; ")
            append("if kill -0 \$QPID 2>/dev/null; then echo STARTED_PID=\$QPID; else echo FAILED:; cat $LOG_PATH 2>/dev/null; fi")
        }
        val res = runSu(cmd)
        return Pair(res.second.contains("STARTED_PID="), res.second)
    }

    fun stopQemu() {
        sendMonitorCmd("quit")
        runSu("pkill -9 -f '[q]emu-system-aarch64' 2>/dev/null || true; rm -f $PID_PATH")
    }

    fun sendMonitorCmd(cmd: String): Boolean {
        return try {
            Socket("127.0.0.1", MONITOR_PORT).use { s ->
                s.soTimeout = 1000
                val out = s.getOutputStream()
                out.write("$cmd\n".toByteArray())
                out.flush()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun readStats(): Triple<Boolean, Long, Long> {
        val out = runSu(
            "P=\$(cat $PID_PATH 2>/dev/null); " +
            "if [ -n \"\$P\" ] && kill -0 \"\$P\" 2>/dev/null; then " +
            "  R=\$(awk '/read_bytes:/ {print \$2}' /proc/\$P/io 2>/dev/null); " +
            "  M=\$(awk '/VmRSS:/ {print \$2}' /proc/\$P/status 2>/dev/null); " +
            "  echo \"UP \${R:-0} \${M:-0}\"; " +
            "else echo \"DOWN 0 0\"; fi"
        ).second
        val parts = out.split(" ")
        if (parts.size >= 3 && parts[0] == "UP") {
            val readMb = (parts[1].toLongOrNull() ?: 0L) / 1048576L
            val ramMb = (parts[2].toLongOrNull() ?: 0L) / 1024L
            return Triple(true, readMb, ramMb)
        }
        return Triple(false, 0L, 0L)
    }

    fun readLogTail(): String = runSu("tail -n 25 $LOG_PATH 2>/dev/null || echo 'No log yet.'").second
}
