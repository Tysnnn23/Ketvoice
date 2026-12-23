package com.ketvoice.app.data

import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

/** 9.3: from Wi-Fi to mobile, or back after a cut, requests open connections of their own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class NetWatchHostTest {
    @Test fun anotherNetworkMeansNewConnections() {
        fun pool() = Net.client.connectionPool
        val wifi = ShadowNetwork.newInstance(1); val mobile = ShadowNetwork.newInstance(2)
        val first = pool()
        NetWatch.onAvailable(wifi); NetWatch.onAvailable(wifi)
        assertSame("the network the app started on", first, pool())
        NetWatch.onAvailable(mobile)
        val second = pool(); assertNotSame(first, second)
        NetWatch.onLost(mobile); NetWatch.onAvailable(mobile)
        assertNotSame("back after a cut", second, pool())
        NetWatch.start(org.robolectric.RuntimeEnvironment.getApplication())
    }
}
