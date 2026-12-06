package io.github.lborgman.remotemic

import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** State and log lines shared by the service and the activity. */
object Status {
    private const val MAX_LINES = 200
    private val lines = ArrayDeque<String>()
    private val main = Handler(Looper.getMainLooper())
    private val format = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Volatile
    var running = false
        private set

    /** Called on the main thread whenever the state or the log changes. */
    @Volatile
    var listener: (() -> Unit)? = null

    @Synchronized
    fun log(message: String) {
        lines.addLast("${format.format(Date())}  $message")
        while (lines.size > MAX_LINES) lines.removeFirst()
        notifyListener()
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    fun setRunning(value: Boolean) {
        running = value
        notifyListener()
    }

    private fun notifyListener() {
        main.post { listener?.invoke() }
    }
}
