package com.ahmedsnali022.dnsshield

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The whole VPN: a tun device whose only route is the resolver address, so the
 * phone's ordinary traffic never enters it. Every UDP/53 query read from the
 * tun is answered over DoH and written back.
 */
class DnsVpnService : VpnService() {

    private var tun: ParcelFileDescriptor? = null
    private var readerThread: Thread? = null
    private val workers = Executors.newFixedThreadPool(6)
    private val stopping = AtomicBoolean(false)
    private val prefs by lazy { Prefs(this) }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                stopVpn(null)
                START_NOT_STICKY
            }
            ACTION_RESTART -> {
                stopVpn(null, false)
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
        stopVpn("Another app took over the VPN, so DNS Shield stopped.")
        super.onRevoke()
    }

    override fun onDestroy() {
        stopping.set(true)
        try {
            tun?.close()
        } catch (_: Exception) {
        }
        tun = null
        workers.shutdownNow()
        super.onDestroy()
    }

    private fun startVpn() {
        if (tun != null) {
            startForeground(NOTIFICATION_ID, buildNotification("DNS filtering is on"))
            return
        }
        stopping.set(false)
        startForeground(NOTIFICATION_ID, buildNotification("Starting..."))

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
            null
        }
        if (established == null) {
            fail("Android did not let the VPN start. Open DNS Shield and press Start again.")
            return
        }

        tun = established
        prefs.setStatus(true, null)
        try {
            getSystemService(NotificationManager::class.java).cancel(PROBLEM_NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
        updateNotification("DNS filtering is on")
        startReader(established, endpoint)
    }

    private fun startReader(fd: ParcelFileDescriptor, endpoint: String) {
        val resolver = DohResolver(endpoint)
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        readerThread = Thread {
            val buffer = ByteArray(4096)
            try {
                while (!stopping.get()) {
                    val length = input.read(buffer)
                    if (length <= 0) {
                        if (!stopping.get()) {
                            fail("The VPN connection closed unexpectedly.")
                        }
                        break
                    }
                    val packet = buffer.copyOf(length)
                    val query = DnsPacket.parseQuery(packet) ?: continue
                    workers.execute {
                        val answer = resolver.resolve(query.payload)
                        val response = DnsPacket.buildResponse(query, answer)
                        synchronized(output) {
                            try {
                                output.write(response)
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                if (!stopping.get()) {
                    fail("DNS reader stopped: " + (t.message ?: t.javaClass.simpleName))
                }
            }
        }.apply {
            name = "dnsshield-reader"
            isDaemon = true
            start()
        }
    }

    private fun stopVpn(error: String?, stopService: Boolean = true) {
        stopping.set(true)
        try {
            tun?.close()
        } catch (_: Exception) {
        }
        tun = null
        readerThread = null
        prefs.setStatus(false, error)
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (stopService) stopSelf()
    }

    private fun fail(message: String) {
        prefs.setStatus(false, message)
        stopping.set(true)
        try {
            tun?.close()
        } catch (_: Exception) {
        }
        tun = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        notifyProblem(message)
        stopSelf()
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
                .setContentTitle("DNS Shield could not start")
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
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, DnsVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("DNS Shield")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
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
