package com.example.study

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.DebugState

/**
 * Lightweight SharedPreferences store for persistent Study Mode state,
 * custom whitelisted study apps, custom blocked games, one-time locked
 * alert audio slots (alert_audio_uri_1..3), and the optional study debug toggle.
 */
object StudyModePrefs {

    private const val PREFS_NAME = "focus_guard_study_prefs"
    private const val KEY_STUDY_MODE_END_TIME = "study_mode_end_time"
    private const val KEY_CUSTOM_STUDY_PACKAGES = "custom_study_packages"
    private const val KEY_CUSTOM_BLOCKED_GAMES = "custom_blocked_games"
    private const val KEY_CUSTOM_DISTRACTING_PACKAGES = "custom_distracting_packages"
    private const val KEY_STUDY_DEBUG_ENABLED = "study_debug_enabled"

    // One-time onboarding alert audio slots & permanent lock flag
    const val KEY_ALERT_AUDIO_URI_1 = "alert_audio_uri_1"
    const val KEY_ALERT_AUDIO_URI_2 = "alert_audio_uri_2"
    const val KEY_ALERT_AUDIO_URI_3 = "alert_audio_uri_3"
    const val KEY_AUDIO_SETUP_LOCKED = "isAudioSetupLocked"

    private val AUDIO_SLOT_KEYS = listOf(
        KEY_ALERT_AUDIO_URI_1,
        KEY_ALERT_AUDIO_URI_2,
        KEY_ALERT_AUDIO_URI_3
    )

    const val STUDY_MODE_DURATION_MS = 30L * 60L * 1000L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getStudyModeEndTime(context: Context): Long =
        prefs(context).getLong(KEY_STUDY_MODE_END_TIME, 0L)

    fun setStudyModeEndTime(context: Context, endTimeMs: Long) {
        prefs(context).edit().putLong(KEY_STUDY_MODE_END_TIME, endTimeMs).apply()
        DebugState.studyModeEndTimeMs.value = endTimeMs
        DebugState.studyModeRemainingMinutes.value = computeRemainingMinutes(endTimeMs)
    }

    fun activateStudyMode(context: Context, nowMs: Long = System.currentTimeMillis()): Long {
        val endTime = nowMs + STUDY_MODE_DURATION_MS
        setStudyModeEndTime(context, endTime)
        return endTime
    }

    fun clearStudyMode(context: Context) {
        setStudyModeEndTime(context, 0L)
    }

    fun isStudyModeActive(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val end = getStudyModeEndTime(context)
        return end > nowMs
    }

    fun computeRemainingMinutes(endTimeMs: Long, nowMs: Long = System.currentTimeMillis()): Int {
        val diff = endTimeMs - nowMs
        if (diff <= 0L) return 0
        return ((diff + 59_999L) / 60_000L).toInt()
    }

    fun getCustomStudyPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_CUSTOM_STUDY_PACKAGES, emptySet())
            ?.toSet()
            ?: emptySet()

    fun addCustomStudyPackage(context: Context, packageName: String): Boolean {
        val normalized = normalizePackageName(packageName) ?: return false
        val updated = getCustomStudyPackages(context).toMutableSet()
        if (!updated.add(normalized)) return false
        prefs(context).edit().putStringSet(KEY_CUSTOM_STUDY_PACKAGES, updated).apply()
        return true
    }

    fun removeCustomStudyPackage(context: Context, packageName: String) {
        val updated = getCustomStudyPackages(context).toMutableSet()
        if (updated.remove(packageName.trim().lowercase())) {
            prefs(context).edit().putStringSet(KEY_CUSTOM_STUDY_PACKAGES, updated).apply()
        }
    }

    fun getCustomBlockedGames(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_CUSTOM_BLOCKED_GAMES, emptySet())
            ?.toSet()
            ?: emptySet()

    fun addCustomBlockedGame(context: Context, packageName: String): Boolean {
        val normalized = normalizePackageName(packageName) ?: return false
        val updated = getCustomBlockedGames(context).toMutableSet()
        if (!updated.add(normalized)) return false
        prefs(context).edit().putStringSet(KEY_CUSTOM_BLOCKED_GAMES, updated).apply()
        return true
    }

    fun removeCustomBlockedGame(context: Context, packageName: String) {
        val updated = getCustomBlockedGames(context).toMutableSet()
        if (updated.remove(packageName.trim().lowercase())) {
            prefs(context).edit().putStringSet(KEY_CUSTOM_BLOCKED_GAMES, updated).apply()
        }
    }

    fun getCustomDistractingPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_CUSTOM_DISTRACTING_PACKAGES, emptySet())
            ?.toSet()
            ?: emptySet()

    fun addCustomDistractingPackage(context: Context, packageName: String): Boolean {
        val normalized = normalizePackageName(packageName) ?: return false
        val updated = getCustomDistractingPackages(context).toMutableSet()
        if (!updated.add(normalized)) return false
        prefs(context).edit().putStringSet(KEY_CUSTOM_DISTRACTING_PACKAGES, updated).apply()
        return true
    }

    fun removeCustomDistractingPackage(context: Context, packageName: String) {
        val updated = getCustomDistractingPackages(context).toMutableSet()
        if (updated.remove(packageName.trim().lowercase())) {
            prefs(context).edit().putStringSet(KEY_CUSTOM_DISTRACTING_PACKAGES, updated).apply()
        }
    }

    // -------------------------------------------------------------------------
    // One-Time Locked Alert Audio Slots (alert_audio_uri_1..3)
    // -------------------------------------------------------------------------

    fun isAudioSetupLocked(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUDIO_SETUP_LOCKED, false)

    /**
     * Returns the 3 fixed alert audio slots (index 0 -> alert_audio_uri_1, etc.).
     * Unset slots are returned as empty strings.
     */
    fun getAlertAudioSlots(context: Context): List<String> {
        val p = prefs(context)
        return AUDIO_SLOT_KEYS.map { key -> p.getString(key, "") ?: "" }
    }

    /**
     * Returns all non-empty configured alert audio URIs for random playback.
     */
    fun getAlertAudioUris(context: Context): Set<String> =
        getAlertAudioSlots(context).filter { it.isNotBlank() }.toSet()

    /**
     * Saves up to 3 custom alert audio URIs and permanently sets isAudioSetupLocked = true.
     * Refuses to overwrite if isAudioSetupLocked is already true.
     */
    fun saveOnboardingAudioAndLock(
        context: Context,
        uri1: String?,
        uri2: String?,
        uri3: String?
    ): Boolean {
        val p = prefs(context)
        if (p.getBoolean(KEY_AUDIO_SETUP_LOCKED, false)) {
            return false
        }
        return p.edit()
            .putString(KEY_ALERT_AUDIO_URI_1, uri1?.trim().orEmpty())
            .putString(KEY_ALERT_AUDIO_URI_2, uri2?.trim().orEmpty())
            .putString(KEY_ALERT_AUDIO_URI_3, uri3?.trim().orEmpty())
            .putBoolean(KEY_AUDIO_SETUP_LOCKED, true)
            .commit()
    }

    fun getAudioDisplayName(context: Context, uriString: String): String {
        if (uriString.isBlank()) return ""
        return try {
            val uri = Uri.parse(uriString)
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
            uri.lastPathSegment?.substringAfterLast('/') ?: "Audio File"
        } catch (_: Exception) {
            "Audio File"
        }
    }

    fun isStudyDebugEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_STUDY_DEBUG_ENABLED, false)

    fun setStudyDebugEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_STUDY_DEBUG_ENABLED, enabled).apply()
        DebugState.studyDebugEnabled.value = enabled
    }

    fun syncDebugState(context: Context) {
        val endTime = getStudyModeEndTime(context)
        DebugState.studyModeEndTimeMs.value = endTime
        DebugState.studyModeRemainingMinutes.value = computeRemainingMinutes(endTime)
        DebugState.studyDebugEnabled.value = isStudyDebugEnabled(context)
    }

    private fun normalizePackageName(raw: String): String? {
        val clean = raw.trim().lowercase()
        if (clean.length < 3 || !clean.contains('.')) return null
        val valid = clean.all { it.isLetterOrDigit() || it == '.' || it == '_' }
        return if (valid) clean else null
    }
}
