package com.ahmedsnali022.dnsshield

import android.content.Context
import android.content.SharedPreferences

/**
 * The whole app's state: one DoH address, whether the user wants the VPN on,
 * which apps skip it, what the service last reported, and the password
 * verifier (never the password itself).
 */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("dnsshield", Context.MODE_PRIVATE)

    var dohUrl: String
        get() = sp.getString(KEY_DOH, DEFAULT_DOH)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_DOH
        set(value) = sp.edit().putString(KEY_DOH, value.trim()).apply()

    /** True while the user wants DNS Shield running (used to restart it after a reboot). */
    var enabled: Boolean
        get() = sp.getBoolean(KEY_ENABLED, false)
        set(value) = sp.edit().putBoolean(KEY_ENABLED, value).apply()

    fun excludedApps(): Set<String> =
        sp.getStringSet(KEY_EXCLUDED, emptySet())?.toSet() ?: emptySet()

    fun setExcluded(packageName: String, excluded: Boolean) {
        val next = excludedApps().toMutableSet()
        if (excluded) next.add(packageName) else next.remove(packageName)
        sp.edit().putStringSet(KEY_EXCLUDED, next).apply()
    }

    fun setState(state: String, message: String?) {
        sp.edit().putString(KEY_STATE, state).putString(KEY_STATE_MESSAGE, message).apply()
    }

    fun state(): String = sp.getString(KEY_STATE, STATE_STOPPED) ?: STATE_STOPPED

    fun stateMessage(): String? = sp.getString(KEY_STATE_MESSAGE, null)?.takeIf { it.isNotBlank() }

    /** The tunnel is up. */
    fun isRunning(): Boolean = state() == STATE_RUNNING

    /** The tunnel is up, or on its way back up. */
    fun isActive(): Boolean = state() == STATE_RUNNING || state() == STATE_RECONNECTING

    // ---- password (salt + PBKDF2 hash only) ----

    fun hasPassword(): Boolean =
        !sp.getString(KEY_PW_HASH, null).isNullOrEmpty() && !sp.getString(KEY_PW_SALT, null).isNullOrEmpty()

    val passwordSalt: String?
        get() = sp.getString(KEY_PW_SALT, null)

    val passwordHash: String?
        get() = sp.getString(KEY_PW_HASH, null)

    val passwordIterations: Int
        get() = sp.getInt(KEY_PW_ITERATIONS, 120_000)

    fun savePassword(salt: String, hash: String, iterations: Int) {
        sp.edit()
            .putString(KEY_PW_SALT, salt)
            .putString(KEY_PW_HASH, hash)
            .putInt(KEY_PW_ITERATIONS, iterations)
            .apply()
    }

    companion object {
        const val DEFAULT_DOH = "https://dns.nextdns.io/ba6bf7"

        const val STATE_STOPPED = "stopped"
        const val STATE_RUNNING = "running"
        const val STATE_RECONNECTING = "reconnecting"
        const val STATE_FAILED = "failed"

        private const val KEY_DOH = "doh_url"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_EXCLUDED = "excluded_apps"
        private const val KEY_STATE = "state"
        private const val KEY_STATE_MESSAGE = "state_message"
        private const val KEY_PW_SALT = "pw_salt"
        private const val KEY_PW_HASH = "pw_hash"
        private const val KEY_PW_ITERATIONS = "pw_iterations"
    }
}
