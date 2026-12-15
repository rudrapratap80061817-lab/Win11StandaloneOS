package com.rudra.win11os

object VmState {
    @Volatile var isRunning = false
    @Volatile var phase = "Idle"
    @Volatile var progressPct = 0
    @Volatile var readMb = 0L
    @Volatile var ramMb = 0L
    @Volatile var elapsedSec = 0L
    @Volatile var etaText = "--"
    @Volatile var vncStatus = "Waiting for VM..."
    @Volatile var vncFrames = 0L
    @Volatile var lastError = ""
}
