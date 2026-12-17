package com.ahmedsnali022.dnsshield

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

/**
 * Device admin with no policies at all. Its only effect is that Android refuses
 * to uninstall DNS Shield while the admin is active. It cannot lock the screen,
 * set password rules, wipe anything or touch any other part of the phone.
 */
class AdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        RingLog.add("device admin enabled")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        RingLog.add("device admin disabled")
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        return "Turning this off lets Android uninstall DNS Shield."
    }
}
