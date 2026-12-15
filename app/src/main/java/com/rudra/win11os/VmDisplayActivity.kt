package com.rudra.win11os

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.*
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity

class VmDisplayActivity : AppCompatActivity() {
    private lateinit var vncView: VncDisplayView
    private lateinit var tvOverlay: TextView
    private lateinit var pbOverlay: ProgressBar
    private var client: VncClient? = null
    private val handler = Handler(Looper.getMainLooper())

    private val uiTick = object : Runnable {
        override fun run() {
            pbOverlay.progress = VmState.progressPct
            tvOverlay.text = if (VmState.lastError.isNotEmpty() && !VmState.isRunning) {
                "ERROR: ${VmState.lastError.take(140)}"
            } else {
                "${VmState.progressPct}% • ${VmState.phase} • ${VmState.etaText} | RAM ${VmState.ramMb}MB | ${VmState.vncStatus}"
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B1020"))
        }

        val bar = HorizontalScrollView(this).apply { setBackgroundColor(Color.parseColor("#131B33")) }
        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(8, 8, 8, 8) }

        fun addBtn(label: String, onClick: () -> Unit) {
            val b = Button(this).apply {
                text = label
                textSize = 11f
                setPadding(18, 6, 18, 6)
                setOnClickListener { onClick() }
            }
            btnRow.addView(b)
        }

        addBtn("Keyb") {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
        }
        addBtn("Enter") { Thread { RootEngine.sendMonitorCmd("sendkey ret") }.start() }
        addBtn("Shift+F10") { Thread { RootEngine.sendMonitorCmd("sendkey shift-f10") }.start() }
        addBtn("R-Click") {
            vncView.rightClickMode = !vncView.rightClickMode
            Toast.makeText(this, "Right-Click: ${vncView.rightClickMode}", Toast.LENGTH_SHORT).show()
        }
        addBtn("Save Snap") {
            Toast.makeText(this, "Saving quickboot snapshot...", Toast.LENGTH_SHORT).show()
            Thread { RootEngine.sendMonitorCmd("savevm quickboot") }.start()
        }
        addBtn("Reset") { Thread { RootEngine.sendMonitorCmd("system_reset") }.start() }
        addBtn("Stop") {
            startService(Intent(this, VmForegroundService::class.java).apply { action = VmForegroundService.ACTION_STOP })
            finish()
        }

        bar.addView(btnRow)
        root.addView(bar)

        pbOverlay = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        root.addView(pbOverlay)

        tvOverlay = TextView(this).apply {
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 11f
            setPadding(16, 4, 16, 6)
            text = "Connecting..."
        }
        root.addView(tvOverlay)

        vncView = VncDisplayView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            onPointer = { x, y, m -> client?.sendPointer(x, y, m) }
        }
        root.addView(vncView)
        setContentView(root)

        client = VncClient(
            onStatus = { st -> VmState.vncStatus = st },
            onFrame = { bmp, _, _ -> vncView.updateFrame(bmp) }
        ).also { it.start() }

        handler.post(uiTick)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val sym = when (keyCode) {
            KeyEvent.KEYCODE_ENTER -> 0xFF0D
            KeyEvent.KEYCODE_DEL -> 0xFF08
            KeyEvent.KEYCODE_ESCAPE -> 0xFF1B
            KeyEvent.KEYCODE_TAB -> 0xFF09
            else -> event.unicodeChar
        }
        if (sym > 0) {
            client?.sendKey(sym, true)
            client?.sendKey(sym, false)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        handler.removeCallbacks(uiTick)
        client?.stop()
        super.onDestroy()
    }
}
