package org.kaijinlab.gadgetfs

import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.EventChannel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogBus(
    private val maxLines: Int = 2000,
) {
    private val main = Handler(Looper.getMainLooper())
    private val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)

    private val lines = ArrayDeque<Map<String, String>>(maxLines)

    @Volatile
    private var sink: EventChannel.EventSink? = null

    fun attach(events: EventChannel.EventSink) {
        synchronized(lines) {
            sink = events
            val snapshot = lines.toList()
            main.post {
                if (sink === events) snapshot.forEach { events.success(it) }
            }
        }
    }

    fun detach() {
        sink = null
    }

    fun log(tag: String, msg: String) {
        append(tag, msg, "I")
    }

    private fun append(tag: String, msg: String, level: String) {
        synchronized(lines) {
            val line = mapOf(
                "ts" to sdf.format(Date()), "tag" to tag,
                "message" to msg, "level" to level,
            )
            lines.addLast(line)
            while (lines.size > maxLines) {
                lines.removeFirst()
            }
            val target = sink
            main.post {
                if (sink === target) target?.success(line)
            }
        }
    }

    fun logError(tag: String, msg: String) {
        append(tag, msg, "E")
    }

    fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
        }
    }
}
