package app.simple.felicity

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import app.simple.felicity.activities.MainActivity
import app.simple.felicity.extensions.fragments.BasePlayerFragment
import app.simple.felicity.extensions.fragments.ScopedFragment
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.UserInterfacePreferences
import app.simple.felicity.ui.home.ArtFlowHome
import app.simple.felicity.ui.home.Dashboard
import app.simple.felicity.ui.home.SimpleHome
import app.simple.felicity.ui.home.TiledHome
import app.simple.felicity.ui.player.DefaultPlayer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-side smoke tests for the launch path. They intentionally avoid asserting on
 * library contents or playback state so they stay stable on any device; what they pin is
 * that the activity boots, that the home preference maps to the right fragment, and that
 * a configuration change does not leave the container empty.
 *
 * Run against a connected device with `./run-smoke-tests.sh` (drives adb directly;
 * Gradle's connectedAndroidTest misreports these runs as failures on AGP 9.4.1).
 */
@RunWith(AndroidJUnit4::class)
class MainActivitySmokeTest {

    private var originalHomeInterface = -1

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        // A locked screen stops the activity under test and ActivityScenario then times
        // out waiting for RESUMED, so wake the device before every case.
        UiDevice.getInstance(instrumentation).wakeUp()

        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        check(!keyguard.isKeyguardLocked) {
            "Device is locked; unlock it before running the device smoke suite."
        }

        SharedPreferences.init(context)
        originalHomeInterface = UserInterfacePreferences.getHomeInterface()
    }

    @After
    fun tearDown() {
        UserInterfacePreferences.setHomeInterface(originalHomeInterface)
    }

    @Test
    fun launchesWithAFragmentInTheContainer() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertNotNull(waitForFragment(scenario))
        }
    }

    @Test
    fun showHomeMapsEachHomeInterfaceToItsFragment() {
        val expected = linkedMapOf(
                UserInterfacePreferences.HOME_INTERFACE_DASHBOARD to Dashboard.TAG,
                UserInterfacePreferences.HOME_INTERFACE_TILED to TiledHome.TAG,
                UserInterfacePreferences.HOME_INTERFACE_ARTFLOW to ArtFlowHome.TAG,
                UserInterfacePreferences.HOME_INTERFACE_SIMPLE to SimpleHome.TAG
        )

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for ((homeInterface, tag) in expected) {
                UserInterfacePreferences.setHomeInterface(homeInterface)

                scenario.onActivity { activity ->
                    activity.showHome()
                    activity.supportFragmentManager.executePendingTransactions()

                    val current = activity.supportFragmentManager
                            .findFragmentById(R.id.fragment_container)
                    assertEquals(tag, current?.tag)
                }
            }
        }
    }

    @Test
    fun recreateKeepsTheContainerPopulated() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertNotNull(waitForFragment(scenario))

            scenario.recreate()

            assertNotNull(waitForFragment(scenario))
        }
    }

    @Test
    fun backgroundAndForegroundKeepTheHomeFragment() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertNotNull(waitForFragment(scenario))

            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)

            assertNotNull(waitForFragment(scenario))
        }
    }

    @Test
    fun playerOpensOverHomeAndBackReturnsToHome() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertNotNull(waitForFragment(scenario))

            scenario.onActivity { activity ->
                activity.showHome()
                activity.supportFragmentManager.executePendingTransactions()

                val home = activity.supportFragmentManager
                        .findFragmentById(R.id.fragment_container) as ScopedFragment
                home.openFragment(DefaultPlayer.newInstance(), BasePlayerFragment.TAG)
                activity.supportFragmentManager.executePendingTransactions()
            }

            scenario.onActivity { activity ->
                val top = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                assertEquals(BasePlayerFragment.TAG, top?.tag)
            }

            scenario.onActivity { activity ->
                activity.onBackPressedDispatcher.onBackPressed()
            }

            assertTrue(waitForTopTagNot(scenario, BasePlayerFragment.TAG))
        }
    }

    private fun waitForTopTagNot(
            scenario: ActivityScenario<MainActivity>,
            tag: String,
            timeoutMs: Long = 10_000
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs

        while (SystemClock.uptimeMillis() < deadline) {
            var topTag: String? = null
            scenario.onActivity { activity ->
                topTag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)?.tag
            }
            if (topTag != null && topTag != tag) return true
            Thread.sleep(100)
        }

        return false
    }

    private fun waitForFragment(
            scenario: ActivityScenario<MainActivity>,
            timeoutMs: Long = 10_000
    ): Fragment? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var fragment: Fragment? = null

        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity { activity ->
                fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
            }
            if (fragment != null) return fragment
            Thread.sleep(100)
        }

        return fragment
    }
}
