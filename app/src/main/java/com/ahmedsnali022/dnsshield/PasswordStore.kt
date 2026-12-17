package com.ahmedsnali022.dnsshield

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The app password: PBKDF2-HMAC-SHA256 over a random salt. Only the salt and
 * the derived key are stored; the password itself is never kept.
 */
object PasswordStore {

    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16

    fun setPassword(prefs: Prefs, password: String) {
        val salt = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(salt)
        val hash = derive(password, salt, ITERATIONS)
        prefs.savePassword(
            Base64.encodeToString(salt, Base64.NO_WRAP),
            Base64.encodeToString(hash, Base64.NO_WRAP),
            ITERATIONS
        )
    }

    fun verify(prefs: Prefs, password: String): Boolean {
        if (password.isEmpty()) return false
        val saltText = prefs.passwordSalt ?: return false
        val hashText = prefs.passwordHash ?: return false
        return try {
            val salt = Base64.decode(saltText, Base64.NO_WRAP)
            val expected = Base64.decode(hashText, Base64.NO_WRAP)
            val actual = derive(password, salt, prefs.passwordIterations)
            MessageDigest.isEqual(expected, actual)
        } catch (_: Throwable) {
            false
        }
    }

    private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }
}
