package com.ahmedsnali022.dnsshield

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/** Puts DNS Shield back on after a reboot, but only if the user left it on. */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!Prefs(context).enabled) return
        RingLog.add("boot: starting DNS Shield again")

        val serviceIntent = Intent(context, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_START)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (_: Exception) {
        }
    }
}
