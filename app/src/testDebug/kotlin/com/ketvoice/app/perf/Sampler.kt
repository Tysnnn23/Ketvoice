package com.ketvoice.app.perf

/**
 * Samples [thread] about every half millisecond: time by the app's own method nearest to the top, and by the step of the
 * start. A sample weighs the processor time the thread used since the one before (other work on the machine does not
 * count), or the time gone by while it waits for a lock or a file.
 */
internal class Sampler(private val thread: Thread, private val steps: Set<String> = emptySet()) {
    @Volatile private var on = true
    /** Milliseconds. */
    val top = HashMap<String, Double>(); val step = LinkedHashMap<String, Double>(); var total = 0.0
    /** Loading classes: slow under Robolectric, which rewrites each one, and nearly free on a phone (compiled in the APK). Left out of the rest. */
    var loading = 0.0
    var waiting = 0.0
    private val loaders = setOf("java.lang.ClassLoader", "java.lang.invoke.MethodHandleNatives", "org.robolectric.internal.bytecode.SandboxClassLoader")
    private val files = setOf("java.io.FileDescriptor", "java.io.FileOutputStream", "java.io.FileInputStream", "java.io.RandomAccessFile", "java.io.UnixFileSystem",
        "sun.nio.ch.UnixFileDispatcherImpl", "sun.nio.ch.FileDispatcherImpl")
    // By reflection: the tests compile against Android.
    private val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
    private val cpu = Class.forName("java.lang.management.ThreadMXBean").getMethod("getThreadCpuTime", Long::class.javaPrimitiveType)
    @Suppress("DEPRECATION") private fun used() = cpu.invoke(bean, thread.id) as Long
    private val runner = Thread {
        var usedBefore = used(); var wallBefore = System.nanoTime()
        while (on) {
            java.util.concurrent.locks.LockSupport.parkNanos(500_000)
            val stack = thread.stackTrace; val state = thread.state
            val usedNow = used(); val wallNow = System.nanoTime()
            val waits = state != Thread.State.RUNNABLE || stack.firstOrNull()?.className in files
            val ms = (if (waits) wallNow - wallBefore else usedNow - usedBefore) / 1e6
            usedBefore = usedNow; wallBefore = wallNow
            total += ms
            // (Only what runs above the test itself, which Robolectric calls through its own class loader.)
            if (stack.asSequence().takeWhile { !it.className.startsWith("com.ketvoice.app.perf.") }.any { it.className in loaders }) { loading += ms; continue }
            if (waits) waiting += ms
            stack.firstOrNull { it.className.startsWith("com.ketvoice.app") }
                ?.let { top.merge("${it.className.substringAfterLast('.')}.${it.methodName}", ms, Double::plus) }
            val i = stack.indexOfFirst { "${it.className.substringAfterLast('.')}.${it.methodName}" in steps }
            if (i >= 0) {
                val inner = stack.take(i).lastOrNull { it.className.startsWith("com.ketvoice.app") && it.className != stack[i].className }
                val outer = "${stack[i].className.substringAfterLast('.')}.${stack[i].methodName}"
                step.merge(outer + " > " + (inner?.let { "${it.className.substringAfterLast('.')}.${it.methodName}" } ?: "(itself)"), ms, Double::plus)
            }
        }
    }.apply { isDaemon = true; start() }
    fun stop() { on = false; runner.join() }
    /** The app's methods seen most often, in shares of the time. */
    fun report(count: Int = 20) = top.entries.sortedByDescending { it.value }.take(count).joinToString("\n") { "      %4.1f %% %s".format(java.util.Locale.ROOT, it.value * 100.0 / total, it.key) }
}
