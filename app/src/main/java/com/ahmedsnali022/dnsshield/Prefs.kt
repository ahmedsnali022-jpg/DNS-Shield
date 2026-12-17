package com.ahmedsnali022.dnsshield

import android.content.Context
import android.content.SharedPreferences

/**
 * The whole app's state: one DoH address, whether the user wants the VPN on,
 * which apps skip it, and the last status the service reported.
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

    fun setStatus(running: Boolean, error: String?) {
        sp.edit().putBoolean(KEY_RUNNING, running).putString(KEY_ERROR, error).apply()
    }

    fun isRunning(): Boolean = sp.getBoolean(KEY_RUNNING, false)

    fun lastError(): String? = sp.getString(KEY_ERROR, null)?.takeIf { it.isNotBlank() }

    companion object {
        const val DEFAULT_DOH = "https://dns.nextdns.io/ba6bf7"
        private const val KEY_DOH = "doh_url"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_EXCLUDED = "excluded_apps"
        private const val KEY_RUNNING = "running"
        private const val KEY_ERROR = "last_error"
    }
}
