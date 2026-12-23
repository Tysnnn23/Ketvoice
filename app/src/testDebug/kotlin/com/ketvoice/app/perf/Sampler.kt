package com.ketvoice.app.perf

/** Samples [thread] every half millisecond: time by the app's own method nearest to the top, and by the step of the start. */
internal class Sampler(private val thread: Thread, private val steps: Set<String> = emptySet()) {
    @Volatile private var on = true
    val top = HashMap<String, Int>(); val step = LinkedHashMap<String, Int>(); var samples = 0
    private val runner = Thread {
        while (on) {
            val stack = thread.stackTrace
            samples++
            stack.firstOrNull { it.className.startsWith("com.ketvoice.app") }
                ?.let { top.merge("${it.className.substringAfterLast('.')}.${it.methodName}", 1, Int::plus) }
            val i = stack.indexOfFirst { "${it.className.substringAfterLast('.')}.${it.methodName}" in steps }
            if (i >= 0) {
                val inner = stack.take(i).lastOrNull { it.className.startsWith("com.ketvoice.app") && it.className != stack[i].className }
                val outer = "${stack[i].className.substringAfterLast('.')}.${stack[i].methodName}"
                step.merge(outer + " > " + (inner?.let { "${it.className.substringAfterLast('.')}.${it.methodName}" } ?: "(itself)"), 1, Int::plus)
            }
            java.util.concurrent.locks.LockSupport.parkNanos(500_000)
        }
    }.apply { isDaemon = true; start() }
    fun stop() { on = false; runner.join() }
    /** The app's methods seen most often, in shares of the samples. */
    fun report(count: Int = 20) = top.entries.sortedByDescending { it.value }.take(count).joinToString("\n") { "      %4.1f %% %s".format(java.util.Locale.ROOT, it.value * 100.0 / samples, it.key) }
}
