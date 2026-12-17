package com.ahmedsnali022.dnsshield

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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

/** One screen: status, start/stop, the DoH address, and the app exclusion list. */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var statusView: TextView
    private lateinit var detailView: TextView
    private lateinit var privateDnsView: TextView
    private lateinit var urlField: EditText
    private lateinit var toggleButton: Button
    private lateinit var appsContainer: LinearLayout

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
        setContentView(buildLayout())
        askForNotificationPermission()
        loadApps()
    }

    override fun onResume() {
        super.onResume()
        urlField.setText(prefs.dohUrl)
        updateStatus()
        handler.post(statusTicker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(statusTicker)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildLayout(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(24), dp(20), dp(28))
        root.setBackgroundColor(Color.WHITE)

        val title = TextView(this)
        title.text = "DNS Shield"
        title.textSize = 26f
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(Color.parseColor("#111111"))
        root.addView(title)

        val subtitle = TextView(this)
        subtitle.text = "One DNS address for the whole phone. Only DNS goes through it; everything else keeps using your normal connection."
        subtitle.textSize = 13f
        subtitle.setTextColor(Color.parseColor("#666666"))
        subtitle.setPadding(0, dp(6), 0, 0)
        root.addView(subtitle)

        statusView = TextView(this)
        statusView.textSize = 20f
        statusView.setTypeface(null, Typeface.BOLD)
        statusView.setPadding(0, dp(24), 0, 0)
        root.addView(statusView)

        detailView = TextView(this)
        detailView.textSize = 13f
        detailView.setTextColor(Color.parseColor("#666666"))
        detailView.setPadding(0, dp(4), 0, 0)
        root.addView(detailView)

        privateDnsView = TextView(this)
        privateDnsView.textSize = 13f
        privateDnsView.setTextColor(Color.parseColor("#B45309"))
        privateDnsView.setPadding(0, dp(10), 0, 0)
        privateDnsView.visibility = View.GONE
        root.addView(privateDnsView)

        toggleButton = Button(this)
        val toggleParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56))
        toggleParams.topMargin = dp(18)
        toggleButton.layoutParams = toggleParams
        toggleButton.textSize = 17f
        toggleButton.setOnClickListener { onToggleClicked() }
        root.addView(toggleButton)

        val urlLabel = TextView(this)
        urlLabel.text = "DNS over HTTPS address"
        urlLabel.textSize = 13f
        urlLabel.setTextColor(Color.parseColor("#666666"))
        urlLabel.setPadding(0, dp(28), 0, dp(6))
        root.addView(urlLabel)

        val urlRow = LinearLayout(this)
        urlRow.orientation = LinearLayout.HORIZONTAL
        urlRow.gravity = Gravity.CENTER_VERTICAL
        urlField = EditText(this)
        urlField.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        urlField.textSize = 14f
        urlField.setSingleLine(true)
        urlField.hint = Prefs.DEFAULT_DOH
        urlRow.addView(urlField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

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

        val appsLabel = TextView(this)
        appsLabel.text = "Apps that skip DNS Shield"
        appsLabel.textSize = 16f
        appsLabel.setTypeface(null, Typeface.BOLD)
        appsLabel.setTextColor(Color.parseColor("#111111"))
        appsLabel.setPadding(0, dp(30), 0, 0)
        root.addView(appsLabel)

        val appsHint = TextView(this)
        appsHint.text = "Switch an app on to let it use its own DNS. Changes apply straight away."
        appsHint.textSize = 12f
        appsHint.setTextColor(Color.parseColor("#999999"))
        appsHint.setPadding(0, dp(4), 0, dp(8))
        root.addView(appsHint)

        appsContainer = LinearLayout(this)
        appsContainer.orientation = LinearLayout.VERTICAL
        root.addView(appsContainer)

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(
            root,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        return scroll
    }

    // ---------- status ----------

    private fun updateStatus() {
        val running = prefs.isRunning()
        val error = prefs.lastError()
        when {
            running -> {
                statusView.text = "\u25CF Running"
                statusView.setTextColor(Color.parseColor("#15803D"))
                detailView.text = "All DNS queries are going to " + prefs.dohUrl
                toggleButton.text = "Stop DNS Shield"
            }
            error != null -> {
                statusView.text = "\u25CF Failed"
                statusView.setTextColor(Color.parseColor("#B91C1C"))
                detailView.text = error
                toggleButton.text = "Try again"
            }
            else -> {
                statusView.text = "\u25CF Stopped"
                statusView.setTextColor(Color.parseColor("#9CA3AF"))
                detailView.text = "DNS filtering is off. Your phone is using its normal DNS."
                toggleButton.text = "Start DNS Shield"
            }
        }
        updatePrivateDnsNote(running)
    }

    private fun updatePrivateDnsNote(running: Boolean) {
        if (!running) {
            privateDnsView.visibility = View.GONE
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
            privateDnsView.text = "Private DNS is on in Android settings" + name +
                ", so the phone sends its DNS there instead of to DNS Shield. Turn Private DNS off to use DNS Shield."
            privateDnsView.visibility = View.VISIBLE
        } else {
            privateDnsView.visibility = View.GONE
        }
    }

    // ---------- actions ----------

    private fun onToggleClicked() {
        if (prefs.isRunning()) {
            prefs.enabled = false
            val intent = Intent(this, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_STOP)
            startService(intent)
            handler.postDelayed({ updateStatus() }, 400)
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
                prefs.setStatus(false, "Android did not give permission to start the VPN.")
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
        val typed = urlField.text.toString().trim()
        if (!typed.startsWith("https://", ignoreCase = true)) {
            Toast.makeText(this, "The address must start with https://", Toast.LENGTH_LONG).show()
            return
        }
        prefs.dohUrl = typed
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        if (prefs.isRunning()) restartSoon()
        updateStatus()
    }

    private fun onExcludeChanged(packageName: String, excluded: Boolean) {
        prefs.setExcluded(packageName, excluded)
        if (prefs.isRunning()) restartSoon()
    }

    private fun restartSoon() {
        if (restartPending) return
        restartPending = true
        handler.postDelayed({
            restartPending = false
            if (!prefs.isRunning()) return@postDelayed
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
        appsContainer.removeAllViews()
        if (entries.isEmpty()) {
            val empty = TextView(this)
            empty.text = "No apps found."
            empty.textSize = 13f
            empty.setTextColor(Color.parseColor("#999999"))
            appsContainer.addView(empty)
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
            toggle.isChecked = excluded.contains(entry.first)
            toggle.setOnCheckedChangeListener { _, isChecked -> onExcludeChanged(entry.first, isChecked) }
            row.addView(toggle)

            appsContainer.addView(row)
        }
    }

    companion object {
        private const val REQUEST_VPN = 1001
        private const val REQUEST_NOTIFICATIONS = 1002
    }
}
