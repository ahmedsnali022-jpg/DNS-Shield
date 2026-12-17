package com.ahmedsnali022.dnsshield

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The last few things that happened, kept in memory so a failure can say what
 * led to it instead of only describing the symptom.
 */
object RingLog {

    private const val MAX_LINES = 40
    private val lines = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun add(message: String) {
        lines.addLast(stamp.format(Date()) + "  " + message)
        while (lines.size > MAX_LINES) {
            lines.removeFirst()
        }
    }

    @Synchronized
    fun tail(count: Int): String {
        val list = lines.toList()
        return list.subList(maxOf(0, list.size - count), list.size).joinToString("\n")
    }
}
