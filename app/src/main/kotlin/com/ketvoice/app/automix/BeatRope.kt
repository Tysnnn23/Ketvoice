package com.ketvoice.app.automix

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * The rhythm model published as `ketmix-beat-v1` carries a fault of the export it was made from: the table that tells
 * its attention how far apart two frames are (rotary positions, a cosine and a sine of 500 frames × 32, float16) was
 * filled for the first 300 frames only; the last 200 are left at "no rotation" (1 and 0). The last 4 s of each 10 s
 * window were therefore read as if everything happened at once: on eight real songs the beat probability was off by
 * .20 there against the original network, .05 before them. The table is a formula, so it is written anew here, in the
 * copy that is run; the published file and its digest stay as they are. With it the two agree within .01 everywhere.
 *
 * Mobile and Quest APKs carry the table already right (app/build.gradle.kts writes it when it packages the model).
 */
internal object BeatRope {
    /** Where the two tables lie in the published file. */
    const val SIN_AT = 18_095_764
    const val COS_AT = 18_127_776
    const val ROWS = 500
    const val WIDTH = 32
    /** The first row the export left out. */
    const val FIRST_ROW = 300
    private const val ONE: Short = 0x3C00

    /** True when [model] is the published file with its table unfinished. */
    fun broken(model: ByteBuffer): Boolean {
        if (model.capacity().toLong() != BEAT_BYTES) return false
        val b = model.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        for (i in FIRST_ROW * WIDTH until ROWS * WIDTH)
            if (b.getShort(COS_AT + 2 * i) != ONE || b.getShort(SIN_AT + 2 * i) != 0.toShort()) return false
        return true
    }

    /** Writes the missing rows into [model] (writable). */
    fun complete(model: ByteBuffer) {
        val b = model.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        for (row in FIRST_ROW until ROWS) for (k in 0 until WIDTH) {
            val angle = row * 10_000.0.pow(-(k / 2) * 2.0 / WIDTH)
            val at = 2 * (row * WIDTH + k)
            b.putShort(COS_AT + at, half(cos(angle)))
            b.putShort(SIN_AT + at, half(sin(angle)))
        }
    }

    /** [model] itself when its table is whole, else a completed copy of it in memory. */
    fun whole(model: ByteBuffer): ByteBuffer {
        if (!broken(model)) return model
        val copy = ByteBuffer.allocateDirect(model.capacity()).order(ByteOrder.nativeOrder())
        copy.put(model.duplicate().apply { clear() }); copy.rewind()
        complete(copy)
        return copy
    }

    /** The downloaded [file] mapped and completed: only the pages of the table are copied in memory, the file is left as it was. */
    fun whole(file: File): ByteBuffer = RandomAccessFile(file, "rw").channel.use { channel ->
        val mapped = channel.map(FileChannel.MapMode.PRIVATE, 0L, channel.size())
        if (broken(mapped)) complete(mapped)
        mapped.order(ByteOrder.nativeOrder())
    }

    /** The nearest float16 of [v] (-1..1), ties to even; what is too small for a normal one is rounded to a subnormal. */
    internal fun half(v: Double): Short {
        val sign = if (v < 0) 0x8000 else 0
        val m = kotlin.math.abs(v)
        var exponent = if (m == 0.0) -14 else Math.getExponent(m).coerceAtLeast(-14)
        var fraction = Math.rint(m * 2.0.pow(10 - exponent)).toInt()
        if (fraction == 2_048) { fraction = 1_024; exponent++ }
        val bits = if (fraction < 1_024) fraction else ((exponent + 15) shl 10) or (fraction - 1_024)
        return (sign or bits).toShort()
    }
}
