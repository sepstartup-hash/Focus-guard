package com.example.study

import android.content.Context
import android.content.pm.ApplicationInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles Study Mode violations (games and adult/explicit content):
 * - Detects games via ApplicationInfo.CATEGORY_GAME (API 26+) / FLAG_IS_GAME and
 *   built-in + user-configured blocked game packages.
 * - Plays one of the configured custom alert audio files randomly on USAGE_ALARM
 *   with a strict 4-second cooldown, keeping memory usage minimal for 4GB RAM devices.
 */
class StudyViolationHandler(
    private val context: Context,
    private val ioScope: CoroutineScope
) {
    private val tag = "StudyViolationHandler"

    companion object {
        private const val ALERT_COOLDOWN_MS = 4_000L
        private const val MAX_CACHE_SIZE = 100

        private val DEFAULT_GAME_PACKAGES = setOf(
            "com.pubg.imobile",
            "com.tencent.ig",
            "com.pubg.krmobile",
            "com.dts.freefireth",
            "com.dts.freefiremax",
            "com.mojang.minecraftpe",
            "com.activision.callofduty.shooter",
            "com.supercell.clashofclans",
            "com.supercell.clashroyale",
            "com.supercell.brawlstars",
            "com.roblox.client",
            "com.mihoyo.genshinimpact",
            "com.kiloo.subwaysurf",
            "com.imangi.templerun",
            "com.imangi.templerun2",
            "com.innersloth.spacemafia",
            "com.ludo.king",
            "com.mobile.legends",
            "com.garena.game.codm",
            "com.gameloft.android.anmp.glofta9hm",
            "com.ea.gp.fifamobile",
            "com.konami.pesam",
            "com.chess",
            "com.dream11.fantasy.cricket.football.kabaddi"
        )

        private val DEFAULT_GAME_KEYWORDS = listOf(
            "bgmi",
            "freefire",
            "free.fire",
            "minecraft",
            "callofduty",
            "pubg",
            "roblox",
            "subwaysurf",
            "clashofclans",
            "clashroyale",
            "brawlstars",
            "genshin",
            "com.gameloft.",
            "com.ea.game.",
            "com.miniclip."
        )

        private val DEFAULT_DISTRACTING_PACKAGES = setOf(
            // Social Media
            "com.instagram.android",
            "com.instagram.lite",
            "com.snapchat.android",
            "com.facebook.katana",
            "com.facebook.lite",
            "com.facebook.orca",
            "com.reddit.frontpage",
            "com.twitter.android",
            "com.discord",
            "com.zhiliaoapp.musically",
            // OTT & Streaming
            "com.netflix.mediaclient",
            "com.amazon.avod.thirdpartyclient",
            "com.amazon.amazonvideo.livingroom",
            "in.startv.hotstar",
            "com.jio.media.ondemand",
            "com.sonyliv",
            "com.sony.liv",
            "com.graymatrix.did",
            "com.mxtech.videoplayer.ad"
        )
    }

    private val gameCheckCache = LinkedHashMap<String, Boolean>(32, 0.75f, true)
    private val playerLock = Any()
    private var mediaPlayer: MediaPlayer? = null

    @Volatile
    private var lastAlertElapsedMs = 0L

    fun invalidateCache() {
        synchronized(gameCheckCache) {
            gameCheckCache.clear()
        }
    }

    /**
     * Checks whether [packageName] is a gaming app via custom list, built-in game list,
     * or Android's ApplicationInfo game category.
     */
    @Suppress("DEPRECATION")
    fun isGameApp(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        if (pkg.isEmpty() || pkg == context.packageName.lowercase()) return false

        // Always honor live user-configured custom blocked games list immediately
        val customBlocked = StudyModePrefs.getCustomBlockedGames(context)
        if (pkg in customBlocked) return true

        synchronized(gameCheckCache) {
            gameCheckCache[pkg]?.let { return it }
        }

        val isGame = when {
            pkg in DEFAULT_GAME_PACKAGES -> true
            DEFAULT_GAME_KEYWORDS.any { pkg.contains(it) } -> true
            else -> try {
                val appInfo = context.packageManager.getApplicationInfo(packageName, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appInfo.category == ApplicationInfo.CATEGORY_GAME ||
                        (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
                } else {
                    (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
                }
            } catch (_: Exception) {
                false
            }
        }

        synchronized(gameCheckCache) {
            if (gameCheckCache.size >= MAX_CACHE_SIZE) {
                val eldestKey = gameCheckCache.entries.firstOrNull()?.key
                if (eldestKey != null) gameCheckCache.remove(eldestKey)
            }
            gameCheckCache[pkg] = isGame
        }
        return isGame
    }

    /**
     * Checks whether [packageName] matches the built-in distracting apps list
     * (social media & OTT/streaming) or user-selected distracting apps.
     */
    fun isDistractingApp(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        if (pkg.isEmpty() || pkg == context.packageName.lowercase()) return false
        if (pkg in DEFAULT_DISTRACTING_PACKAGES) return true
        val customDistracting = StudyModePrefs.getCustomDistractingPackages(context)
        return pkg in customDistracting
    }

    /**
     * Plays a random configured alert audio file on USAGE_ALARM with a 4-second cooldown.
     * Falls back to the system default alarm sound if no custom audio files are configured.
     */
    fun playViolationAlert() {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed - lastAlertElapsedMs < ALERT_COOLDOWN_MS) {
            return
        }
        lastAlertElapsedMs = nowElapsed

        ioScope.launch(Dispatchers.IO) {
            try {
                val configured = StudyModePrefs.getAlertAudioUris(context).toList()
                val chosenUri: Uri? = if (configured.isNotEmpty()) {
                    Uri.parse(configured.random())
                } else {
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                }

                if (chosenUri == null) return@launch
                playUriOnAlarmStream(chosenUri)
            } catch (e: Exception) {
                Log.w(tag, "Failed to play study violation alert: ${e.message}")
                // Fallback to default alarm if a persisted custom URI became invalid
                try {
                    val fallback = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    if (fallback != null) playUriOnAlarmStream(fallback)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun playUriOnAlarmStream(uri: Uri) {
        synchronized(playerLock) {
            releasePlayerLocked()
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val mp = MediaPlayer()
            try {
                mp.setAudioAttributes(attrs)
                mp.setDataSource(context.applicationContext, uri)
                mp.isLooping = false
                mp.setOnCompletionListener { completed ->
                    synchronized(playerLock) {
                        if (mediaPlayer === completed) {
                            releasePlayerLocked()
                        } else {
                            try {
                                completed.release()
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
                mp.setOnErrorListener { errored, _, _ ->
                    synchronized(playerLock) {
                        if (mediaPlayer === errored) {
                            releasePlayerLocked()
                        } else {
                            try {
                                errored.release()
                            } catch (_: Exception) {
                            }
                        }
                    }
                    true
                }
                mp.setOnPreparedListener { prepared ->
                    try {
                        prepared.start()
                    } catch (_: Exception) {
                        synchronized(playerLock) {
                            if (mediaPlayer === prepared) releasePlayerLocked()
                        }
                    }
                }
                mediaPlayer = mp
                mp.prepareAsync()
            } catch (e: Exception) {
                try {
                    mp.release()
                } catch (_: Exception) {
                }
                if (mediaPlayer === mp) mediaPlayer = null
                throw e
            }
        }
    }

    private fun releasePlayerLocked() {
        val current = mediaPlayer ?: return
        mediaPlayer = null
        try {
            if (current.isPlaying) current.stop()
        } catch (_: Exception) {
        }
        try {
            current.release()
        } catch (_: Exception) {
        }
    }

    fun release() {
        synchronized(playerLock) {
            releasePlayerLocked()
        }
    }
}
