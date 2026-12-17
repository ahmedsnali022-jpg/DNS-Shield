package com.ahmedsnali022.dnsshield

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Sends one DNS query as an RFC 8484 HTTPS POST and returns the raw answer,
 * or null when it could not be answered.
 */
class DohResolver(private val endpoint: String) {

    fun resolve(query: ByteArray): ByteArray? {
        return try {
            val url = URL(endpoint)
            if (!"https".equals(url.protocol, ignoreCase = true)) return null
            val connection = url.openConnection() as? HttpsURLConnection ?: return null
            connection.requestMethod = "POST"
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/dns-message")
            connection.setRequestProperty("Accept", "application/dns-message")
            connection.setRequestProperty("User-Agent", "DNSShield/1.0")
            connection.setFixedLengthStreamingMode(query.size)
            connection.outputStream.use { it.write(query) }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                try {
                    connection.errorStream?.close()
                } catch (_: Exception) {
                }
                return null
            }
            val body = connection.inputStream.use { readAll(it) }
            if (body.size < 12) null else body
        } catch (_: Throwable) {
            null
        }
    }

    private fun readAll(stream: InputStream): ByteArray {
        val out = ByteArrayOutputStream(1024)
        val buffer = ByteArray(4096)
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
