package com.example.security

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Manages the one-time Settings/Accessibility protection password.
 * Stores only a per-device salted PBKDF2-HMAC-SHA256 hash (never plaintext)
 * inside private SharedPreferences.
 */
object PasswordManager {

    private const val PREFS_NAME = "focus_guard_security_prefs"
    private const val KEY_HASH = "password_hash"
    private const val KEY_SALT = "password_salt"
    private const val KEY_ALGORITHM = "hash_algorithm"
    private const val KEY_ITERATIONS = "hash_iterations"

    private const val SALT_BYTES = 16
    private const val KEY_LENGTH_BITS = 256
    private const val DEFAULT_ITERATIONS = 100_000
    private const val ALG_PBKDF2_SHA256 = "PBKDF2WithHmacSHA256"
    private const val ALG_SHA256_ITERATED = "SHA256_ITERATED"

    const val MIN_PASSWORD_LENGTH = 4
    private const val MAX_FAILED_ATTEMPTS = 5
    private const val LOCKOUT_DURATION_MS = 30_000L

    @Volatile private var failedAttempts = 0
    @Volatile private var lockoutUntilElapsedMs = 0L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isPasswordSet(context: Context): Boolean {
        val p = prefs(context)
        return !p.getString(KEY_HASH, null).isNullOrEmpty() &&
            !p.getString(KEY_SALT, null).isNullOrEmpty()
    }

    /**
     * One-time password creation. Returns false if a password is already set
     * or if the supplied password is shorter than [MIN_PASSWORD_LENGTH].
     */
    fun setPasswordOnce(context: Context, rawPassword: String): Boolean {
        val trimmed = rawPassword.trim()
        if (trimmed.length < MIN_PASSWORD_LENGTH) return false
        if (isPasswordSet(context)) return false

        val salt = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(salt)

        val (algorithm, hash) = deriveHash(trimmed, salt, DEFAULT_ITERATIONS)

        return prefs(context).edit()
            .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putString(KEY_ALGORITHM, algorithm)
            .putInt(KEY_ITERATIONS, DEFAULT_ITERATIONS)
            .commit()
    }

    fun isLockedOut(): Boolean {
        val remaining = lockoutUntilElapsedMs - SystemClock.elapsedRealtime()
        return remaining > 0L
    }

    fun remainingLockoutSeconds(): Int {
        val remainingMs = lockoutUntilElapsedMs - SystemClock.elapsedRealtime()
        return if (remainingMs > 0L) ((remainingMs + 999L) / 1000L).toInt() else 0
    }

    /**
     * Verifies [candidate] against the stored salted hash using constant-time comparison.
     * Tracks repeated failures and enforces an in-overlay cooldown while keeping
     * the lock overlay active.
     */
    fun verifyPassword(context: Context, candidate: String): VerifyResult {
        if (isLockedOut()) {
            return VerifyResult.LockedOut(remainingLockoutSeconds())
        }
        val p = prefs(context)
        val saltB64 = p.getString(KEY_SALT, null) ?: return VerifyResult.NotConfigured
        val expectedHashB64 = p.getString(KEY_HASH, null) ?: return VerifyResult.NotConfigured
        val algorithm = p.getString(KEY_ALGORITHM, ALG_PBKDF2_SHA256) ?: ALG_PBKDF2_SHA256
        val iterations = p.getInt(KEY_ITERATIONS, DEFAULT_ITERATIONS)

        val salt = Base64.decode(saltB64, Base64.NO_WRAP)
        val expectedHash = Base64.decode(expectedHashB64, Base64.NO_WRAP)

        val actualHash = deriveHashWithAlgorithm(candidate.trim(), salt, iterations, algorithm)
        val matches = MessageDigest.isEqual(expectedHash, actualHash)

        if (matches) {
            failedAttempts = 0
            lockoutUntilElapsedMs = 0L
            return VerifyResult.Success
        }

        failedAttempts++
        if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
            lockoutUntilElapsedMs = SystemClock.elapsedRealtime() + LOCKOUT_DURATION_MS
            failedAttempts = 0
            return VerifyResult.LockedOut(remainingLockoutSeconds())
        }
        return VerifyResult.WrongPassword(MAX_FAILED_ATTEMPTS - failedAttempts)
    }

    private fun deriveHash(password: String, salt: ByteArray, iterations: Int): Pair<String, ByteArray> {
        return try {
            ALG_PBKDF2_SHA256 to derivePbkdf2(password, salt, iterations)
        } catch (_: Exception) {
            ALG_SHA256_ITERATED to deriveIteratedSha256(password, salt, iterations)
        }
    }

    private fun deriveHashWithAlgorithm(
        password: String,
        salt: ByteArray,
        iterations: Int,
        algorithm: String
    ): ByteArray {
        return when (algorithm) {
            ALG_PBKDF2_SHA256 -> derivePbkdf2(password, salt, iterations)
            else -> deriveIteratedSha256(password, salt, iterations)
        }
    }

    private fun derivePbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(ALG_PBKDF2_SHA256)
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    private fun deriveIteratedSha256(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        var result = digest.digest(password.toByteArray(Charsets.UTF_8))
        val rounds = iterations.coerceAtMost(20_000)
        for (i in 1 until rounds) {
            digest.reset()
            digest.update(salt)
            result = digest.digest(result)
        }
        return result
    }

    sealed class VerifyResult {
        data object Success : VerifyResult()
        data class WrongPassword(val attemptsRemaining: Int) : VerifyResult()
        data class LockedOut(val secondsRemaining: Int) : VerifyResult()
        data object NotConfigured : VerifyResult()
    }
}
