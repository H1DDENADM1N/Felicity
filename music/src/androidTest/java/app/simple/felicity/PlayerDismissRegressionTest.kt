package app.simple.felicity

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import android.view.View
import androidx.fragment.app.Fragment
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import app.simple.felicity.activities.MainActivity
import app.simple.felicity.extensions.fragments.BasePlayerFragment
import app.simple.felicity.extensions.fragments.ScopedFragment
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.UserInterfacePreferences
import app.simple.felicity.ui.player.DefaultPlayer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pins the fix for the blank home screen after dismissing the player.
 *
 * The regression: `HeightDeferringInsetsAnimationCallback` used to write the
 * height it read on every progress frame back into the layout params. When the
 * player was dismissed with a fast swipe, the restored home view was attached
 * while the system-bar insets animation (started by the player's own immersive
 * pause) was still running, so the callback saw height 0 and wrote
 * `height = 0` — the view could never be measured again and the home screen
 * stayed empty until something else forced a layout.
 *
 * The swipe has to be fast: a slow drag keeps the player covering the screen
 * until the transaction lands, which is why the bug looked intermittent.
 * Immersive mode has to be on as well, because that is what makes the outgoing
 * player animate the system bars and dispatch insets progress to the new view.
 *
 * Run with:
 *   ./run-smoke-tests.sh app.simple.felicity.PlayerDismissRegressionTest
 */
@RunWith(AndroidJUnit4::class)
class PlayerDismissRegressionTest {

    private lateinit var device: UiDevice
    private var originalImmersiveMode = false

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        device = UiDevice.getInstance(instrumentation)
        device.wakeUp()

        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        check(!keyguard.isKeyguardLocked) {
            "Device is locked; unlock it before running the device regression suite."
        }

        SharedPreferences.init(context)
        originalImmersiveMode = UserInterfacePreferences.isImmersiveMode()
        UserInterfacePreferences.setImmersiveMode(true)
    }

    @After
    fun tearDown() {
        UserInterfacePreferences.setImmersiveMode(originalImmersiveMode)
    }

    @Test
    fun fastFlickRestoresALaidOutHome() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            showHome(scenario)
            dismissOnce(scenario, cycle = 1)
        }
    }

    @Test
    fun repeatedFastFlicksKeepRestoringALaidOutHome() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            showHome(scenario)
            repeat(REPEAT_CYCLES) { index ->
                dismissOnce(scenario, cycle = index + 1)
            }
        }
    }

    /**
     * Opens the player, flicks it away and asserts that the restored home view is
     * laid out within [LAYOUT_BUDGET_MS] — well below the 700 ms delayed repair that
     * an earlier revision used, and roughly one frame on a healthy build.
     */
    private fun dismissOnce(scenario: ActivityScenario<MainActivity>, cycle: Int) {
        openPlayer(scenario)
        check(waitForPlayerSettled(scenario), { "cycle $cycle: player did not settle" })

        flickPlayerAway()
        check(waitForPlayerGone(scenario), { "cycle $cycle: player did not close" })

        val laidOutAt = waitForHomeHeight(scenario, LAYOUT_BUDGET_MS)
        assertTrue(
                "cycle $cycle: home view was still collapsed ${LAYOUT_BUDGET_MS}ms after the pop",
                laidOutAt > 0
        )

        // Survive the rest of the fragment transition: the bug could also come back
        // as "laid out once, then collapsed again" while the animation was settling.
        SystemClock.sleep(SETTLE_MS)
        val (height, containerHeight) = homeHeights(scenario)
        assertTrue(
                "cycle $cycle: home view collapsed after settling (height=$height, container=$containerHeight)",
                containerHeight > 0 && height >= containerHeight * 0.9f
        )
    }

    private fun showHome(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { activity ->
            activity.showHome()
            activity.supportFragmentManager.executePendingTransactions()
        }
        check(
                waitFor(3_000) { topFragment(scenario) != null },
                { "home fragment never appeared" }
        )
    }

    private fun openPlayer(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { activity ->
            val home = topFragment(activity) as? ScopedFragment
                    ?: error("No ScopedFragment on top; cannot open the player")
            home.openFragment(DefaultPlayer.newInstance(), BasePlayerFragment.TAG)
            activity.supportFragmentManager.executePendingTransactions()
        }
    }

    /** Flicks the player down in three steps: ~1200 px in well under 100 ms on a 2800 px screen. */
    private fun flickPlayerAway() {
        val width = device.displayWidth
        val height = device.displayHeight
        device.swipe(
                width / 2,
                (height * 0.32f).toInt(),
                width / 2,
                (height * 0.75f).toInt(),
                FLICK_STEPS
        )
    }

    private fun waitForPlayerSettled(
            scenario: ActivityScenario<MainActivity>,
            timeoutMs: Long = 3_000
    ): Boolean {
        val laidOut = waitFor(timeoutMs) {
            var settled = false
            scenario.onActivity { activity ->
                val top = topFragment(activity)
                settled = top?.tag == BasePlayerFragment.TAG && (top.view?.height ?: 0) > 0
            }
            settled
        }
        if (!laidOut) return false
        // Let the 500 ms enter transition finish so the flick starts from a settled screen.
        SystemClock.sleep(ENTER_SETTLE_MS)
        return true
    }

    private fun waitForPlayerGone(
            scenario: ActivityScenario<MainActivity>,
            timeoutMs: Long = 3_000
    ): Boolean = waitFor(timeoutMs) {
        var gone = false
        scenario.onActivity { activity ->
            val top = topFragment(activity)
            gone = top != null && top.tag != BasePlayerFragment.TAG
        }
        gone
    }

    private fun waitForHomeHeight(
            scenario: ActivityScenario<MainActivity>,
            timeoutMs: Long
    ): Int {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var height = 0

        while (SystemClock.uptimeMillis() < deadline) {
            height = homeHeights(scenario).first
            if (height > 0) return height
            SystemClock.sleep(20)
        }

        return height
    }

    /** @return home view height to container height. */
    private fun homeHeights(scenario: ActivityScenario<MainActivity>): Pair<Int, Int> {
        var home = 0
        var container = 0

        scenario.onActivity { activity ->
            home = activity.supportFragmentManager
                    .findFragmentById(R.id.fragment_container)?.view?.height ?: 0
            container = activity.findViewById<View>(R.id.fragment_container)?.height ?: 0
        }

        return home to container
    }

    private fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs

        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return true
            SystemClock.sleep(30)
        }

        return condition()
    }

    private fun topFragment(scenario: ActivityScenario<MainActivity>): Fragment? {
        var fragment: Fragment? = null
        scenario.onActivity { activity -> fragment = topFragment(activity) }
        return fragment
    }

    private fun topFragment(activity: MainActivity): Fragment? {
        return activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
    }

    companion object {
        /** How many flick cycles the stress case runs. */
        private const val REPEAT_CYCLES = 5

        /** Interpolation steps for the swipe; three is a flick, not a drag. */
        private const val FLICK_STEPS = 3

        /** The restored home view must be laid out within this budget after the pop. */
        private const val LAYOUT_BUDGET_MS = 600L

        /** Time given to the fragment transition after the view is laid out. */
        private const val SETTLE_MS = 700L

        /** Time given to the player's 500 ms enter transition before flicking. */
        private const val ENTER_SETTLE_MS = 700L
    }
}
