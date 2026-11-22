package social.tbone.logging

/**
 * Multiplatform-safe logger for `:shared-core`.
 *
 * Android hooks [delegate] into Timber inside `BonyApp.onCreate()`; Desktop
 * and Alpine JVM targets fall back cleanly to stderr/stdout without pulling
 * `timber.log.Timber` or `android.util.Log`.
 */
object TLog {

    interface Delegate {
        fun d(message: String, vararg args: Any?)
        fun i(message: String, vararg args: Any?)
        fun w(message: String, vararg args: Any?)
        fun w(t: Throwable?, message: String, vararg args: Any?)
        fun e(t: Throwable?, message: String, vararg args: Any?)
    }

    @Volatile
    var delegate: Delegate = StderrDelegate

    fun d(message: String, vararg args: Any?) = delegate.d(message, *args)
    fun i(message: String, vararg args: Any?) = delegate.i(message, *args)
    fun w(message: String, vararg args: Any?) = delegate.w(message, *args)
    fun w(t: Throwable?, message: String, vararg args: Any?) = delegate.w(t, message, *args)
    fun e(t: Throwable?, message: String, vararg args: Any?) = delegate.e(t, message, *args)

    private object StderrDelegate : Delegate {
        private fun fmt(msg: String, args: Array<out Any?>): String =
            if (args.isEmpty()) msg else runCatching { String.format(msg, *args) }.getOrDefault(msg)

        override fun d(message: String, vararg args: Any?) {}
        override fun i(message: String, vararg args: Any?) {
            System.err.println("[INFO] ${fmt(message, args)}")
        }
        override fun w(message: String, vararg args: Any?) {
            System.err.println("[WARN] ${fmt(message, args)}")
        }
        override fun w(t: Throwable?, message: String, vararg args: Any?) {
            System.err.println("[WARN] ${fmt(message, args)}${t?.let { " (${it.message})" } ?: ""}")
        }
        override fun e(t: Throwable?, message: String, vararg args: Any?) {
            System.err.println("[ERROR] ${fmt(message, args)}${t?.let { " (${it.message})" } ?: ""}")
        }
    }
}
