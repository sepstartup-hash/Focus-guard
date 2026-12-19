package com.example

import kotlinx.coroutines.flow.MutableStateFlow

object DebugState {
    val isServiceConnected = MutableStateFlow(false)
    val lastEventTime = MutableStateFlow("")
    val currentPackage = MutableStateFlow("")
    val shortsDetectedCount = MutableStateFlow(0)
    val timerUpdates = MutableStateFlow(0)
    val dbWrites = MutableStateFlow(0)
    val blockTriggers = MutableStateFlow(0)
    val isCurrentlyShorts = MutableStateFlow(false)
    val lastUiDump = MutableStateFlow("")
    val detectionReason = MutableStateFlow("None")
    val timerRunning = MutableStateFlow(false)
    val lastTimerTick = MutableStateFlow("")
    val dbConfigStatus = MutableStateFlow("")
    val settingsLockActive = MutableStateFlow(false)
    val settingsSessionUnlocked = MutableStateFlow(false)

    // Video Lecture & Study Detection state
    val studyDetectedState = MutableStateFlow("Idle")
    val studyTimerProgressSeconds = MutableStateFlow(0)
    val studyMatchedSource = MutableStateFlow("None")
    val studyModeEndTimeMs = MutableStateFlow(0L)
    val studyModeRemainingMinutes = MutableStateFlow(0)
    val studyDebugEnabled = MutableStateFlow(false)
    val studyLastMatchedTitle = MutableStateFlow("")
    val studyViolationsBlocked = MutableStateFlow(0)
}
