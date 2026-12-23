package com.ketvoice.app.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** 9.3: the launch is counted beside the main thread, and a crash of the first moment still finds it on the disk. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CrashLoopHostTest {
    @Test fun aCrashRightAfterTheLaunchIsCountedOnTheDisk() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        repeat(CrashLoop.LIMIT) { launch ->
            assertFalse(CrashLoop.beginLaunch(app, now = 1_000L * (launch + 1)))
            CrashLoop.settle() // what Crash's handler does before the process ends
            val written = File(app.dataDir, "shared_prefs/ketvoice-crash-loop.xml").readText()
            assertTrue(written, "name=\"unsteadyLaunches\" value=\"${launch + 1}\"" in written)
        }
        File(app.getExternalFilesDir(null), "logs").apply { mkdirs() }.resolve("crash-2500.txt").writeText("x")
        assertTrue("the next launch opens the safe mode", CrashLoop.beginLaunch(app, now = 3_000))
        CrashLoop.reset(app)
        assertFalse(CrashLoop.beginLaunch(app, now = 4_000))
    }
}
