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
    const val RUN_SCRIPT = "$ENGINE_DIR/run_qemu.sh"
    const val DEFAULT_ISO = "/sdcard/Download/Win11_ARM64.iso"
    const val MONITOR_PORT = 4444
    const val VNC_PORT = 5900

    fun runSu(cmd: String): Pair<Int, String> {
        return try {
            val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            val code = p.waitFor()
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
        val script = """
            set -e
            mkdir -p $ENGINE_DIR/bin $ENGINE_DIR/lib $ENGINE_DIR/share $BYPASS_DIR
            TP="/data/data/com.termux/files/usr"
            TH="/data/data/com.termux/files/home"
            if [ ! -x "$ENGINE_DIR/bin/qemu-system-aarch64" ]; then
              cp -f "${'$'}TP/bin/qemu-system-aarch64" "$ENGINE_DIR/bin/"
              cp -f "${'$'}TP/bin/qemu-img" "$ENGINE_DIR/bin/" 2>/dev/null || true
              chmod 755 "$ENGINE_DIR/bin/"*
            fi
            if [ ! -f "$ENGINE_DIR/lib/.copied" ]; then
              cp -a "${'$'}TP/lib/"*.so* "$ENGINE_DIR/lib/" 2>/dev/null || true
              touch "$ENGINE_DIR/lib/.copied"
            fi
            if [ ! -d "$ENGINE_DIR/share/qemu" ]; then
              cp -a "${'$'}TP/share/qemu" "$ENGINE_DIR/share/"
            fi
            UEFI_SRC=${'$'}(ls "${'$'}TP/share/qemu/edk2-aarch64-code.fd" "${'$'}TP/share/qemu/"*aarch64*.fd 2>/dev/null | head -n 1)
            [ -n "${'$'}UEFI_SRC" ] && cp -f "${'$'}UEFI_SRC" "$UEFI_PATH"
            if [ ! -f "$VIRTIO_PATH" ] && [ -f "${'$'}TH/Win11VM/virtio-win.iso" ]; then
              cp -f "${'$'}TH/Win11VM/virtio-win.iso" "$VIRTIO_PATH"
            fi
            if [ ! -f "$DISK_PATH" ]; then
              if [ -f "${'$'}TH/Win11VM/win11.qcow2" ]; then
                cp -f "${'$'}TH/Win11VM/win11.qcow2" "$DISK_PATH"
              else
                LD_LIBRARY_PATH="$ENGINE_DIR/lib" "$ENGINE_DIR/bin/qemu-img" create -f qcow2 "$DISK_PATH" 40G
              fi
            fi
            cat << 'XML' > "$BYPASS_DIR/autounattend.xml"
<?xml version="1.0" encoding="utf-8"?>
<unattend xmlns="urn:schemas-microsoft-com:unattend">
  <settings pass="windowsPE">
    <component name="Microsoft-Windows-Setup" processorArchitecture="arm64" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS" xmlns:wcm="http://schemas.microsoft.com/WMIConfig/2002/State">
      <RunSynchronous>
        <RunSynchronousCommand wcm:action="add"><Order>1</Order><Path>reg add HKLM\SYSTEM\Setup\LabConfig /v BypassTPMCheck /t REG_DWORD /d 1 /f</Path></RunSynchronousCommand>
        <RunSynchronousCommand wcm:action="add"><Order>2</Order><Path>reg add HKLM\SYSTEM\Setup\LabConfig /v BypassSecureBootCheck /t REG_DWORD /d 1 /f</Path></RunSynchronousCommand>
        <RunSynchronousCommand wcm:action="add"><Order>3</Order><Path>reg add HKLM\SYSTEM\Setup\LabConfig /v BypassRAMCheck /t REG_DWORD /d 1 /f</Path></RunSynchronousCommand>
        <RunSynchronousCommand wcm:action="add"><Order>4</Order><Path>reg add HKLM\SYSTEM\Setup\LabConfig /v BypassCPUCheck /t REG_DWORD /d 1 /f</Path></RunSynchronousCommand>
        <RunSynchronousCommand wcm:action="add"><Order>5</Order><Path>reg add HKLM\SYSTEM\Setup\LabConfig /v BypassStorageCheck /t REG_DWORD /d 1 /f</Path></RunSynchronousCommand>
      </RunSynchronous>
    </component>
  </settings>
</unattend>
XML
            cat << 'BAT' > "$BYPASS_DIR/bypass.bat"
@echo off
reg add HKLM\SYSTEM\Setup\LabConfig /v BypassTPMCheck /t REG_DWORD /d 1 /f
reg add HKLM\SYSTEM\Setup\LabConfig /v BypassSecureBootCheck /t REG_DWORD /d 1 /f
reg add HKLM\SYSTEM\Setup\LabConfig /v BypassRAMCheck /t REG_DWORD /d 1 /f
reg add HKLM\SYSTEM\Setup\LabConfig /v BypassCPUCheck /t REG_DWORD /d 1 /f
reg add HKLM\SYSTEM\Setup\LabConfig /v BypassStorageCheck /t REG_DWORD /d 1 /f
echo DONE! Close CMD and click Back -> Next.
BAT
            device_config set_sync_disabled_for_tests persistent 2>/dev/null || true
            device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null || true
            echo "ENGINE_READY"
        """.trimIndent()
        val res = runSu(script)
        return Pair(res.second.contains("ENGINE_READY"), res.second)
    }

    fun startQemu(isoPath: String, ramMb: Int, cpuCores: Int, loadSnapshot: Boolean): Pair<Boolean, String> {
        val snapArg = if (loadSnapshot) "-loadvm quickboot" else ""
        val script = """
            pkill -9 -f "[q]emu-system-aarch64" 2>/dev/null || true
            rm -f "$LOG_PATH" "$PID_PATH"
            sync
            echo 3 > /proc/sys/vm/drop_caches 2>/dev/null || true
            for g in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do
              echo performance > "${'$'}g" 2>/dev/null || true
            done

            cat << 'SH' > "$RUN_SCRIPT"
#!/system/bin/sh
export LD_LIBRARY_PATH="$ENGINE_DIR/lib"
export QEMU_AUDIO_DRV=none
VIO=""
if [ -f "$VIRTIO_PATH" ]; then
  VIO="-device usb-storage,drive=vio -drive if=none,id=vio,format=raw,media=cdrom,file=$VIRTIO_PATH"
fi
"$ENGINE_DIR/bin/qemu-system-aarch64" \
  -L "$ENGINE_DIR/share/qemu" \
  -M virt \
  -accel tcg,thread=multi,tb-size=256 \
  -cpu max,pauth-impdef=on \
  -smp $cpuCores -m $ramMb \
  -bios "$UEFI_PATH" \
  -boot menu=on \
  -device ramfb \
  -device qemu-xhci -device usb-kbd -device usb-tablet \
  -netdev user,id=net0 -device e1000e,netdev=net0 \
  -drive file="$DISK_PATH",if=virtio,format=qcow2,cache=unsafe,aio=threads \
  -device usb-storage,drive=winiso -drive if=none,id=winiso,format=raw,media=cdrom,cache=writeback,aio=threads,file="$isoPath" \
  -device usb-storage,drive=bypass -drive if=none,id=bypass,format=raw,file=fat:rw:$BYPASS_DIR \
  ${'$'}VIO \
  $snapArg \
  -vnc 127.0.0.1:0 \
  -monitor tcp:127.0.0.1:$MONITOR_PORT,server,nowait > "$LOG_PATH" 2>&1 &
QPID=${'$'}!
echo "${'$'}QPID" > "$PID_PATH"
renice -n -15 -p "${'$'}QPID" 2>/dev/null || true
echo -1000 > "/proc/${'$'}QPID/oom_score_adj" 2>/dev/null || true
SH
            chmod 755 "$RUN_SCRIPT"
            nohup sh "$RUN_SCRIPT" >/dev/null 2>&1 &
            sleep 2
            if [ -f "$PID_PATH" ] && kill -0 ${'$'}(cat "$PID_PATH") 2>/dev/null; then
              echo "STARTED_PID=${'$'}(cat "$PID_PATH")"
            else
              echo "FAILED: ${'$'}(cat "$LOG_PATH" 2>/dev/null | tail -n 10)"
            fi
        """.trimIndent()
        val res = runSu(script)
        return Pair(res.second.contains("STARTED_PID="), res.second)
    }

    fun stopQemu() {
        sendMonitorCmd("quit")
        runSu("pkill -9 -f \"[q]emu-system-aarch64\" 2>/dev/null || true; rm -f \"$PID_PATH\"")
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

    fun readLogTail(): String = runSu("tail -n 25 \"$LOG_PATH\" 2>/dev/null || echo 'No log yet.'").second
}
