package com.ahmedsnali022.dnsshield

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Two screens at most: the lock (or the first-run password) and the one
 * settings screen. Stopping the VPN and changing any setting ask for the
 * password; starting the VPN does not.
 */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private var applyingToggle = false
    private var adminWasActive = false
    private var batteryWasExempt = false

    private var statusView: TextView? = null
    private var detailView: TextView? = null
    private var privateDnsView: TextView? = null
    private var urlField: EditText? = null
    private var toggleButton: Button? = null
    private var appsContainer: LinearLayout? = null

    private val handler = Handler(Looper.getMainLooper())
    private var restartPending = false

    private val statusTicker = object : Runnable {
        override fun run() {
            updateStatus()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        askForNotificationPermission()
        // The app opens straight to the screen. A password is only created once,
        // on the very first run, and then asked for the three actions below.
        if (prefs.hasPassword()) showSettings() else showSetPassword()
    }

    override fun onResume() {
        super.onResume()
        // Coming back from the device-admin, battery or VPN settings screen:
        // refresh so it shows the new state instead of the button just used.
        if (statusView != null &&
            (adminActiveNow() != adminWasActive || batteryExemptNow() != batteryWasExempt)
        ) {
            showSettings()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun screen(): LinearLayout {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(28), dp(20), dp(28))
        root.setBackgroundColor(Color.WHITE)
        return root
    }

    private fun addHeader(root: LinearLayout, title: String, subtitle: String) {
        val titleView = TextView(this)
        titleView.text = title
        titleView.textSize = 26f
        titleView.setTypeface(null, Typeface.BOLD)
        titleView.setTextColor(Color.parseColor("#111111"))
        root.addView(titleView)

        val subtitleView = TextView(this)
        subtitleView.text = subtitle
        subtitleView.textSize = 13f
        subtitleView.setTextColor(Color.parseColor("#666666"))
        subtitleView.setPadding(0, dp(6), 0, 0)
        root.addView(subtitleView)
    }

    private fun passwordField(hint: String): EditText {
        val field = EditText(this)
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        field.hint = hint
        field.textSize = 16f
        field.setSingleLine(true)
        return field
    }

    private fun messageView(): TextView {
        val view = TextView(this)
        view.textSize = 13f
        view.setTextColor(Color.parseColor("#B91C1C"))
        view.setPadding(0, dp(8), 0, 0)
        view.visibility = View.GONE
        return view
    }

    private fun noteView(text: String, color: String): TextView {
        val view = TextView(this)
        view.text = text
        view.textSize = 13f
        view.setTextColor(Color.parseColor(color))
        view.setPadding(0, dp(12), 0, 0)
        return view
    }

    private fun button(text: String, height: Int = 54): Button {
        val b = Button(this)
        b.text = text
        b.textSize = 17f
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(height))
        params.topMargin = dp(16)
        b.layoutParams = params
        return b
    }

    private fun wrapInScroll(root: LinearLayout): View {
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(
            root,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        return scroll
    }

    // ---------- first run: set a password ----------

    private fun showSetPassword() {
        handler.removeCallbacks(statusTicker)
        val root = screen()
        addHeader(
            root,
            "DNS Shield",
            "Choose a password. It is asked for when the Shield is switched off, when an app is taken off the exclude list, and when the DNS address is changed."
        )

        val first = passwordField("New password")
        root.addView(first, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(24) })
        val second = passwordField("Repeat password")
        root.addView(second, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val message = messageView()
        root.addView(message)

        val save = button("Save password")
        save.setOnClickListener {
            val a = first.text.toString()
            val b = second.text.toString()
            when {
                a.length < 4 -> {
                    message.text = "Use at least 4 characters."
                    message.visibility = View.VISIBLE
                }
                a != b -> {
                    message.text = "The two passwords do not match."
                    message.visibility = View.VISIBLE
                }
                else -> {
                    PasswordStore.setPassword(prefs, a)
                    showSettings()
                }
            }
        }
        root.addView(save)

        setContentView(wrapInScroll(root))
    }

    // ---------- the settings screen ----------

    private fun showSettings() {
        statusView = null
        detailView = null
        privateDnsView = null
        urlField = null
        toggleButton = null
        appsContainer = null

        val root = screen()
        addHeader(
            root,
            "DNS Shield",
            "One DNS address for the whole phone. Only DNS goes through it; everything else keeps using your normal connection."
        )

        val status = TextView(this)
        status.textSize = 20f
        status.setTypeface(null, Typeface.BOLD)
        status.setPadding(0, dp(24), 0, 0)
        root.addView(status)
        statusView = status

        val detail = TextView(this)
        detail.textSize = 13f
        detail.setTextColor(Color.parseColor("#666666"))
        detail.setPadding(0, dp(4), 0, 0)
        root.addView(detail)
        detailView = detail

        val privateDns = TextView(this)
        privateDns.textSize = 13f
        privateDns.setTextColor(Color.parseColor("#B45309"))
        privateDns.setPadding(0, dp(10), 0, 0)
        privateDns.visibility = View.GONE
        root.addView(privateDns)
        privateDnsView = privateDns

        if (lockdownEnabled()) {
            root.addView(
                noteView(
                    "Android's \"Block connections without VPN\" is on. DNS Shield carries only DNS, so that setting blocks every other connection on the phone. Turn it off in Android's VPN settings.",
                    "#B91C1C"
                )
            )
        }

        val toggle = button("Start DNS Shield", 56)
        toggle.setOnClickListener { onToggleClicked() }
        root.addView(toggle)
        toggleButton = toggle

        val appsLabel = TextView(this)
        appsLabel.text = "Apps filtered by DNS Shield"
        appsLabel.textSize = 16f
        appsLabel.setTypeface(null, Typeface.BOLD)
        appsLabel.setTextColor(Color.parseColor("#111111"))
        appsLabel.setPadding(0, dp(30), 0, 0)
        root.addView(appsLabel)

        val appsHint = TextView(this)
        appsHint.text = "ON means the app goes through DNS Shield. Switch an app off to let it use its own DNS again; switching one off asks for the password. New apps start ON."
        appsHint.textSize = 12f
        appsHint.setTextColor(Color.parseColor("#999999"))
        appsHint.setPadding(0, dp(4), 0, dp(8))
        root.addView(appsHint)

        val container = LinearLayout(this)
        container.orientation = LinearLayout.VERTICAL
        root.addView(container)
        appsContainer = container

        val urlLabel = TextView(this)
        urlLabel.text = "DNS over HTTPS address"
        urlLabel.textSize = 13f
        urlLabel.setTextColor(Color.parseColor("#666666"))
        urlLabel.setPadding(0, dp(28), 0, dp(6))
        root.addView(urlLabel)

        val urlRow = LinearLayout(this)
        urlRow.orientation = LinearLayout.HORIZONTAL
        urlRow.gravity = Gravity.CENTER_VERTICAL
        val field = EditText(this)
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        field.textSize = 14f
        field.setSingleLine(true)
        field.hint = Prefs.DEFAULT_DOH
        field.setText(prefs.dohUrl)
        urlRow.addView(field, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        urlField = field

        val saveButton = Button(this)
        saveButton.text = "Save"
        val saveParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        saveParams.leftMargin = dp(8)
        saveButton.layoutParams = saveParams
        saveButton.setOnClickListener { onSaveUrl() }
        urlRow.addView(saveButton)
        root.addView(urlRow)

        val urlHint = TextView(this)
        urlHint.text = "Default: " + Prefs.DEFAULT_DOH
        urlHint.textSize = 12f
        urlHint.setTextColor(Color.parseColor("#999999"))
        urlHint.setPadding(0, dp(6), 0, 0)
        root.addView(urlHint)

        addChangePasswordBlock(root)
        addAlwaysOnBlock(root)
        addAdminBlock(root)
        addBatteryBlock(root)

        setContentView(wrapInScroll(root))
        updateStatus()
        handler.removeCallbacks(statusTicker)
        handler.post(statusTicker)
        loadApps()
    }

    // ---------- blocks under the settings ----------

    private fun addChangePasswordBlock(root: LinearLayout) {
        val change = button("Change password", 46)
        change.textSize = 15f
        root.addView(change)
        change.setOnClickListener { showChangePassword() }
    }

    private fun showChangePassword() {
        val current = passwordField("Current password")
        val next = passwordField("New password")
        val again = passwordField("Repeat new password")
        val error = messageView()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(4), dp(20), 0)
        box.addView(current)
        box.addView(next)
        box.addView(again)
        box.addView(error)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Change password")
            .setView(box)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val a = next.text.toString()
                when {
                    !PasswordStore.verify(prefs, current.text.toString()) -> {
                        error.text = "The current password is wrong."
                        error.visibility = View.VISIBLE
                    }
                    a.length < 4 -> {
                        error.text = "Use at least 4 characters."
                        error.visibility = View.VISIBLE
                    }
                    a != again.text.toString() -> {
                        error.text = "The two new passwords do not match."
                        error.visibility = View.VISIBLE
                    }
                    else -> {
                        PasswordStore.setPassword(prefs, a)
                        Toast.makeText(this, "Password changed.", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun addAlwaysOnBlock(root: LinearLayout) {
        root.addView(
            noteView(
                "To keep it always on: open Android's VPN settings, tap the gear next to DNS Shield and turn on Always-on VPN. Do not turn on \"Block connections without VPN\"; DNS Shield carries DNS only, so that would cut the rest of the phone off.",
                "#666666"
            )
        )
        val open = button("Open Android VPN settings", 46)
        open.textSize = 15f
        open.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
            } catch (_: Throwable) {
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (_: Throwable) {
                }
            }
        }
        root.addView(open)
    }

    private fun addAdminBlock(root: LinearLayout) {
        val active = adminActiveNow()
        adminWasActive = active
        if (active) {
            root.addView(
                noteView(
                    "Uninstall protection is on. Android will not uninstall DNS Shield until the device admin is turned off in Android settings.",
                    "#15803D"
                )
            )
            return
        }
        root.addView(
            noteView(
                "Uninstall protection stops DNS Shield being removed. It does only that: no other control over the phone, and the way to remove it is Android settings, Security, Device admin apps.",
                "#666666"
            )
        )

        val enable = button("Turn on uninstall protection", 46)
        enable.textSize = 15f
        enable.setOnClickListener {
            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            intent.putExtra(
                DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                ComponentName(this, AdminReceiver::class.java)
            )
            intent.putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "This only stops DNS Shield from being uninstalled. It does nothing else to the phone."
            )
            try {
                startActivity(intent)
            } catch (_: Throwable) {
            }
        }
        root.addView(enable)
    }

    private fun addBatteryBlock(root: LinearLayout) {
        batteryWasExempt = batteryExemptNow()
        if (batteryWasExempt) return

        root.addView(
            noteView(
                "Android may stop DNS Shield in the background to save power. Allow it to run without battery limits so it keeps filtering.",
                "#B45309"
            )
        )

        val allow = button("Allow background running", 46)
        allow.textSize = 15f
        allow.setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + packageName)
                    )
                )
            } catch (_: Throwable) {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (_: Throwable) {
                }
            }
        }
        root.addView(allow)
    }

    private fun adminActiveNow(): Boolean {
        val manager = getSystemService(DevicePolicyManager::class.java) ?: return false
        return manager.isAdminActive(ComponentName(this, AdminReceiver::class.java))
    }

    private fun batteryExemptNow(): Boolean {
        val power = getSystemService(PowerManager::class.java) ?: return false
        return power.isIgnoringBatteryOptimizations(packageName)
    }

    private fun lockdownEnabled(): Boolean {
        return try {
            Settings.Secure.getInt(contentResolver, "always_on_vpn_lockdown", 0) == 1
        } catch (_: Throwable) {
            false
        }
    }

    // ---------- status ----------

    private fun updateStatus() {
        val status = statusView ?: return
        val detail = detailView ?: return
        val toggle = toggleButton ?: return
        val state = prefs.state()
        val message = prefs.stateMessage()
        when (state) {
            Prefs.STATE_RUNNING -> {
                status.text = "\u25CF Running"
                status.setTextColor(Color.parseColor("#15803D"))
                detail.text = "All DNS queries are going to " + prefs.dohUrl
                toggle.text = "Stop DNS Shield"
            }
            Prefs.STATE_RECONNECTING -> {
                status.text = "\u25CF Reconnecting"
                status.setTextColor(Color.parseColor("#B45309"))
                detail.text = message ?: "The tunnel dropped. Rebuilding it."
                toggle.text = "Stop DNS Shield"
            }
            Prefs.STATE_FAILED -> {
                status.text = "\u25CF Failed"
                status.setTextColor(Color.parseColor("#B91C1C"))
                detail.text = message ?: "DNS Shield stopped."
                toggle.text = "Try again"
            }
            else -> {
                status.text = "\u25CF Stopped"
                status.setTextColor(Color.parseColor("#9CA3AF"))
                detail.text = "DNS filtering is off. Your phone is using its normal DNS."
                toggle.text = "Start DNS Shield"
            }
        }
        updatePrivateDnsNote(state == Prefs.STATE_RUNNING)
    }

    private fun updatePrivateDnsNote(running: Boolean) {
        val view = privateDnsView ?: return
        if (!running) {
            view.visibility = View.GONE
            return
        }
        val mode = try {
            Settings.Global.getString(contentResolver, "private_dns_mode")
        } catch (_: Throwable) {
            null
        }
        if (mode == "hostname") {
            val specifier = try {
                Settings.Global.getString(contentResolver, "private_dns_specifier")
            } catch (_: Throwable) {
                null
            }
            val name = if (specifier.isNullOrBlank()) "" else " (" + specifier + ")"
            view.text = "Private DNS is on in Android settings" + name +
                ", so the phone sends its DNS there instead of to DNS Shield. Turn Private DNS off to use DNS Shield."
            view.visibility = View.VISIBLE
        } else {
            view.visibility = View.GONE
        }
    }

    // ---------- actions ----------

    private fun askPassword(reason: String, action: () -> Unit) {
        val field = passwordField("Password")
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(4), dp(20), 0)
        val text = TextView(this)
        text.text = reason
        text.textSize = 13f
        text.setTextColor(Color.parseColor("#666666"))
        box.addView(text)
        box.addView(field)

        AlertDialog.Builder(this)
            .setTitle("Password")
            .setView(box)
            .setPositiveButton("OK") { _, _ ->
                if (PasswordStore.verify(prefs, field.text.toString())) {
                    action()
                } else {
                    Toast.makeText(this, "Wrong password.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun onToggleClicked() {
        if (prefs.isActive()) {
            askPassword("Stopping DNS Shield") {
                prefs.enabled = false
                val intent = Intent(this, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_STOP)
                startService(intent)
                handler.postDelayed({ updateStatus() }, 400)
            }
        } else {
            startVpn()
        }
    }

    private fun startVpn() {
        val permission = VpnService.prepare(this)
        if (permission != null) {
            startActivityForResult(permission, REQUEST_VPN)
        } else {
            launchService()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_VPN) {
            if (resultCode == RESULT_OK) {
                launchService()
            } else {
                prefs.enabled = false
                prefs.setState(Prefs.STATE_FAILED, "Android did not give permission to start the VPN.")
                updateStatus()
            }
        }
    }

    private fun launchService() {
        prefs.enabled = true
        val intent = Intent(this, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_START)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        handler.postDelayed({ updateStatus() }, 500)
    }

    private fun onSaveUrl() {
        val field = urlField ?: return
        val typed = field.text.toString().trim()
        if (!typed.startsWith("https://", ignoreCase = true)) {
            Toast.makeText(this, "The address must start with https://", Toast.LENGTH_LONG).show()
            return
        }
        askPassword("Changing the DNS address") {
            prefs.dohUrl = typed
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            if (prefs.isActive()) restartSoon()
            updateStatus()
        }
    }

    /**
     * The switch is ON when the app is filtered. ON needs no password: it puts
     * the app back under the filter. OFF lets the app skip DNS Shield, so it
     * asks for the password. What is stored is the set of apps that skip.
     */
    private fun onFilterChanged(packageName: String, toggle: Switch, filtered: Boolean) {
        if (applyingToggle) return
        val filteredNow = !prefs.excludedApps().contains(packageName)
        if (filtered == filteredNow) return

        fun apply() {
            prefs.setExcluded(packageName, !filtered)
            applyingToggle = true
            toggle.isChecked = filtered
            applyingToggle = false
            if (prefs.isActive()) restartSoon()
        }

        if (filtered) {
            apply()
            return
        }
        // show it back as ON until the password is given
        toggle.isChecked = true
        askPassword("Letting an app skip DNS Shield") {
            apply()
        }
    }

    private fun restartSoon() {
        if (restartPending) return
        restartPending = true
        handler.postDelayed({
            restartPending = false
            if (!prefs.isActive()) return@postDelayed
            val intent = Intent(this, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_RESTART)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }, 700)
    }

    private fun askForNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    // ---------- app list ----------

    private fun loadApps() {
        Thread {
            val pm = packageManager
            val entries = ArrayList<Triple<String, String, Drawable?>>()
            try {
                for (info in pm.getInstalledApplications(0)) {
                    if (info.packageName == packageName) continue
                    if (pm.getLaunchIntentForPackage(info.packageName) == null) continue
                    val label = pm.getApplicationLabel(info).toString()
                    val icon = try {
                        pm.getApplicationIcon(info)
                    } catch (_: Throwable) {
                        null
                    }
                    entries.add(Triple(info.packageName, label, icon))
                }
            } catch (_: Throwable) {
            }
            entries.sortBy { it.second.lowercase() }
            runOnUiThread { fillApps(entries) }
        }.apply { isDaemon = true }.start()
    }

    private fun fillApps(entries: List<Triple<String, String, Drawable?>>) {
        val container = appsContainer ?: return
        container.removeAllViews()
        if (entries.isEmpty()) {
            val empty = TextView(this)
            empty.text = "No apps found."
            empty.textSize = 13f
            empty.setTextColor(Color.parseColor("#999999"))
            container.addView(empty)
            return
        }
        val excluded = prefs.excludedApps()
        for (entry in entries) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, dp(8), 0, dp(8))

            val iconView = ImageView(this)
            iconView.setImageDrawable(entry.third)
            row.addView(iconView, LinearLayout.LayoutParams(dp(30), dp(30)))

            val nameView = TextView(this)
            nameView.text = entry.second
            nameView.textSize = 15f
            nameView.setTextColor(Color.parseColor("#222222"))
            val nameParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            nameParams.leftMargin = dp(14)
            row.addView(nameView, nameParams)

            val toggle = Switch(this)
            // ON means the app is filtered, so it is checked unless it is on the skip list
            toggle.isChecked = !excluded.contains(entry.first)
            val pkg = entry.first
            toggle.setOnCheckedChangeListener { _, isChecked -> onFilterChanged(pkg, toggle, isChecked) }
            row.addView(toggle)

            container.addView(row)
        }
    }

    companion object {
        private const val REQUEST_VPN = 1001
        private const val REQUEST_NOTIFICATIONS = 1002
    }
}
