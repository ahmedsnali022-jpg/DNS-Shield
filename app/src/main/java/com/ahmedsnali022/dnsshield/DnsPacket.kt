package com.ahmedsnali022.dnsshield

/**
 * Just enough IPv4 + UDP + DNS to take a DNS query off the tun device and put
 * the answer back. No other protocol is touched.
 */
object DnsPacket {

    class Query(
        val sourceIp: ByteArray,
        val destIp: ByteArray,
        val sourcePort: Int,
        val destPort: Int,
        val id: Int,
        val payload: ByteArray
    )

    /** Returns the DNS query inside an IPv4/UDP packet, or null if it is anything else. */
    fun parseQuery(packet: ByteArray): Query? {
        if (packet.size < 28) return null
        if ((packet[0].toInt() and 0xF0) != 0x40) return null
        val headerLength = (packet[0].toInt() and 0x0F) * 4
        if (headerLength < 20 || packet.size < headerLength + 8) return null
        if ((packet[9].toInt() and 0xFF) != 17) return null
        val sourcePort = u16(packet, headerLength)
        val destPort = u16(packet, headerLength + 2)
        if (destPort != 53) return null
        val udpLength = u16(packet, headerLength + 4)
        if (udpLength < 20) return null
        val end = minOf(packet.size, headerLength + udpLength)
        val payloadStart = headerLength + 8
        if (end - payloadStart < 12) return null
        val payload = packet.copyOfRange(payloadStart, end)
        return Query(
            sourceIp = packet.copyOfRange(12, 16),
            destIp = packet.copyOfRange(16, 20),
            sourcePort = sourcePort,
            destPort = destPort,
            id = u16(payload, 0),
            payload = payload
        )
    }

    /**
     * Builds the reply packet. A null answer becomes SERVFAIL so the app that
     * asked gets an answer at once instead of waiting for a timeout.
     */
    fun buildResponse(query: Query, dnsAnswer: ByteArray?): ByteArray {
        val dns = if (dnsAnswer != null && dnsAnswer.size >= 12) {
            val copy = dnsAnswer.copyOf()
            copy[0] = (query.id shr 8).toByte()
            copy[1] = query.id.toByte()
            copy
        } else {
            servfail(query.payload)
        }

        val udpLength = 8 + dns.size
        val totalLength = 20 + udpLength
        val out = ByteArray(totalLength)

        // IPv4 header
        out[0] = 0x45
        out[1] = 0
        out[2] = (totalLength shr 8).toByte()
        out[3] = totalLength.toByte()
        out[4] = 0
        out[5] = 0
        out[6] = 0x40
        out[7] = 0
        out[8] = 64
        out[9] = 17
        out[10] = 0
        out[11] = 0
        System.arraycopy(query.destIp, 0, out, 12, 4)
        System.arraycopy(query.sourceIp, 0, out, 16, 4)
        val ipChecksum = checksum(out, 0, 20)
        out[10] = (ipChecksum shr 8).toByte()
        out[11] = ipChecksum.toByte()

        // UDP header
        val udpStart = 20
        out[udpStart] = (query.destPort shr 8).toByte()
        out[udpStart + 1] = query.destPort.toByte()
        out[udpStart + 2] = (query.sourcePort shr 8).toByte()
        out[udpStart + 3] = query.sourcePort.toByte()
        out[udpStart + 4] = (udpLength shr 8).toByte()
        out[udpStart + 5] = udpLength.toByte()
        out[udpStart + 6] = 0
        out[udpStart + 7] = 0
        System.arraycopy(dns, 0, out, udpStart + 8, dns.size)

        var sum = 0
        sum += u16(query.destIp, 0)
        sum += u16(query.destIp, 2)
        sum += u16(query.sourceIp, 0)
        sum += u16(query.sourceIp, 2)
        sum += 17
        sum += udpLength
        sum += rawSum(out, udpStart, udpLength)
        while ((sum ushr 16) != 0) sum = (sum and 0xFFFF) + (sum ushr 16)
        var udpChecksum = sum.inv() and 0xFFFF
        if (udpChecksum == 0) udpChecksum = 0xFFFF
        out[udpStart + 6] = (udpChecksum shr 8).toByte()
        out[udpStart + 7] = udpChecksum.toByte()

        return out
    }

    /** A SERVFAIL reply carrying the original question. */
    private fun servfail(query: ByteArray): ByteArray {
        if (query.size < 12) return ByteArray(0)
        val end = questionEnd(query)
        val out = query.copyOfRange(0, end)
        out[2] = ((out[2].toInt() or 0x80)).toByte()                       // QR = 1
        out[3] = ((out[3].toInt() and 0x70) or 0x80 or 0x02).toByte()      // RA = 1, RCODE = SERVFAIL
        for (i in 6..11) out[i] = 0
        if (end <= 12) {
            out[4] = 0
            out[5] = 0
        }
        return out
    }

    private fun questionEnd(query: ByteArray): Int {
        var i = 12
        while (i < query.size) {
            val length = query[i].toInt() and 0xFF
            if (length == 0) {
                i += 1
                break
            }
            if ((length and 0xC0) == 0xC0) {
                i += 2
                break
            }
            i += length + 1
        }
        val end = i + 4
        return if (end <= query.size) end else query.size
    }

    private fun u16(data: ByteArray, offset: Int): Int {
        if (offset + 1 >= data.size) return 0
        return ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
    }

    private fun rawSum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            sum += u16(data, i)
            i += 2
        }
        if (i < end) sum += (data[i].toInt() and 0xFF) shl 8
        return sum
    }

    private fun checksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = rawSum(data, offset, length)
        while ((sum ushr 16) != 0) sum = (sum and 0xFFFF) + (sum ushr 16)
        return sum.inv() and 0xFFFF
    }
}
