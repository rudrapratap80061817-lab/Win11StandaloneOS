package com.rudra.win11os

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private lateinit var tvChecks: TextView
    private lateinit var tvStatus: TextView
    private lateinit var pbMain: ProgressBar
    private lateinit var etIso: EditText
    private lateinit var spRam: Spinner
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            pbMain.progress = VmState.progressPct
            if (VmState.isRunning) {
                tvStatus.text = "LIVE: ${VmState.progressPct}% • ${VmState.phase}\nETA: ${VmState.etaText} | RAM: ${VmState.ramMb} MB | Unpacked: ${VmState.readMb} MB"
            } else if (VmState.lastError.isNotEmpty()) {
                tvStatus.text = "Last Log:\n${VmState.lastError}"
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#0B1020")) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 48, 36, 48)
        }

        root.addView(TextView(this).apply {
            text = "Win11 Standalone OS v2.0"
            textSize = 24f
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Anti-Crash Service • Auto-Bypass • Auto-Internet • Live ETA"
            textSize = 12f
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(0, 6, 0, 24)
        })

        tvChecks = TextView(this).apply {
            setBackgroundColor(Color.parseColor("#131B33"))
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 13f
            setPadding(24, 24, 24, 24)
            text = "Checking system..."
        }
        root.addView(tvChecks)

        pbMain = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            setPadding(0, 20, 0, 6)
        }
        root.addView(pbMain)

        tvStatus = TextView(this).apply {
            setTextColor(Color.parseColor("#86EFAC"))
            textSize = 13f
            setPadding(0, 8, 0, 20)
            text = "Status: Ready"
        }
        root.addView(tvStatus)

        etIso = EditText(this).apply {
            setText(RootEngine.DEFAULT_ISO)
            setTextColor(Color.WHITE)
            hint = "Windows 11 ARM64 ISO path"
        }
        root.addView(etIso)

        spRam = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("2048 MB (Ultra-Safe Min)", "2560 MB (Safe)", "3072 MB (Max)"))
        }
        root.addView(spRam)

        fun addBtn(title: String, bgHex: String, onClick: () -> Unit) {
            val b = Button(this).apply {
                text = title
                setBackgroundColor(Color.parseColor(bgHex))
                setTextColor(Color.WHITE)
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.topMargin = 18
                layoutParams = lp
                setOnClickListener { onClick() }
            }
            root.addView(b)
        }

        addBtn("1. Prepare Standalone Engine (One-Time)", "#2563EB") {
            tvStatus.text = "Copying QEMU + UEFI + Bypass XML..."
            Thread {
                val (ok, msg) = RootEngine.prepareEngine()
                runOnUiThread {
                    tvStatus.text = if (ok) "Engine Ready! Ab Boot dabao." else "Error: $msg"
                    refreshChecks()
                }
            }.start()
        }

        addBtn("2. Grant Full Storage Access", "#334155") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                Toast.makeText(this, "Storage access already granted!", Toast.LENGTH_SHORT).show()
            }
        }

        addBtn("3. Install / Boot Windows 11 (In-App Display)", "#16A34A") {
            launchVm(false)
        }

        addBtn("4. Fast Resume Snapshot (10s Direct Desktop)", "#0D9488") {
            launchVm(true)
        }

        addBtn("Open Live Display", "#4F46E5") {
            startActivity(Intent(this, VmDisplayActivity::class.java))
        }

        addBtn("View QEMU Log", "#475569") {
            Thread {
                val log = RootEngine.readLogTail()
                runOnUiThread { tvStatus.text = log }
            }.start()
        }

        addBtn("Stop VM", "#DC2626") {
            startService(Intent(this, VmForegroundService::class.java).apply { action = VmForegroundService.ACTION_STOP })
            tvStatus.text = "VM Stopped."
        }

        root.addView(TextView(this).apply {
            text = "\nDrivers inside virtio-win.iso:\n• Storage (Setup Disk Screen): viostor\\w11\\ARM64\\\n• Internet: Auto-enabled via Intel e1000e (backup: NetKVM\\w11\\ARM64\\)"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
        })

        scroll.addView(root)
        setContentView(scroll)
        refreshChecks()
        handler.post(tick)
    }

    private fun launchVm(snap: Boolean) {
        val ram = when (spRam.selectedItemPosition) {
            1 -> 2560
            2 -> 3072
            else -> 2048
        }
        val i = Intent(this, VmForegroundService::class.java).apply {
            action = VmForegroundService.ACTION_START
            putExtra(VmForegroundService.EXTRA_ISO, etIso.text.toString().trim())
            putExtra(VmForegroundService.EXTRA_RAM, ram)
            putExtra(VmForegroundService.EXTRA_CORES, 4)
            putExtra(VmForegroundService.EXTRA_SNAP, snap)
        }
        ContextCompat.startForegroundService(this, i)
        startActivity(Intent(this, VmDisplayActivity::class.java))
    }

    private fun refreshChecks() {
        Thread {
            val rootOk = RootEngine.hasRoot()
            val engOk = RootEngine.isEngineReady()
            val storageOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true
            runOnUiThread {
                tvChecks.text = buildString {
                    appendLine("${if (rootOk) "✅" else "❌"} Root Access (Anti-Crash + CPU Boost)")
                    appendLine("${if (engOk) "✅" else "⚠️"} Standalone QEMU + UEFI Engine")
                    appendLine("✅ TPM 2.0 / 4GB RAM / Secure Boot Bypass XML")
                    appendLine("${if (storageOk) "✅" else "⚠️"} Storage Access & Auto-Internet (e1000e)")
                }.trim()
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        refreshChecks()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }
}
