package com.example

import android.accessibilityservice.AccessibilityService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.app.NotificationCompat
import com.example.data.AppDatabase
import com.example.data.FocusRepository
import com.example.security.PasswordManager
import com.example.security.SettingsGuardDetector
import com.example.security.SettingsLockOverlay
import com.example.study.StudyDetectionEngine
import com.example.study.StudyViolationHandler
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.*

class ContentBlockerAccessibilityService : AccessibilityService() {

    private val TAG = "FocusGuardAccessibility"
    private val NOTIFICATION_ID = 42
    private val CHANNEL_ID = "FocusGuardDebug"

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var repository: FocusRepository
    private lateinit var settingsLockOverlay: SettingsLockOverlay
    private lateinit var studyDetectionEngine: StudyDetectionEngine
    private lateinit var studyViolationHandler: StudyViolationHandler

    @Volatile private var isConsumingShorts = false
    private var trackingJob: Job? = null
    
    @Volatile private var currentSecondsCount = 0
    @Volatile private var isQuotaExhaustedToday = false
    @Volatile private var currentShortsPackage = ""
    @Volatile private var currentForegroundPackage = ""
    @Volatile private var activeAlertedGamePackage = ""
    @Volatile private var lastAlertedDistractingPackage: String? = null
    @Volatile private var lastYouTubeBackBlockTime = 0L
    private val youtubeBackLock = Any()
    private var currentConfig: com.example.data.AppConfig = com.example.data.AppConfig()

    // Active unlocked session flag (NO global cooldown bypass!)
    // Unlocks Accessibility, App Info/Force Stop/Uninstall, and Device Admin until the user
    // leaves Settings, minimizes Settings, or turns off the screen.
    @Volatile private var isSettingsUnlocked = false
    @Volatile private var isLeavingRestrictedScreen = false
    @Volatile private var cancelAttemptsOnRestrictedScreen = 0
    @Volatile private var lastSettingsPackage = ""
    @Volatile private var lastSettingsClassName = ""
    @Volatile private var activeRestriction: SettingsGuardDetector.RestrictionReason? = null
    private var cachedImePackages: Set<String> = emptySet()

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                relockSettingsSession()
                activeAlertedGamePackage = ""
                lastAlertedDistractingPackage = null
            }
        }
    }

    private val BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "org.mozilla.firefox",
        "com.brave.browser",
        "com.opera.browser",
        "com.microsoft.emmx",
        "com.sec.android.app.sbrowser"
    )

    private val YOUTUBE_SHORTS_VIEW_IDS = setOf(
        "com.google.android.youtube:id/reel_recycler",
        "com.google.android.youtube:id/reel_player_page_container",
        "com.google.android.youtube:id/reel_watch_player"
    )

    private val SHORT_FORM_VIEW_IDS = listOf(
        "reel_player_view",
        "clips_video_container",
        "clips_viewer_view_pager",
        "clips_viewer_fragment",
        "clips_video_player",
        "reel_viewer",
        "clips_ufi_component",
        "direct_reel_viewer"
    )

    private fun getBrowserUrl(node: AccessibilityNodeInfo?): String {
        if (node == null) return ""
        val viewId = node.viewIdResourceName?.lowercase() ?: ""
        val text = node.text?.toString()?.lowercase() ?: ""
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""

        if (viewId.contains("url") || viewId.contains("omnibox") || viewId.contains("address") || viewId.contains("location_bar")) {
            if (text.isNotEmpty()) return text
            if (desc.isNotEmpty()) return desc
        }
        if (text.contains("youtube.com") || text.contains("instagram.com") || text.contains("tiktok.com")) {
            return text
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = getBrowserUrl(child)
            if (found.isNotEmpty()) return found
        }
        return ""
    }

    private fun isNormalYouTubeUrl(url: String): Boolean {
        return (url.contains("youtube.com") || url.contains("youtu.be")) && !url.contains("youtube.com/shorts/")
    }

    // 1. 90+ Explicit Domains, Leak Forums, Desi Sites, Uncensored OTTs & Web Proxies
    private val EXPLICIT_DOMAINS_AND_ROOTS = listOf(
        // Major Tube & Cam Sites
        "pornhub", "xvideos", "xnxx", "xhamster", "spankbang", "redtube", "youporn",
        "eporner", "hqporner", "brazzers", "naughtyamerica", "realitykings", "bangbros",
        "mofos", "fakehub", "faketaxi", "publicagent", "chaturbate", "stripchat",
        "bongacams", "livejasmin", "cam4", "camsoda", "myfreecams", "flirt4free",
        "jerkmate", "beeg", "tnaflix", "tube8", "motherless", "heavy-r", "efukt",
        "daftsex", "sxyprn", "biqle", "txxx", "upornia", "hclips", "vjav", "thumbzilla",
        "fuq.com", "porntrex", "pornone", "xozilla", "xfreehd", "anybunny", "zbporn",
        
        // OnlyFans / Influencer Leak & Imageboard Sites (Common Bypass Route)
        "onlyfans", "fansly", "fapello", "coomer.su", "kemono.su", "erome", "bunkr",
        "cyberdrop", "simpcity", "thothub", "socialmediagirls", "redgifs", "scrolller",
        "imagefap", "luscious.net", "rule34", "nhentai", "hanime", "hentaihaven",
        "e-hentai", "gelbooru", "danbooru", "sankakucomplex", "javhd", "missav",
        "jable.tv", "supjav", "javguru", "javmost", "18av",
        
        // Indian / Desi Adult Sites & 18+ Uncensored OTTs
        "antarvasna", "kamababa", "masalaseen", "desipapa", "fsiblog", "desixnxx",
        "indianporn", "desitales", "issakaba", "hindisex", "desijugar", "kamukta",
        "ullu", "altbalaji", "kooku", "primeplay", "besharams", "nuefliks", "flizmovies",
        "hotshots", "voovi", "digimovieplex", "boommovies", "huntersapp",
        
        // Web Proxies & AI NSFW Tools
        "croxyproxy", "proxysite", "kproxy", "hidemyass", "hide.me", "4everproxy",
        "plainproxy", "vpnbook", "undress.ai", "deepnude", "pornpen", "seduced.ai"
    )

    // 2. 80+ English, Hinglish/Desi Slang, Viral MMS & Bypass Search Terms (Word-Boundary Matched)
    private val ADULT_WORD_BOUNDARY_REGEX = Regex(
        "\\b(" +
        // Core English Explicit Terms
        "porn|porno|pornography|xxx|nsfw|sex|nude|nudes|nudity|naked|boobs|tits|titties|" +
        "pussy|dick|cock|penis|vagina|blowjob|handjob|footjob|titjob|deepthroat|cumshot|" +
        "creampie|gangbang|threesome|foursome|orgy|orgasm|masturbate|masturbation|fap|" +
        "erotic|erotica|escort|escorts|camgirl|camgirls|stripper|milf|gilf|dilf|bdsm|" +
        "bondage|fetish|femdom|stepmom|stepsis|stepsister|horny|slut|whore|dildo|vibrator|" +
        "hentai|ecchi|ahegao|uncensored|topless|upskirt|downblouse|bukkake|pegging|lesbian\\s*sex|gay\\s*sex|" +
        
        // Indian / Hinglish Slang & Viral Leak Bypass Queries
        "chudai|chodna|chut|lund|gaand|gand|randi|raand|suhagrat|pelai|nangi|nanga|bable|" +
        "bhabhi\\s*sex|bhabhi\\s*hot|bhabhi\\s*romance|devar\\s*bhabhi|desi\\s*mms|viral\\s*mms|" +
        "mms\\s*leak|leaked\\s*mms|insta\\s*mms|telegram\\s*mms|terabox\\s*link|terabox\\s*viral|" +
        "viral\\s*kanda|desi\\s*kanda|ooty\\s*mms|kulhad\\s*pizza\\s*viral|private\\s*video\\s*leak|" +
        "pakistani\\s*mms|bangla\\s*mms|mallu\\s*hot|mallu\\s*actress\\s*hot|aunty\\s*sex|" +
        "desi\\s*aunty\\s*hot|call\\s*girl|gb\\s*road|red\\s*light\\s*area|sex\\s*story|sex\\s*kahani|" +
        
        // Reddit / Telegram / Search Engine Bypass Combos
        "r/nsfw|r/gonewild|r/indianbabes|r/indiansgonewild|r/hqdesipics|reddit\\s*nsfw|" +
        "reddit\\s*porn|twitter\\s*nsfw|telegram\\s*18\\+|18\\+\\s*telegram|18\\+\\s*web\\s*series|" +
        "safe\\s*search\\s*off|bypass\\s*dns|disable\\s*dns" +
        ")\\b",
        RegexOption.IGNORE_CASE
    )

    // 3. Obfuscation / Spacing Trick Catcher (Catches "p o r n", "x.n.x.x", "s3x", "p0rn")
    private val OBFUSCATED_TRICK_REGEX = Regex(
        "\\b(p[\\s._-]*[o0][\\s._-]*r[\\s._-]*n|x[\\s._-]*n[\\s._-]*x[\\s._-]*x|x[\\s._-]*v[\\s._-]*i[\\s._-]*d|s[\\s._-]*[e3][\\s._-]*x|x[\\s._-]*x[\\s._-]*x|n[\\s._-]*s[\\s._-]*f[\\s._-]*w|c[\\s._-]*h[\\s._-]*u[\\s._-]*d[\\s._-]*a[\\s._-]*i)\\b",
        RegexOption.IGNORE_CASE
    )

    // 4. Browser Internal URLs & DNS Tamper Strings
    private val BROWSER_DNS_BYPASS_TERMS = listOf(
        "chrome://settings", "chrome://flags", "brave://settings", "brave://flags",
        "edge://settings", "edge://flags", "opera://settings", "vivaldi://settings",
        "about:config", "about:preferences", "private dns", "secure dns",
        "use secure dns", "dns provider", "family.cloudflare", "1.1.1.3", "nextdns", "adguard"
    )

    private fun containsAdultContent(rawText: String?): Boolean {
        if (rawText.isNullOrBlank()) return false
        val normalized = rawText.lowercase().trim()
        val leetConverted = normalized
            .replace('0', 'o')
            .replace('3', 'e')
            .replace('@', 'a')
            .replace('$', 's')
            .replace('1', 'i')

        if (EXPLICIT_DOMAINS_AND_ROOTS.any { normalized.contains(it) || leetConverted.contains(it) }) return true
        if (ADULT_WORD_BOUNDARY_REGEX.containsMatchIn(normalized) || ADULT_WORD_BOUNDARY_REGEX.containsMatchIn(leetConverted)) return true
        if (OBFUSCATED_TRICK_REGEX.containsMatchIn(normalized)) return true
        return false
    }

    private fun containsDnsBypassTerm(rawText: String?): Boolean {
        if (rawText.isNullOrBlank()) return false
        val normalized = rawText.lowercase().trim()
        return BROWSER_DNS_BYPASS_TERMS.any { normalized.contains(it) }
    }

    private fun isRemovalCooldownExpired(): Boolean {
        val pendingTime = currentConfig.pendingRemovalRequestTime ?: return false
        val waitTimeMillis = (currentConfig.waitingPeriodHours.takeIf { it > 0 } ?: 24) * 60 * 60 * 1000L
        return (System.currentTimeMillis() - pendingTime) > waitTimeMillis
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "Service Connected")
        DebugState.isServiceConnected.value = true
        repository = FocusRepository(AppDatabase.getDatabase(applicationContext))

        refreshImePackages()
        studyViolationHandler = StudyViolationHandler(
            context = this,
            ioScope = serviceScope
        )
        studyDetectionEngine = StudyDetectionEngine(
            context = this,
            workerScope = serviceScope,
            browserPackages = BROWSER_PACKAGES
        )
        studyDetectionEngine.loadPersistedState()

        settingsLockOverlay = SettingsLockOverlay(
            context = this,
            onUnlocked = { onSettingsPasswordUnlocked() },
            onCancelBack = { onSettingsLockCancelled() }
        )

        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenOffReceiver, filter)
        }

        createNotificationChannel()
        startTracking()

        serviceScope.launch {
            repository.configFlow.collect { cfg ->
                currentConfig = cfg
            }
        }
    }

    private fun refreshImePackages() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            cachedImePackages = imm.enabledInputMethodList.mapNotNull { it.packageName }.toSet()
        } catch (_: Exception) {
            cachedImePackages = emptySet()
        }
    }

    private fun relockSettingsSession() {
        isSettingsUnlocked = false
        isLeavingRestrictedScreen = false
        cancelAttemptsOnRestrictedScreen = 0
        activeRestriction = null
        lastSettingsPackage = ""
        lastSettingsClassName = ""
        DebugState.settingsSessionUnlocked.value = false
        DebugState.settingsLockActive.value = false
        if (::settingsLockOverlay.isInitialized) {
            settingsLockOverlay.hide()
        }
    }

    private fun onSettingsPasswordUnlocked() {
        isSettingsUnlocked = true
        isLeavingRestrictedScreen = false
        cancelAttemptsOnRestrictedScreen = 0
        DebugState.settingsSessionUnlocked.value = true
        DebugState.settingsLockActive.value = false
        settingsLockOverlay.hide()
    }

    private fun onSettingsLockCancelled() {
        isLeavingRestrictedScreen = true
        val attempts = cancelAttemptsOnRestrictedScreen
        cancelAttemptsOnRestrictedScreen++

        // Keep the overlay visible while leaving the restricted page!
        if (attempts == 0) {
            performGlobalAction(GLOBAL_ACTION_BACK)
        } else {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }

        // Re-check shortly after back navigation completes in case launcher didn't emit a new event.
        // Only removes the overlay if the active window is confirmed NOT restricted.
        mainHandler.postDelayed({
            if (!isLeavingRestrictedScreen) return@postDelayed
            val root = rootInActiveWindow
            val activePkg = root?.packageName?.toString() ?: ""
            if (activePkg.isEmpty() || !SettingsGuardDetector.isSettingsOrInstallerPackage(activePkg)) {
                isLeavingRestrictedScreen = false
                cancelAttemptsOnRestrictedScreen = 0
                activeRestriction = null
                DebugState.settingsLockActive.value = false
                settingsLockOverlay.hide()
                return@postDelayed
            }
            val stillRestricted = SettingsGuardDetector.detectRestriction(
                packageName = activePkg,
                windowClassName = if (activePkg == lastSettingsPackage) lastSettingsClassName else "",
                appPackageName = applicationContext.packageName,
                rootNode = root
            )
            if (stillRestricted == null) {
                isLeavingRestrictedScreen = false
                cancelAttemptsOnRestrictedScreen = 0
                activeRestriction = null
                DebugState.settingsLockActive.value = false
                settingsLockOverlay.hide()
            } else {
                // Still on a restricted screen -> keep the overlay up with zero unprotected gap
                activeRestriction = stillRestricted
                settingsLockOverlay.show(stillRestricted.displayLabel)
            }
        }, 300L)
    }

    private fun handleSettingsGuard(
        event: AccessibilityEvent,
        packageName: String,
        rootNode: AccessibilityNodeInfo?
    ): Boolean {
        val eventType = event.eventType
        val isRelevantEvent = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED

        if (!isRelevantEvent) return settingsLockOverlay.isShowing

        val eventClass = event.className?.toString() ?: ""
        val isDialogClass = eventClass.contains("Dialog", ignoreCase = true)
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !isDialogClass && eventClass.isNotEmpty()) {
            // Avoid overwriting the Activity class name with generic widget class names
            val isGenericWidget = eventClass.startsWith("android.widget.") ||
                eventClass.startsWith("android.view.") ||
                eventClass.startsWith("androidx.recyclerview.")
            if (!isGenericWidget) {
                lastSettingsClassName = eventClass
            }
            lastSettingsPackage = packageName
        } else if (packageName != lastSettingsPackage) {
            lastSettingsPackage = packageName
            lastSettingsClassName = ""
        }

        val effectiveClass = if (isDialogClass) eventClass else lastSettingsClassName
        val restriction = SettingsGuardDetector.detectRestriction(
            packageName = packageName,
            windowClassName = effectiveClass,
            appPackageName = applicationContext.packageName,
            rootNode = rootNode
        )

        if (restriction == null) {
            // Regular Settings page (Wi-Fi, Display, Sound, Battery, homepage, etc.)
            if (settingsLockOverlay.isShowing &&
                (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || isLeavingRestrictedScreen)
            ) {
                isLeavingRestrictedScreen = false
                cancelAttemptsOnRestrictedScreen = 0
                activeRestriction = null
                DebugState.settingsLockActive.value = false
                settingsLockOverlay.hide()
            }
            return false
        }

        // Session unlocked -> allow ALL protected screens (Accessibility, App Info, Force Stop,
        // Uninstall, and Device Admin) until user leaves/minimizes Settings or turns screen off.
        if (isSettingsUnlocked) {
            return false
        }

        // Restricted screen detected!
        if (!PasswordManager.isPasswordSet(this)) {
            return false
        }

        // Immediately cover the restricted screen with zero delay and NO cooldown timer.
        activeRestriction = restriction
        DebugState.settingsLockActive.value = true
        settingsLockOverlay.show(restriction.displayLabel)
        return true
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "FocusGuard Diagnostics",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val text = "Monitored Pkg: ${DebugState.currentPackage.value}\n" +
                   "Shorts Detected: $isConsumingShorts\n" +
                   "Usage Secs: $currentSecondsCount"

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Focus Guard Diagnostic")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .build()
            
        manager.notify(NOTIFICATION_ID, notification)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        
        val packageName = event.packageName?.toString() ?: ""
        if (packageName.isEmpty()) return

        // Leaving Settings directly back to Focus Guard -> immediately auto-relock Settings session
        if (packageName == applicationContext.packageName) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                activeAlertedGamePackage = ""
                lastAlertedDistractingPackage = null
                if (isSettingsUnlocked || (::settingsLockOverlay.isInitialized && settingsLockOverlay.isShowing)) {
                    relockSettingsSession()
                }
            }
            return
        }

        // Minimizing Settings to SystemUI Recents/Overview -> immediately auto-relock
        if (packageName == "com.android.systemui" || packageName == "com.google.android.systemui") {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                val cls = event.className?.toString()?.lowercase() ?: ""
                if (cls.contains("recents") || cls.contains("overview")) {
                    if (isSettingsUnlocked || (::settingsLockOverlay.isInitialized && settingsLockOverlay.isShowing)) {
                        relockSettingsSession()
                    }
                }
            }
            return
        }

        // Do not relock or scan keyboard/IME windows (needed for typing password on overlay & in Settings)
        val isImePackage = packageName in cachedImePackages ||
            packageName.contains("inputmethod", ignoreCase = true) ||
            packageName.contains("honeyboard", ignoreCase = true) ||
            packageName.contains("gboard", ignoreCase = true)
        if (isImePackage) return

        DebugState.lastEventTime.value = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        DebugState.currentPackage.value = packageName
        currentForegroundPackage = packageName

        val rootNode = rootInActiveWindow

        // 0. Settings, Accessibility, Device Admin & App-Info/Uninstall Password Guard
        if (SettingsGuardDetector.isSettingsOrInstallerPackage(packageName)) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                activeAlertedGamePackage = ""
                lastAlertedDistractingPackage = null
            }
            if (::settingsLockOverlay.isInitialized) {
                val blocked = handleSettingsGuard(event, packageName, rootNode)
                if (blocked) return
            }
            // Regular Settings screens (Wi-Fi, Display, Sound, Battery, etc.) continue normally!
            return
        }

        // User left or minimized Settings/Installer to another app/launcher -> auto-relock immediately
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (isSettingsUnlocked || (::settingsLockOverlay.isInitialized && settingsLockOverlay.isShowing)) {
                relockSettingsSession()
            } else {
                lastSettingsPackage = ""
                lastSettingsClassName = ""
            }
        }

        // Study Mode game & distracting app alerts: play one random clip once per session WITHOUT closing the app
        if (::studyDetectionEngine.isInitialized && ::studyViolationHandler.isInitialized) {
            val isStudyModeOn = studyDetectionEngine.isStudyModeActive()
            val isGame = studyViolationHandler.isGameApp(packageName)
            val isDistracting = studyViolationHandler.isDistractingApp(packageName)

            if (isStudyModeOn && isGame) {
                lastAlertedDistractingPackage = null
                if (packageName != activeAlertedGamePackage) {
                    activeAlertedGamePackage = packageName
                    DebugState.studyViolationsBlocked.update { it + 1 }
                    studyViolationHandler.playViolationAlert()
                }
                return
            } else if (!isGame && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                activeAlertedGamePackage = ""
            } else if (!isStudyModeOn) {
                activeAlertedGamePackage = ""
            }

            if (isStudyModeOn && isDistracting) {
                if (packageName != lastAlertedDistractingPackage) {
                    lastAlertedDistractingPackage = packageName
                    DebugState.studyViolationsBlocked.update { it + 1 }
                    studyViolationHandler.playViolationAlert()
                }
                // Intentionally do NOT return or close the app so Reels/Shorts/adult checks keep running
            } else if (!isDistracting && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                lastAlertedDistractingPackage = null
            } else if (!isStudyModeOn) {
                lastAlertedDistractingPackage = null
            }
        }

        // Layer A fast-path (0ms): Dedicated & custom study apps bypass heavy DOM scanning
        if (::studyDetectionEngine.isInitialized && studyDetectionEngine.isDedicatedStudyApp(packageName)) {
            isConsumingShorts = false
            DebugState.isCurrentlyShorts.value = false
            studyDetectionEngine.onAccessibilityEvent(
                eventType = event.eventType,
                packageName = packageName,
                eventClassName = event.className?.toString() ?: "",
                rootNode = null,
                browserUrl = "",
                isCurrentlyYouTubeShorts = false
            )
            return
        }

        val browserUrl = if (packageName in BROWSER_PACKAGES) getBrowserUrl(rootNode) else ""
        val isNormalYouTubeInBrowser = (packageName in BROWSER_PACKAGES) && isNormalYouTubeUrl(browserUrl)

        // 1. Instant check on event text (fast path)
        val eventText = event.text?.joinToString(" ") ?: ""
        val shouldCheckEventTextForAdult = if (isNormalYouTubeInBrowser) {
            val eventSource = event.source
            eventSource != null && isSearchBarOrEditable(eventSource)
        } else {
            true
        }

        if (shouldCheckEventTextForAdult && containsAdultContent(eventText)) {
            rootNode?.let { clearAllEditableNodes(it) }
            triggerAdultBlock()
            return
        }

        if ((packageName in BROWSER_PACKAGES) && !isRemovalCooldownExpired() && containsDnsBypassTerm(eventText)) {
            rootNode?.let { clearAllEditableNodes(it) }
            triggerIntervention()
            return
        }

        if (rootNode == null) return

        // 2. Traversal for Adult Content & Browser DNS Tampering
        if (scanWindowForViolations(rootNode, packageName, isNormalYouTubeInBrowser)) {
            return
        }

        // 3. Short-Form Content Detection (YouTube Shorts, Instagram Reels, TikTok, Browser Shorts)
        val dumpBuilder = StringBuilder()
        val wasConsuming = isConsumingShorts
        isConsumingShorts = checkIsShortFormContent(packageName, rootNode, dumpBuilder, browserUrl)
        currentShortsPackage = if (isConsumingShorts) packageName else ""
        
        if (packageName == "com.google.android.youtube" || packageName == "com.instagram.android") {
            DebugState.lastUiDump.value = dumpBuilder.toString().take(10000)
        }
        
        DebugState.isCurrentlyShorts.value = isConsumingShorts

        // Video Lecture & Study Detection (Layers B, C, D — strictly debounced & 50-node capped)
        if (::studyDetectionEngine.isInitialized) {
            studyDetectionEngine.onAccessibilityEvent(
                eventType = event.eventType,
                packageName = packageName,
                eventClassName = event.className?.toString() ?: "",
                rootNode = rootNode,
                browserUrl = browserUrl,
                isCurrentlyYouTubeShorts = isConsumingShorts && packageName == "com.google.android.youtube"
            )
        }
        
        if (isConsumingShorts) {
            if (!wasConsuming) {
                DebugState.shortsDetectedCount.update { it + 1 }
                Log.d(TAG, "Shorts detected in package: $packageName")
            }
            if (isQuotaExhaustedToday) {
                Log.i(TAG, "Quota already exhausted today - blocking instantly on event!")
                if (packageName == "com.google.android.youtube") {
                    blockYouTubeShorts()
                } else {
                    DebugState.blockTriggers.update { it + 1 }
                    blockContent()
                }
                return
            }
        }
        
        updateNotification()
    }

    private fun scanWindowForViolations(node: AccessibilityNodeInfo, packageName: String, isNormalYouTubeInBrowser: Boolean): Boolean {
        val text = node.text?.toString() ?: ""
        val desc = node.contentDescription?.toString() ?: ""
        val combined = "$text $desc"

        val checkAdult = if (isNormalYouTubeInBrowser) {
            isSearchBarOrEditable(node)
        } else {
            true
        }

        if (checkAdult && containsAdultContent(combined)) {
            clearNodeText(node)
            rootInActiveWindow?.let { clearAllEditableNodes(it) }
            triggerAdultBlock()
            return true
        }

        if ((packageName in BROWSER_PACKAGES) && !isRemovalCooldownExpired() && containsDnsBypassTerm(combined)) {
            clearNodeText(node)
            rootInActiveWindow?.let { clearAllEditableNodes(it) }
            triggerIntervention()
            return true
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (scanWindowForViolations(child, packageName, isNormalYouTubeInBrowser)) {
                return true
            }
        }
        return false
    }

    private fun clearNodeText(node: AccessibilityNodeInfo) {
        try {
            if (node.isEditable) {
                val args = android.os.Bundle()
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear node text: ${e.message}")
        }
    }

    private fun clearAllEditableNodes(root: AccessibilityNodeInfo) {
        try {
            if (root.isEditable || isSearchBarOrEditable(root)) {
                val args = android.os.Bundle()
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                root.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
            for (i in 0 until root.childCount) {
                val child = root.getChild(i) ?: continue
                clearAllEditableNodes(child)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in clearAllEditableNodes: ${e.message}")
        }
    }

    private fun isSearchBarOrEditable(node: AccessibilityNodeInfo): Boolean {
        if (node.isEditable || node.isFocused) return true
        val cls = node.className?.toString()?.lowercase() ?: ""
        if (cls.contains("edittext") || cls.contains("autocompletetextview")) return true
        val viewId = node.viewIdResourceName?.lowercase() ?: ""
        return viewId.contains("url") || viewId.contains("search") || viewId.contains("omnibox") ||
               viewId.contains("address") || viewId.contains("query") || viewId.contains("toolbar")
    }

    private fun triggerAdultBlock() {
        isConsumingShorts = false
        // If Study Mode is active, trigger alarm audio alert (4s cooldown) before closing
        if (::studyDetectionEngine.isInitialized && ::studyViolationHandler.isInitialized &&
            studyDetectionEngine.isStudyModeActive()
        ) {
            DebugState.studyViolationsBlocked.update { it + 1 }
            studyViolationHandler.playViolationAlert()
        }
        // Stealth Mode outside Study Mode: silently clear input and exit without opening BlockScreen or showing notifications
        performGlobalAction(GLOBAL_ACTION_BACK)
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    private fun triggerIntervention() {
        performGlobalAction(GLOBAL_ACTION_HOME)
        
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            putExtra("show_intervention_screen", true)
        }
        startActivity(intent)
        isConsumingShorts = false 
    }

    private fun checkIsShortFormContent(
        packageName: String,
        node: AccessibilityNodeInfo,
        dumpBuilder: StringBuilder,
        browserUrl: String
    ): Boolean {
        if (packageName.contains("zhiliaoapp") || packageName.contains("tiktok")) {
            DebugState.detectionReason.value = "TikTok app"
            return true
        }

        if (packageName in BROWSER_PACKAGES) {
            val url = if (browserUrl.isNotEmpty()) browserUrl else getBrowserUrl(node)
            val isBrowserShorts = url.contains("youtube.com/shorts/") ||
                                 url.contains("instagram.com/reel/") ||
                                 url.contains("tiktok.com")
            if (isBrowserShorts) {
                DebugState.detectionReason.value = "Browser shorts URL: $url"
            }
            return isBrowserShorts
        }

        if (packageName == "com.instagram.android") {
            if (isInstagramReel(node, dumpBuilder)) {
                return true
            }
        }

        if (packageName == "com.google.android.youtube") {
            return searchNodeForYouTubeShorts(node, dumpBuilder)
        }

        return false
    }

    private fun isInstagramReel(node: AccessibilityNodeInfo, dumpBuilder: StringBuilder): Boolean {
        var hasMatchingViewId = false
        var hasReelsOrAudioHeader = false
        var hasPlayerActions = false

        fun traverse(n: AccessibilityNodeInfo?) {
            if (n == null) return
            val viewId = n.viewIdResourceName?.lowercase() ?: ""
            val text = n.text?.toString()?.lowercase() ?: ""
            val desc = n.contentDescription?.toString()?.lowercase() ?: ""
            val cls = n.className?.toString() ?: ""

            if (viewId.isNotEmpty() || desc.isNotEmpty() || text.isNotEmpty()) {
                dumpBuilder.append("cls:$cls id:$viewId desc:$desc txt:$text\n")
            }

            if (SHORT_FORM_VIEW_IDS.any { viewId.contains(it) }) {
                hasMatchingViewId = true
                DebugState.detectionReason.value = "Instagram viewId: $viewId"
                return
            }

            if (text.contains("original audio") || desc.contains("original audio") ||
                text.contains("remix") || desc.contains("remix") ||
                text == "reels" || desc == "reels" || desc.contains("reel by")) {
                hasReelsOrAudioHeader = true
            }

            if (desc.contains("like") || desc.contains("comment") || desc.contains("share") ||
                desc.contains("reshare") || viewId.contains("like_button") || viewId.contains("comment_button") ||
                viewId.contains("ufi")) {
                hasPlayerActions = true
            }

            for (i in 0 until n.childCount) {
                traverse(n.getChild(i))
                if (hasMatchingViewId || (hasReelsOrAudioHeader && hasPlayerActions)) return
            }
        }

        traverse(node)
        if (hasMatchingViewId) return true
        if (hasReelsOrAudioHeader && hasPlayerActions) {
            DebugState.detectionReason.value = "Instagram Reel (header + actions)"
            return true
        }
        return false
    }

    private fun searchNodeForYouTubeShorts(node: AccessibilityNodeInfo?, dumpBuilder: StringBuilder): Boolean {
        if (node == null) return false

        val viewId = node.viewIdResourceName?.lowercase() ?: ""
        val contentDesc = node.contentDescription?.toString()?.lowercase()?.trim() ?: ""
        val className = node.className?.toString() ?: ""
        val text = node.text?.toString()?.lowercase()?.trim() ?: ""

        if (viewId.isNotEmpty() || contentDesc.isNotEmpty() || text.isNotEmpty()) {
            dumpBuilder.append("cls:$className id:$viewId desc:$contentDesc txt:$text\n")
        }

        if (viewId in YOUTUBE_SHORTS_VIEW_IDS) {
            DebugState.detectionReason.value = "YouTube Shorts viewId: $viewId"
            return true
        }

        if ((text == "shorts" || contentDesc == "shorts") && (node.isSelected || node.parent?.isSelected == true)) {
            DebugState.detectionReason.value = "YouTube Shorts tab selected"
            return true
        }

        for (i in 0 until node.childCount) {
            if (searchNodeForYouTubeShorts(node.getChild(i), dumpBuilder)) {
                return true
            }
        }
        return false
    }

    private fun startTracking() {
        trackingJob?.cancel()
        trackingJob = serviceScope.launch {
            DebugState.timerRunning.value = true
            var lastTrackedDate = repository.getTodayDateLabel()
            while (isActive) {
                delay(1000) // Tick every second
                DebugState.lastTimerTick.value = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
                val todayDate = repository.getTodayDateLabel()
                if (todayDate != lastTrackedDate) {
                    currentSecondsCount = 0
                    lastTrackedDate = todayDate
                    isQuotaExhaustedToday = false
                }

                val config = repository.configDao.getConfig() ?: com.example.data.AppConfig()
                DebugState.dbConfigStatus.value = "Enabled: ${config.isAppEnabled} Limit: ${config.dailyQuotaMinutes}"

                val usage = repository.usageDao.getUsage(todayDate)
                val minutesUsed = usage?.minutesUsed ?: 0

                val now = System.currentTimeMillis()
                if (::studyDetectionEngine.isInitialized) {
                    studyDetectionEngine.onTick(now, currentForegroundPackage)
                }
                val isTemporarilyUnlocked = config.temporaryUnlockUntil > now
                isQuotaExhaustedToday = config.isAppEnabled && !isTemporarilyUnlocked && (minutesUsed >= config.dailyQuotaMinutes)

                if (isConsumingShorts) {
                    if (config.isAppEnabled) {
                        if (isTemporarilyUnlocked) {
                            continue 
                        }

                        if (isQuotaExhaustedToday) {
                            Log.i(TAG, "Block trigger executed!")
                            if (currentShortsPackage == "com.google.android.youtube") {
                                blockYouTubeShorts()
                            } else {
                                DebugState.blockTriggers.update { it + 1 }
                                blockContent()
                            }
                        } else {
                            currentSecondsCount++
                            DebugState.timerUpdates.update { it + 1 }
                            Log.d(TAG, "Timer incremented: $currentSecondsCount seconds")
                            
                            if (currentSecondsCount >= 60) {
                                currentSecondsCount = 0
                                incrementMinute(todayDate)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun incrementMinute(dateLabel: String) {
        Log.i(TAG, "Incrementing usage minute in DB")
        val usage = repository.usageDao.getUsage(dateLabel)
        val newMinutes = if (usage != null) {
            val updated = usage.copy(
                minutesUsed = usage.minutesUsed + 1,
                lastUpdatedMillis = System.currentTimeMillis()
            )
            repository.usageDao.insertUsage(updated)
            updated.minutesUsed
        } else {
            val initial = com.example.data.DailyUsage(
                dateLabel = dateLabel,
                minutesUsed = 1,
                lastUpdatedMillis = System.currentTimeMillis()
            )
            repository.usageDao.insertUsage(initial)
            initial.minutesUsed
        }
        val config = repository.configDao.getConfig() ?: com.example.data.AppConfig()
        if (newMinutes >= config.dailyQuotaMinutes) {
            isQuotaExhaustedToday = true
        }
        DebugState.dbWrites.update { it + 1 }
    }

    private fun blockYouTubeShorts() {
        val shouldTrigger = synchronized(youtubeBackLock) {
            val now = System.currentTimeMillis()
            if (now - lastYouTubeBackBlockTime >= 600L) {
                lastYouTubeBackBlockTime = now
                true
            } else {
                false
            }
        }
        if (shouldTrigger) {
            isConsumingShorts = false
            DebugState.blockTriggers.update { it + 1 }
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    private fun blockContent() {
        isConsumingShorts = false
        // Step 1: Press BACK first so Instagram exits the Reel player back to normal DMs or Feed
        performGlobalAction(GLOBAL_ACTION_BACK)
        serviceScope.launch(Dispatchers.Main) {
            delay(150)
            performGlobalAction(GLOBAL_ACTION_HOME)
            val intent = Intent(this@ContentBlockerAccessibilityService, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                putExtra("show_block_screen", true)
            }
            startActivity(intent)
        }
    }

    private fun getTodayDateLabel(): String {
        return repository.getTodayDateLabel()
    }

    override fun onInterrupt() {
        Log.i(TAG, "Service Interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.i(TAG, "Service Destroyed")
        DebugState.isServiceConnected.value = false
        DebugState.settingsLockActive.value = false
        DebugState.settingsSessionUnlocked.value = false
        try {
            unregisterReceiver(screenOffReceiver)
        } catch (_: Exception) {
        }
        mainHandler.removeCallbacksAndMessages(null)
        if (::settingsLockOverlay.isInitialized) {
            settingsLockOverlay.hide()
        }
        if (::studyViolationHandler.isInitialized) {
            studyViolationHandler.release()
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(NOTIFICATION_ID)
        serviceScope.cancel()
    }
}

