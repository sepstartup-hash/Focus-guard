package com.example.study

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.DebugState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Lightweight, 4GB-RAM-friendly Video Lecture & Study Detection engine.
 *
 * Guarantees:
 * - Minimum 1500ms debounce per package on TYPE_WINDOW_CONTENT_CHANGED.
 * - Immediate evaluation on TYPE_WINDOW_STATE_CHANGED.
 * - Targeted region scanning with a strict MAX_NODES (50) cap.
 * - Never retains AccessibilityNodeInfo references.
 * - Runs keyword matching off the main thread on Dispatchers.Default.
 * - Skips redundant keyword matching when lastCheckedTitle is unchanged.
 * - Stores only primitive flags, timestamps, and short strings in memory.
 */
class StudyDetectionEngine(
    private val context: Context,
    private val workerScope: CoroutineScope,
    private val browserPackages: Set<String>
) {

    companion object {
        private const val CONTENT_DEBOUNCE_MS = 1_500L
        private const val MAX_NODES = 50
        private const val MAX_SNAPSHOT_CHARS = 360
        private const val STUDY_TRIGGER_MS = 30_000L
        private const val GRACE_PERIOD_MS = 8_000L
        private const val TELEGRAM_CHAT_LIST_RESET_MS = 8_000L
        private const val YOUTUBE_HOME_RESET_MS = 8_000L

        const val SOURCE_NONE = "None"
        const val SOURCE_APP = "App"
        const val SOURCE_TELEGRAM = "Telegram"
        const val SOURCE_YOUTUBE = "YouTube"
        const val SOURCE_BROWSER = "Browser"

        const val STATE_IDLE = "Idle"
        const val STATE_STUDYING = "Studying"
        const val STATE_STUDY_MODE_ACTIVE = "Study Mode Active"

        const val PKG_YOUTUBE = "com.google.android.youtube"
        private val TELEGRAM_PACKAGES = setOf(
            "org.telegram.messenger",
            "org.telegram.plus"
        )

        // Layer A: Dedicated Study & Productivity Apps
        private val EXACT_STUDY_APP_PACKAGES = setOf(
            "xyz.penpencil.physicswala",
            "com.unacademyapp",
            "org.khanacademy.android",
            "com.byjus.thelearningapp",
            "com.vedantu.app",
            "com.allen.digital",
            "com.toppr.student",
            "com.doubtnutapp",
            "com.google.android.apps.classroom",
            "notion.id",
            "md.obsidian",
            "com.adobe.reader",
            "com.google.android.apps.docs",
            "com.google.android.apps.pdfviewer",
            "com.amazon.kindle"
        )

        private val STUDY_APP_PACKAGE_PATTERNS = listOf(
            "physicswallah",
            "physicswala",
            "penpencil",
            ".pw.",
            "unacademy",
            "khanacademy",
            "byjus",
            "vedantu",
            "allen.digital",
            "toppr",
            "doubtnut",
            "classroom",
            "obsidian",
            "adobe.reader",
            "pdfviewer",
            "kindle"
        )

        // Layer B: Telegram PW & Coaching Group Keywords
        private val TELEGRAM_STUDY_REGEX = Regex(
            "(?:\\b(?:" +
                "pw|physicswallah|physics\\s+wallah|arjuna|lakshya|yakeen|prayas|udaan|" +
                "lecture|lec|dpp|jee|neet|cbse|ncert|boards|notes|chapter|batch|" +
                "revision|one\\s+shot|class\\s+11|class\\s+12|physics|chemistry|maths|" +
                "biology|organic|inorganic" +
                ")\\b|\\bch\\s+)",
            RegexOption.IGNORE_CASE
        )

        // Layer C: YouTube Educational Keywords
        private val YOUTUBE_STUDY_REGEX = Regex(
            "\\b(" +
                "lecture|one\\s+shot|full\\s+chapter|ncert|cbse|icse|jee|neet|pw|" +
                "physicswallah|alakh|unacademy|khan\\s+academy|tutorial|course|full\\s+course|" +
                "coding|python|java|kotlin|html|css|javascript|dsa|notes|dpp|pyq|" +
                "revision|marathon|syllabus|exam|maths|mathematics|physics|chemistry|" +
                "biology|economics|accountancy|history|geography|english\\s+grammar" +
                ")\\b",
            RegexOption.IGNORE_CASE
        )

        // Layer C: Entertainment / Distraction Exclusions
        private val DISTRACTION_EXCLUDE_REGEX = Regex(
            "\\b(" +
                "prank|roast|vlog|gameplay|funny|trailer|song|music\\s+video|" +
                "reaction|meme|bgmi|free\\s+fire|minecraft" +
                ")\\b",
            RegexOption.IGNORE_CASE
        )

        // Layer D: Educational Browser Domains / Keywords
        private val BROWSER_STUDY_DOMAINS = listOf(
            "pw.live",
            "khanacademy.org",
            "coursera.org",
            "udemy.com",
            "ncert.nic.in",
            "geeksforgeeks.org",
            "w3schools.com",
            "stackoverflow.com",
            "docs.google.com",
            ".pdf"
        )
    }

    // Primitive state fields (minimal memory footprint)
    @Volatile private var lastScanPackage = ""
    @Volatile private var lastContentScanMs = 0L
    @Volatile private var lastCheckedPackage = ""
    @Volatile private var lastCheckedTitle = ""

    @Volatile private var isStudyActive = false
    @Volatile private var matchedSource = SOURCE_NONE
    @Volatile private var studyAccumulatedStartMs = 0L
    @Volatile private var lastStudySeenMs = 0L
    @Volatile private var studyModeEndTimeMs = 0L

    // Sticky full-screen session flags
    @Volatile private var isCurrentTelegramStudy = false
    @Volatile private var telegramChatListEnteredMs = 0L
    @Volatile private var isCurrentYouTubeStudy = false
    @Volatile private var youtubeHomeEnteredMs = 0L

    // Reusable temporary bounds rect on main thread only (zero allocation during scans)
    private val tempRect = Rect()
    private val stateLock = Any()

    fun loadPersistedState() {
        val persistedEnd = StudyModePrefs.getStudyModeEndTime(context)
        val now = System.currentTimeMillis()
        synchronized(stateLock) {
            studyModeEndTimeMs = if (persistedEnd > now) persistedEnd else 0L
        }
        if (persistedEnd > 0L && persistedEnd <= now) {
            StudyModePrefs.clearStudyMode(context)
        }
        StudyModePrefs.syncDebugState(context)
        publishDebugState(now)
    }

    fun isStudyModeActive(nowMs: Long = System.currentTimeMillis()): Boolean {
        val end = studyModeEndTimeMs
        if (end > nowMs) return true
        if (end > 0L && end <= nowMs) {
            synchronized(stateLock) {
                if (studyModeEndTimeMs in 1..nowMs) {
                    studyModeEndTimeMs = 0L
                }
            }
            StudyModePrefs.clearStudyMode(context)
        }
        return false
    }

    /**
     * Fast 0ms check for Layer A dedicated study apps & user-configured custom study apps.
     */
    fun isDedicatedStudyApp(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        if (pkg in EXACT_STUDY_APP_PACKAGES) return true
        if (STUDY_APP_PACKAGE_PATTERNS.any { pkg.contains(it) }) return true
        val custom = StudyModePrefs.getCustomStudyPackages(context)
        return pkg in custom
    }

    /**
     * Entry point called from AccessibilityService.onAccessibilityEvent().
     * Performs strict debouncing and targeted snapshot extraction without keeping any
     * references to AccessibilityNodeInfo objects.
     */
    fun onAccessibilityEvent(
        eventType: Int,
        packageName: String,
        eventClassName: String,
        rootNode: AccessibilityNodeInfo?,
        browserUrl: String,
        isCurrentlyYouTubeShorts: Boolean
    ) {
        val now = System.currentTimeMillis()
        val isStateChanged = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val isContentChanged = eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        if (!isStateChanged && !isContentChanged) return

        // Always update sticky exit timers if user switched away from Telegram or YouTube
        if (isStateChanged) {
            if (packageName !in TELEGRAM_PACKAGES && isCurrentTelegramStudy) {
                synchronized(stateLock) {
                    isCurrentTelegramStudy = false
                    telegramChatListEnteredMs = 0L
                }
            }
            if (packageName != PKG_YOUTUBE && isCurrentYouTubeStudy) {
                synchronized(stateLock) {
                    isCurrentYouTubeStudy = false
                    youtubeHomeEnteredMs = 0L
                }
            }
        }

        // Layer A: Dedicated Study Apps Whitelist (0ms fast-path, no node traversal!)
        if (isDedicatedStudyApp(packageName)) {
            if (isStateChanged || packageName != lastCheckedPackage) {
                lastCheckedPackage = packageName
                lastCheckedTitle = packageName
            }
            recordStudySignal(source = SOURCE_APP, title = packageName, nowMs = now)
            return
        }

        // Layer C hard exclusion: Shorts must NEVER count as study content
        if (packageName == PKG_YOUTUBE && isCurrentlyYouTubeShorts) {
            synchronized(stateLock) {
                isCurrentYouTubeStudy = false
                youtubeHomeEnteredMs = 0L
                if (matchedSource == SOURCE_YOUTUBE) {
                    isStudyActive = false
                    matchedSource = SOURCE_NONE
                }
            }
            lastCheckedPackage = packageName
            lastCheckedTitle = "__yt_shorts__"
            publishDebugState(now)
            return
        }

        // Debounce TYPE_WINDOW_CONTENT_CHANGED strictly (minimum 1500ms per package)
        if (!isStateChanged && packageName == lastScanPackage && (now - lastContentScanMs) < CONTENT_DEBOUNCE_MS) {
            return
        }

        // Only Layers B, C, D perform targeted node inspection
        val isTelegram = packageName in TELEGRAM_PACKAGES
        val isYouTube = packageName == PKG_YOUTUBE
        val isBrowser = packageName in browserPackages
        if (!isTelegram && !isYouTube && !isBrowser) {
            // Non-study app: clear active flag (8-second grace period preserves timer)
            if (isStateChanged) {
                synchronized(stateLock) {
                    isStudyActive = false
                    matchedSource = SOURCE_NONE
                }
                lastCheckedPackage = packageName
                lastCheckedTitle = ""
                publishDebugState(now)
            }
            return
        }

        lastScanPackage = packageName
        lastContentScanMs = now

        if (rootNode == null) return

        when {
            isTelegram -> handleTelegramSnapshot(packageName, eventClassName, rootNode, isStateChanged, now)
            isYouTube -> handleYouTubeSnapshot(packageName, eventClassName, rootNode, isStateChanged, now)
            isBrowser -> handleBrowserSnapshot(packageName, browserUrl, rootNode, isStateChanged, now)
        }
    }

    /**
     * Called once per second from the service's existing coroutine timer loop.
     * Advances the 30s continuous study timer, enforces the 8s grace period, resets sticky
     * Home/chat-list sessions after 8s, and auto-exits Study Mode after 30 minutes.
     */
    fun onTick(nowMs: Long, foregroundPackage: String) {
        var changed = false

        synchronized(stateLock) {
            // Expire Study Mode automatically after 30 minutes
            if (studyModeEndTimeMs in 1..nowMs) {
                studyModeEndTimeMs = 0L
                StudyModePrefs.clearStudyMode(context)
                changed = true
            }

            // Reset Telegram sticky state if left on main chat list > 8s
            if (isCurrentTelegramStudy && telegramChatListEnteredMs > 0L &&
                (nowMs - telegramChatListEnteredMs) >= TELEGRAM_CHAT_LIST_RESET_MS
            ) {
                isCurrentTelegramStudy = false
                telegramChatListEnteredMs = 0L
                if (matchedSource == SOURCE_TELEGRAM) {
                    isStudyActive = false
                    matchedSource = SOURCE_NONE
                }
                changed = true
            }

            // Reset YouTube sticky state if left on Home feed > 8s
            if (isCurrentYouTubeStudy && youtubeHomeEnteredMs > 0L &&
                (nowMs - youtubeHomeEnteredMs) >= YOUTUBE_HOME_RESET_MS
            ) {
                isCurrentYouTubeStudy = false
                youtubeHomeEnteredMs = 0L
                if (matchedSource == SOURCE_YOUTUBE) {
                    isStudyActive = false
                    matchedSource = SOURCE_NONE
                }
                changed = true
            }

            // Keep refreshing lastStudySeenMs while a confirmed study session stays in foreground
            // (crucial when watching a static/full-screen lecture with no touch/accessibility events!)
            val activeSessionInForeground = when {
                isDedicatedStudyApp(foregroundPackage) -> SOURCE_APP
                foregroundPackage in TELEGRAM_PACKAGES && isCurrentTelegramStudy && telegramChatListEnteredMs == 0L -> SOURCE_TELEGRAM
                foregroundPackage == PKG_YOUTUBE && isCurrentYouTubeStudy && youtubeHomeEnteredMs == 0L -> SOURCE_YOUTUBE
                isStudyActive && foregroundPackage in browserPackages && matchedSource == SOURCE_BROWSER -> SOURCE_BROWSER
                else -> null
            }

            if (activeSessionInForeground != null) {
                isStudyActive = true
                matchedSource = activeSessionInForeground
                if (studyAccumulatedStartMs == 0L) {
                    studyAccumulatedStartMs = nowMs
                }
                lastStudySeenMs = nowMs
                changed = true
            }

            // Check 8-second brief switch grace period
            if (studyAccumulatedStartMs > 0L && (nowMs - lastStudySeenMs) > GRACE_PERIOD_MS) {
                studyAccumulatedStartMs = 0L
                isStudyActive = false
                matchedSource = SOURCE_NONE
                changed = true
            }

            // Check 30-second continuous study auto-trigger
            if (studyAccumulatedStartMs > 0L && (nowMs - studyAccumulatedStartMs) >= STUDY_TRIGGER_MS) {
                val endTime = nowMs + StudyModePrefs.STUDY_MODE_DURATION_MS
                studyModeEndTimeMs = endTime
                studyAccumulatedStartMs = 0L
                StudyModePrefs.setStudyModeEndTime(context, endTime)
                changed = true
            }
        }

        if (changed) {
            publishDebugState(nowMs)
        }
    }

    // -------------------------------------------------------------------------
    // Layer B: Telegram Snapshot & Matching
    // -------------------------------------------------------------------------

    private fun handleTelegramSnapshot(
        packageName: String,
        eventClassName: String,
        root: AccessibilityNodeInfo,
        isStateChanged: Boolean,
        nowMs: Long
    ) {
        root.getBoundsInScreen(tempRect)
        val screenHeight = tempRect.height().coerceAtLeast(1)
        val headerCutoffY = (screenHeight * 0.18f).toInt()

        val headerBuilder = StringBuilder(128)
        val mediaBuilder = StringBuilder(192)
        var hasPlayerCue = eventClassName.contains("PhotoViewer", ignoreCase = true) ||
            eventClassName.contains("VideoPlayer", ignoreCase = true)
        var hasBackButton = false
        var hasTelegramRootTitle = false
        var visited = 0

        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || visited >= MAX_NODES || depth > 8) return
            visited++

            val viewId = node.viewIdResourceName?.lowercase() ?: ""
            val txt = node.text?.toString()?.trim() ?: ""
            val desc = node.contentDescription?.toString()?.trim() ?: ""
            val cls = node.className?.toString()?.lowercase() ?: ""

            node.getBoundsInScreen(tempRect)
            val isInHeader = tempRect.top <= headerCutoffY

            if (isInHeader) {
                if (desc.equals("go back", ignoreCase = true) || desc.equals("back", ignoreCase = true) ||
                    desc.contains("navigate up", ignoreCase = true)
                ) {
                    hasBackButton = true
                }
                if (txt.equals("telegram", ignoreCase = true) || desc.equals("telegram", ignoreCase = true)) {
                    hasTelegramRootTitle = true
                }
                if (txt.isNotEmpty() && headerBuilder.length < MAX_SNAPSHOT_CHARS) {
                    headerBuilder.append(txt).append(' ')
                }
            }

            if (viewId.contains("video") || viewId.contains("player") || viewId.contains("seek") ||
                cls.contains("seekbar") || desc.contains("pause", ignoreCase = true) ||
                desc.contains("play video", ignoreCase = true) || desc.contains("fullscreen", ignoreCase = true)
            ) {
                hasPlayerCue = true
            }

            if (txt.isNotEmpty() && mediaBuilder.length < MAX_SNAPSHOT_CHARS) {
                val lowerTxt = txt.lowercase()
                if (lowerTxt.contains(".mp4") || lowerTxt.contains(".mkv") || lowerTxt.contains("lec") ||
                    lowerTxt.contains("lecture") || lowerTxt.contains("dpp") || lowerTxt.contains("chapter") ||
                    lowerTxt.contains("ch ") || lowerTxt.contains("pw")
                ) {
                    mediaBuilder.append(txt).append(' ')
                }
            }

            val count = node.childCount
            for (i in 0 until count) {
                if (visited >= MAX_NODES) return
                visit(node.getChild(i), depth + 1)
            }
        }

        visit(root, 0)

        val headerTitle = headerBuilder.toString().trim().take(200)
        val mediaText = mediaBuilder.toString().trim().take(240)
        val cacheKey = "$headerTitle|$mediaText|$hasPlayerCue|$hasTelegramRootTitle"

        if (!isStateChanged && packageName == lastCheckedPackage && cacheKey == lastCheckedTitle) {
            return
        }
        lastCheckedPackage = packageName
        lastCheckedTitle = cacheKey

        val isChatList = hasTelegramRootTitle && !hasBackButton && !hasPlayerCue

        workerScope.launch(Dispatchers.Default) {
            val combined = "$headerTitle $mediaText"
            val matchedStudy = combined.isNotBlank() && TELEGRAM_STUDY_REGEX.containsMatchIn(combined)

            when {
                matchedStudy -> {
                    synchronized(stateLock) {
                        isCurrentTelegramStudy = true
                        telegramChatListEnteredMs = 0L
                    }
                    recordStudySignal(
                        source = SOURCE_TELEGRAM,
                        title = headerTitle.ifBlank { mediaText }.take(80),
                        nowMs = nowMs
                    )
                }

                // Sticky full-screen video player launched directly from a detected study group
                hasPlayerCue && isCurrentTelegramStudy && headerTitle.isEmpty() -> {
                    synchronized(stateLock) {
                        telegramChatListEnteredMs = 0L
                    }
                    recordStudySignal(
                        source = SOURCE_TELEGRAM,
                        title = "Telegram Fullscreen Lecture",
                        nowMs = nowMs
                    )
                }

                // Returned to main chat list -> allow 8-second window before resetting sticky flag
                isChatList -> {
                    synchronized(stateLock) {
                        if (isCurrentTelegramStudy && telegramChatListEnteredMs == 0L) {
                            telegramChatListEnteredMs = nowMs
                        }
                        if (matchedSource == SOURCE_TELEGRAM) {
                            isStudyActive = false
                        }
                    }
                    publishDebugState(nowMs)
                }

                // Entered a non-study chat/group header -> reset immediately
                headerTitle.isNotEmpty() && !hasPlayerCue -> {
                    synchronized(stateLock) {
                        isCurrentTelegramStudy = false
                        telegramChatListEnteredMs = 0L
                        if (matchedSource == SOURCE_TELEGRAM) {
                            isStudyActive = false
                            matchedSource = SOURCE_NONE
                        }
                    }
                    publishDebugState(nowMs)
                }

                // Ambiguous transitional frame with no header: keep sticky session if active
                isCurrentTelegramStudy -> {
                    synchronized(stateLock) {
                        telegramChatListEnteredMs = 0L
                    }
                    recordStudySignal(
                        source = SOURCE_TELEGRAM,
                        title = "Telegram Study Session",
                        nowMs = nowMs
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Layer C: YouTube Snapshot & Matching (Excludes Shorts!)
    // -------------------------------------------------------------------------

    private fun handleYouTubeSnapshot(
        packageName: String,
        eventClassName: String,
        root: AccessibilityNodeInfo,
        isStateChanged: Boolean,
        nowMs: Long
    ) {
        root.getBoundsInScreen(tempRect)
        val screenWidth = tempRect.width().coerceAtLeast(1)
        val screenHeight = tempRect.height().coerceAtLeast(1)
        val isLandscape = screenWidth > screenHeight
        val watchTitleMinY = (screenHeight * 0.18f).toInt()
        val watchTitleMaxY = (screenHeight * 0.62f).toInt()

        val titleBuilder = StringBuilder(220)
        var hasWatchPlayer = false
        var hasHomeTabSelected = false
        var hasTitleAreaText = false
        var visited = 0

        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || visited >= MAX_NODES || depth > 9) return
            visited++

            val viewId = node.viewIdResourceName?.lowercase() ?: ""
            val txt = node.text?.toString()?.trim() ?: ""
            val desc = node.contentDescription?.toString()?.trim() ?: ""

            if (viewId.contains("watch_player") || viewId.contains("player_fragment") ||
                viewId.contains("player_view") || viewId.contains("next_gen_watch") ||
                viewId.contains("time_bar") || viewId.contains("player_overlays")
            ) {
                hasWatchPlayer = true
            }

            if ((txt.equals("home", ignoreCase = true) || desc.equals("home", ignoreCase = true)) &&
                (node.isSelected || node.parent?.isSelected == true)
            ) {
                hasHomeTabSelected = true
            }

            node.getBoundsInScreen(tempRect)
            val isPortraitTitleRegion = !isLandscape &&
                tempRect.top in watchTitleMinY..watchTitleMaxY &&
                txt.length >= 3

            val isTitleOrChannelId = viewId.contains("title") || viewId.contains("channel") ||
                viewId.contains("owner") || viewId.contains("video_info")

            if ((isTitleOrChannelId || isPortraitTitleRegion) && txt.isNotEmpty() &&
                titleBuilder.length < MAX_SNAPSHOT_CHARS
            ) {
                val lower = txt.lowercase()
                if (lower != "home" && lower != "shorts" && lower != "subscriptions" &&
                    lower != "you" && lower != "library" && lower != "subscribe" &&
                    lower != "share" && lower != "download" && lower != "save"
                ) {
                    titleBuilder.append(txt).append(' ')
                    hasTitleAreaText = true
                }
            }

            val count = node.childCount
            for (i in 0 until count) {
                if (visited >= MAX_NODES) return
                visit(node.getChild(i), depth + 1)
            }
        }

        visit(root, 0)

        val candidateTitle = titleBuilder.toString().trim().take(280)
        val isFullScreenPlayer = (isLandscape || (hasWatchPlayer && !hasTitleAreaText)) &&
            !hasHomeTabSelected
        val cacheKey = "$candidateTitle|$isFullScreenPlayer|$hasHomeTabSelected|$isLandscape"

        if (!isStateChanged && packageName == lastCheckedPackage && cacheKey == lastCheckedTitle) {
            return
        }
        lastCheckedPackage = packageName
        lastCheckedTitle = cacheKey

        workerScope.launch(Dispatchers.Default) {
            when {
                // Full-screen mode where video title disappears: preserve confirmed study session
                isFullScreenPlayer && isCurrentYouTubeStudy -> {
                    synchronized(stateLock) {
                        youtubeHomeEnteredMs = 0L
                    }
                    recordStudySignal(
                        source = SOURCE_YOUTUBE,
                        title = "YouTube Fullscreen Lecture",
                        nowMs = nowMs
                    )
                }

                // Home feed: reset sticky state after 8 seconds
                hasHomeTabSelected -> {
                    synchronized(stateLock) {
                        if (isCurrentYouTubeStudy && youtubeHomeEnteredMs == 0L) {
                            youtubeHomeEnteredMs = nowMs
                        }
                        if (matchedSource == SOURCE_YOUTUBE) {
                            isStudyActive = false
                        }
                    }
                    publishDebugState(nowMs)
                }

                // Portrait watch mode: evaluate title & channel text
                candidateTitle.isNotBlank() && !hasHomeTabSelected -> {
                    val isStudyMatch = matchesYouTubeStudyRules(candidateTitle)
                    if (isStudyMatch) {
                        synchronized(stateLock) {
                            isCurrentYouTubeStudy = true
                            youtubeHomeEnteredMs = 0L
                        }
                        recordStudySignal(
                            source = SOURCE_YOUTUBE,
                            title = candidateTitle.take(80),
                            nowMs = nowMs
                        )
                    } else if (hasWatchPlayer || eventClassName.contains("Watch", ignoreCase = true) ||
                        candidateTitle.length > 20
                    ) {
                        // Returned to portrait mode on a non-study video -> reset immediately
                        synchronized(stateLock) {
                            isCurrentYouTubeStudy = false
                            youtubeHomeEnteredMs = 0L
                            if (matchedSource == SOURCE_YOUTUBE) {
                                isStudyActive = false
                                matchedSource = SOURCE_NONE
                            }
                        }
                        publishDebugState(nowMs)
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Layer D: Browser Snapshot & Matching
    // -------------------------------------------------------------------------

    private fun handleBrowserSnapshot(
        packageName: String,
        browserUrl: String,
        root: AccessibilityNodeInfo,
        isStateChanged: Boolean,
        nowMs: Long
    ) {
        val urlLower = browserUrl.lowercase().trim()

        // Never count browser Shorts as study
        if (urlLower.contains("youtube.com/shorts/") || urlLower.contains("instagram.com/reel/")) {
            synchronized(stateLock) {
                if (matchedSource == SOURCE_BROWSER) {
                    isStudyActive = false
                    matchedSource = SOURCE_NONE
                }
            }
            publishDebugState(nowMs)
            return
        }

        // Extract lightweight page title from top region / title nodes (capped at MAX_NODES)
        root.getBoundsInScreen(tempRect)
        val topCutoffY = (tempRect.height().coerceAtLeast(1) * 0.45f).toInt()
        val titleBuilder = StringBuilder(200)
        var visited = 0

        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || visited >= MAX_NODES || depth > 8) return
            visited++

            val viewId = node.viewIdResourceName?.lowercase() ?: ""
            val txt = node.text?.toString()?.trim() ?: ""
            node.getBoundsInScreen(tempRect)

            if (txt.isNotEmpty() && titleBuilder.length < MAX_SNAPSHOT_CHARS &&
                (viewId.contains("title") || viewId.contains("heading") || tempRect.top <= topCutoffY)
            ) {
                if (txt.lowercase() != urlLower && txt.length >= 3) {
                    titleBuilder.append(txt).append(' ')
                }
            }

            val count = node.childCount
            for (i in 0 until count) {
                if (visited >= MAX_NODES) return
                visit(node.getChild(i), depth + 1)
            }
        }

        visit(root, 0)

        val pageTitle = titleBuilder.toString().trim().take(240)
        val cacheKey = "$urlLower|$pageTitle"
        if (!isStateChanged && packageName == lastCheckedPackage && cacheKey == lastCheckedTitle) {
            return
        }
        lastCheckedPackage = packageName
        lastCheckedTitle = cacheKey

        workerScope.launch(Dispatchers.Default) {
            val isBrowserYouTubeWatch = urlLower.contains("youtube.com/watch")
            val isStudy = when {
                isBrowserYouTubeWatch -> matchesYouTubeStudyRules(pageTitle)
                urlLower.isNotEmpty() && BROWSER_STUDY_DOMAINS.any { urlLower.contains(it) } -> true
                pageTitle.isNotEmpty() && BROWSER_STUDY_DOMAINS.any { pageTitle.lowercase().contains(it) } -> true
                else -> false
            }

            if (isStudy) {
                val label = if (isBrowserYouTubeWatch && pageTitle.isNotBlank()) {
                    pageTitle.take(80)
                } else {
                    urlLower.ifBlank { pageTitle }.take(80)
                }
                recordStudySignal(source = SOURCE_BROWSER, title = label, nowMs = nowMs)
            } else {
                synchronized(stateLock) {
                    if (matchedSource == SOURCE_BROWSER) {
                        isStudyActive = false
                        matchedSource = SOURCE_NONE
                    }
                }
                publishDebugState(nowMs)
            }
        }
    }

    private fun matchesYouTubeStudyRules(text: String): Boolean {
        if (text.isBlank()) return false
        if (DISTRACTION_EXCLUDE_REGEX.containsMatchIn(text)) return false
        return YOUTUBE_STUDY_REGEX.containsMatchIn(text)
    }

    private fun recordStudySignal(source: String, title: String, nowMs: Long) {
        synchronized(stateLock) {
            isStudyActive = true
            matchedSource = source
            if (studyAccumulatedStartMs == 0L) {
                studyAccumulatedStartMs = nowMs
            }
            lastStudySeenMs = nowMs

            if ((nowMs - studyAccumulatedStartMs) >= STUDY_TRIGGER_MS) {
                val endTime = nowMs + StudyModePrefs.STUDY_MODE_DURATION_MS
                studyModeEndTimeMs = endTime
                studyAccumulatedStartMs = 0L
                StudyModePrefs.setStudyModeEndTime(context, endTime)
            }
        }
        DebugState.studyLastMatchedTitle.value = title
        publishDebugState(nowMs)
    }

    private fun publishDebugState(nowMs: Long) {
        val activeModeEnd: Long
        val timerSec: Int
        val currentState: String
        val source: String

        synchronized(stateLock) {
            activeModeEnd = studyModeEndTimeMs
            val inStudyMode = activeModeEnd > nowMs
            timerSec = if (studyAccumulatedStartMs > 0L) {
                (((nowMs - studyAccumulatedStartMs).coerceIn(0L, STUDY_TRIGGER_MS)) / 1000L).toInt()
            } else {
                0
            }
            currentState = when {
                inStudyMode -> STATE_STUDY_MODE_ACTIVE
                isStudyActive || studyAccumulatedStartMs > 0L -> STATE_STUDYING
                else -> STATE_IDLE
            }
            source = matchedSource
        }

        DebugState.studyDetectedState.value = currentState
        DebugState.studyTimerProgressSeconds.value = timerSec
        DebugState.studyMatchedSource.value = source
        DebugState.studyModeEndTimeMs.value = activeModeEnd
        DebugState.studyModeRemainingMinutes.value =
            StudyModePrefs.computeRemainingMinutes(activeModeEnd, nowMs)
    }

    fun resetSession() {
        synchronized(stateLock) {
            isStudyActive = false
            matchedSource = SOURCE_NONE
            studyAccumulatedStartMs = 0L
            lastStudySeenMs = 0L
            isCurrentTelegramStudy = false
            telegramChatListEnteredMs = 0L
            isCurrentYouTubeStudy = false
            youtubeHomeEnteredMs = 0L
            lastCheckedPackage = ""
            lastCheckedTitle = ""
            lastScanPackage = ""
            lastContentScanMs = 0L
        }
        publishDebugState(System.currentTimeMillis())
    }
}
