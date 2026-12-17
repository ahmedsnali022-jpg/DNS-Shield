package com.ahmedsnali022.dnsshield

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * The whole VPN: a tun device whose only route is the resolver address, so the
 * phone's ordinary traffic never enters it. Every UDP/53 query read from the
 * tun is answered over DoH and written back.
 *
 * Each tunnel gets its own [Session]. An old reader thread that wakes up after
 * its descriptor was closed must never be able to report a failure against the
 * tunnel that replaced it, so every failure is checked against the session that
 * is current at that moment.
 */
class DnsVpnService : VpnService() {

    private class Session(val endpoint: String) {
        @Volatile
        var stopped = false
    }

    private var tun: ParcelFileDescriptor? = null
    private var session: Session? = null
    private var readerThread: Thread? = null
    private val workers = Executors.newFixedThreadPool(6)
    private val prefs by lazy { Prefs(this) }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        RingLog.add("service created")
        if (prefs.isRunning()) {
            // The process was recreated while the VPN was meant to be on.
            prefs.setStatus(true, null)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                stopVpn(null, true, "stop requested by the user")
                START_NOT_STICKY
            }
            ACTION_RESTART -> {
                stopVpn(null, false, "restarting to apply a change")
                startVpn()
                START_STICKY
            }
            else -> {
                startVpn()
                START_STICKY
            }
        }
    }

    override fun onRevoke() {
        prefs.enabled = false
        val message = if (anotherVpnIsActive()) {
            "Another app took over the VPN, so DNS Shield stopped."
        } else {
            "The VPN was turned off in Android settings, so DNS Shield stopped."
        }
        stopVpn(message, true, "revoked by the system")
        super.onRevoke()
    }

    override fun onDestroy() {
        RingLog.add("service destroyed")
        closeTunnel()
        workers.shutdownNow()
        super.onDestroy()
    }

    private fun startVpn() {
        if (tun != null && session != null) {
            startForeground(NOTIFICATION_ID, buildNotification("DNS filtering is on"))
            return
        }
        startForeground(NOTIFICATION_ID, buildNotification("Starting..."))
        RingLog.add("start: establishing tunnel")

        val endpoint = prefs.dohUrl
        if (!endpoint.startsWith("https://", ignoreCase = true)) {
            fail("The DNS over HTTPS address must start with https://. Open DNS Shield and save a valid address.")
            return
        }

        val builder = Builder()
            .setSession("DNS Shield")
            .setMtu(1500)
            .addAddress(VPN_ADDRESS, 32)
            .addDnsServer(DNS_ADDRESS)
            .addRoute(DNS_ADDRESS, 32)
        builder.setBlocking(true)

        // DNS Shield itself must stay outside the tunnel, or its own DoH lookups
        // would come back to it and loop.
        try {
            builder.addDisallowedApplication(packageName)
        } catch (_: Exception) {
        }
        for (pkg in prefs.excludedApps()) {
            if (pkg == packageName) continue
            try {
                builder.addDisallowedApplication(pkg)
            } catch (_: Exception) {
            }
        }

        val established = try {
            builder.establish()
        } catch (t: Throwable) {
            RingLog.add("establish threw: " + (t.message ?: t.javaClass.simpleName))
            null
        }
        if (established == null) {
            fail("Android did not let the VPN start. Open DNS Shield and press Start again.")
            return
        }

        tun = established
        val current = Session(endpoint)
        session = current
        prefs.setStatus(true, null)
        RingLog.add("tunnel up, DNS over HTTPS at " + endpoint)
        try {
            getSystemService(NotificationManager::class.java).cancel(PROBLEM_NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
        updateNotification("DNS filtering is on")
        startReader(established, current)
    }

    private fun startReader(fd: ParcelFileDescriptor, current: Session) {
        val resolver = DohResolver(current.endpoint)
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val thread = Thread {
            RingLog.add("reader started")
            val buffer = ByteArray(4096)
            var answered = 0
            var unanswered = 0
            while (!current.stopped) {
                val length = try {
                    input.read(buffer)
                } catch (t: Throwable) {
                    if (current.stopped || session !== current) {
                        RingLog.add("reader closed after an orderly stop")
                        return@Thread
                    }
                    RingLog.add("read failed: " + (t.message ?: t.javaClass.simpleName))
                    failSession(current, "Android closed the VPN connection, so DNS Shield stopped.")
                    return@Thread
                }
                if (length <= 0) {
                    if (current.stopped || session !== current) {
                        RingLog.add("reader closed after an orderly stop")
                        return@Thread
                    }
                    RingLog.add("read returned " + length)
                    failSession(current, "Android closed the VPN connection, so DNS Shield stopped.")
                    return@Thread
                }
                val packet = buffer.copyOf(length)
                val query = DnsPacket.parseQuery(packet) ?: continue
                try {
                    workers.execute {
                        val answer = resolver.resolve(query.payload)
                        if (answer == null) {
                            unanswered++
                            if (unanswered % 20 == 1) {
                                RingLog.add("DoH did not answer (" + unanswered + " so far), sent SERVFAIL")
                            }
                        }
                        val response = DnsPacket.buildResponse(query, answer)
                        synchronized(output) {
                            try {
                                output.write(response)
                            } catch (_: Exception) {
                            }
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    return@Thread
                }
                answered++
                if (answered % 50 == 0) {
                    RingLog.add(answered.toString() + " queries answered")
                }
            }
            RingLog.add("reader ended")
        }
        thread.name = "dnsshield-reader"
        thread.isDaemon = true
        readerThread = thread
        thread.start()
    }

    /** Only the tunnel that is current right now may report a failure. */
    private fun failSession(current: Session, message: String) {
        if (session !== current) return
        fail(message)
    }

    private fun fail(message: String) {
        RingLog.add("failed: " + message)
        closeTunnel()
        prefs.setStatus(false, message + "\n\nLast 20 lines:\n" + RingLog.tail(20))
        stopForeground(STOP_FOREGROUND_REMOVE)
        notifyProblem(message)
        stopSelf()
    }

    /** The only place that closes the descriptor, and it marks the session first. */
    private fun closeTunnel() {
        session?.stopped = true
        session = null
        val fd = tun
        tun = null
        readerThread = null
        if (fd != null) {
            try {
                fd.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun stopVpn(error: String?, stopService: Boolean = true, reason: String = "stop requested") {
        RingLog.add(reason)
        closeTunnel()
        prefs.setStatus(false, error)
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (stopService) stopSelf()
    }

    /** True when a VPN that is not ours is up, which is what onRevoke usually means. */
    private fun anotherVpnIsActive(): Boolean {
        return try {
            val manager = getSystemService(ConnectivityManager::class.java)
            for (network in manager.allNetworks) {
                val capabilities = manager.getNetworkCapabilities(network) ?: continue
                if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                val servers = manager.getLinkProperties(network)?.dnsServers ?: continue
                val ours = servers.any { it?.hostAddress == DNS_ADDRESS }
                if (!ours) return true
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun notifyProblem(message: String) {
        try {
            val open = PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE
            )
            val notification = Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("DNS Shield stopped")
                .setContentText(message)
                .setSmallIcon(R.drawable.ic_stat_shield)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            getSystemService(NotificationManager::class.java).notify(PROBLEM_NOTIFICATION_ID, notification)
        } catch (_: Throwable) {
        }
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, "DNS Shield", NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("DNS Shield")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .build()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        const val ACTION_START = "com.ahmedsnali022.dnsshield.action.START"
        const val ACTION_STOP = "com.ahmedsnali022.dnsshield.action.STOP"
        const val ACTION_RESTART = "com.ahmedsnali022.dnsshield.action.RESTART"

        private const val CHANNEL_ID = "dnsshield"
        private const val NOTIFICATION_ID = 1
        private const val PROBLEM_NOTIFICATION_ID = 2

        const val VPN_ADDRESS = "10.111.222.2"
        const val DNS_ADDRESS = "10.111.222.1"
    }
}
