package com.ketvoice.app.automix

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.cos
import kotlin.math.sin

/** r12: the rows of the rhythm model's position table that its export left empty, see [BeatRope]. */
class BeatRopeTest {
    /** A file of the model's size whose tables stop at row 300, as published. */
    private fun published(): ByteArray {
        val bytes = ByteArray(BEAT_BYTES.toInt()) { (it * 31).toByte() }
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in BeatRope.FIRST_ROW * BeatRope.WIDTH until BeatRope.ROWS * BeatRope.WIDTH) {
            b.putShort(BeatRope.COS_AT + 2 * i, 0x3C00); b.putShort(BeatRope.SIN_AT + 2 * i, 0)
        }
        return bytes
    }

    private fun value(half: Short): Double {
        val h = half.toInt() and 0xffff; val e = (h shr 10) and 31; val f = h and 1023
        val m = if (e == 0) f / 1024.0 / 16384.0 else (1 + f / 1024.0) * Math.pow(2.0, e - 15.0)
        return if (h and 0x8000 != 0) -m else m
    }

    @Test fun theMissingRowsAreWrittenAndNothingElse() {
        val before = published()
        val model = ByteBuffer.wrap(before)
        assertTrue(BeatRope.broken(model))
        val whole = BeatRope.whole(model).order(ByteOrder.LITTLE_ENDIAN)
        assertFalse(BeatRope.broken(whole))
        for (row in intArrayOf(300, 377, 499)) for (k in 0 until BeatRope.WIDTH) {
            val angle = row / Math.pow(10_000.0, (k / 2) * 2.0 / 32)
            assertEquals(cos(angle), value(whole.getShort(BeatRope.COS_AT + 2 * (row * 32 + k))), 5e-4)
            assertEquals(sin(angle), value(whole.getShort(BeatRope.SIN_AT + 2 * (row * 32 + k))), 5e-4)
        }
        val after = ByteArray(before.size).also { whole.duplicate().apply { clear() }.get(it) }
        val changed = before.indices.filter { before[it] != after[it] }
        val tables = listOf(BeatRope.SIN_AT, BeatRope.COS_AT).map { it + 300 * 64 until it + 500 * 64 }
        assertTrue(changed.isNotEmpty() && changed.all { i -> tables.any { i in it } })
        // A whole model is run as it is, without a copy.
        assertTrue(BeatRope.whole(whole) === whole)
    }

    @Test fun theDownloadedFileStaysAsPublished() {
        val file = File.createTempFile("beat", ".tflite")
        try {
            val bytes = published(); file.writeBytes(bytes)
            assertFalse(BeatRope.broken(BeatRope.whole(file)))
            assertArrayEquals(bytes, file.readBytes())
        } finally { file.delete() }
    }

    @Test fun halvesAreRoundedToTheNearest() {
        for ((v, h) in listOf(0.0 to 0, 1.0 to 0x3C00, -1.0 to 0xBC00, .5 to 0x3800, 1.0 / 3 to 0x3555, 6.103515625e-5 to 0x0400, 5.9604645e-8 to 1, .99999 to 0x3C00))
            assertEquals("$v", h, BeatRope.half(v).toInt() and 0xffff)
    }

    /** What the build packages is what the app would complete itself (the build script holds its own copy of the formula). */
    @Test fun thePackagedModelIsWhole() {
        val packaged = File("build/generated/assets/ketmixBeatModelMobileDebug/beat/ketmix-beat-small0.tflite").takeIf { it.isFile }
        assumeTrue("the model is not packaged in this build", packaged != null)
        val digest = MessageDigest.getInstance("SHA-256").digest(packaged!!.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals("64899abff7e8058d30fb184340d1447cd6fa7bb0e836889f3cd827f615cc5477", digest)
    }
}
