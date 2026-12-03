package app.simple.felicity

import android.app.Instrumentation
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.simple.felicity.activities.MainActivity
import app.simple.felicity.decorations.knobs.FelicityKnobView
import app.simple.felicity.decorations.views.FelicityViewFlipper
import app.simple.felicity.dialogs.app.VolumeKnob
import app.simple.felicity.dialogs.app.VolumeKnob.Companion.showVolumeKnob
import app.simple.felicity.manager.SharedPreferences
import app.simple.felicity.preferences.EqualizerPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin

/**
 * Device tests for the knob relocation of upstream #216: balance, pitch and speed moved out of the
 * speaker settings screen into the pages of the volume sheet.
 *
 * Two things are pinned here that no JVM test can reach:
 *
 *  - the widgets really live in the volume sheet layout (they used to be in `screen_speakers.xml`,
 *    and a stale id there is a silent no-op at runtime);
 *  - the listeners are wired, i.e. rotating a knob actually writes the preference and the
 *    pitch/speed lock mirrors one onto the other on release.
 *
 * The sheet's dialog window is read directly instead of through Espresso's `onView`: the bottom
 * sheet lives in its own window, which the default root matcher does not reach. Values are driven
 * through real [MotionEvent]s because `setKnobPosition()` only reports `onLabel`; every preference
 * write happens in `onRotate` / `onUserInteractionEnd`.
 */
@RunWith(AndroidJUnit4::class)
class VolumeKnobInstrumentedTest {

    private var originalSpeed = 1f
    private var originalPitch = 0f
    private var originalBalance = 0f
    private var originalLocked = false

    @Before
    fun setUp() {
        InstrumentationRegistry.getInstrumentation().targetContext.let { SharedPreferences.init(it) }
        originalSpeed = EqualizerPreferences.getPlaybackSpeed()
        originalPitch = EqualizerPreferences.getPitch()
        originalBalance = EqualizerPreferences.getBalance()
        originalLocked = EqualizerPreferences.isPitchSpeedLocked()

        resetKnobPreferences()
    }

    @After
    fun tearDown() {
        EqualizerPreferences.setPlaybackSpeed(originalSpeed)
        EqualizerPreferences.setPitch(originalPitch)
        EqualizerPreferences.setBalance(originalBalance)
        EqualizerPreferences.setPitchSpeedLocked(originalLocked)
    }

    // ---------------------------------------------------------------------------------------------
    // The relocation itself
    // ---------------------------------------------------------------------------------------------

    @Test
    fun balance_and_volume_share_the_first_page() = withSheet { sheet ->
        val volumePage = sheet.view(R.id.volume_knob_layout)

        assertNotNull("volume knob is missing from the first page", volumePage.findViewById<View>(R.id.volumeKnob))
        assertNotNull("balance knob is missing from the first page", volumePage.findViewById<View>(R.id.balanceKnob))
    }

    @Test
    fun speed_and_pitch_live_on_the_third_page_with_the_lock_button() = withSheet { sheet ->
        assertEquals(
                "volume sheet should page 3 times",
                3,
                sheet.flipper.childCount
        )


        val speedPage = sheet.view(R.id.speed_knob_layout)
        assertNotNull("speed knob is missing", speedPage.findViewById<View>(R.id.speedKnob))
        assertNotNull("pitch knob is missing", speedPage.findViewById<View>(R.id.pitchKnob))
        assertNotNull("pitch/speed lock button is missing", speedPage.findViewById<View>(R.id.lock_pitch_speed_button))
    }

    /**
     * Regression for the clipped first page: the layout used to be a fixed-width row
     * (150dp + 20dp + 175dp = 345dp) inside a sheet that is ~303dp wide on a 363dp phone,
     * so both rings were cut off at the dialogs edge.
     */
    @Test
    fun both_knobs_are_square_and_fit_inside_the_sheet() = withSheet { sheet ->
        val container = sheet.view(R.id.volume_knob_container)
        val containerOrigin = IntArray(2).also { container.getLocationOnScreen(it) }
        val containerLeft = containerOrigin[0]
        val containerRight = containerLeft + container.width

        for (id in intArrayOf(R.id.balanceKnob, R.id.volumeKnob)) {
            val knob = sheet.knob(id)
            val name = sheet.root.resources.getResourceEntryName(id)
            val origin = IntArray(2).also { knob.getLocationOnScreen(it) }

            assertEquals("$name must stay square", knob.width, knob.height)
            assertTrue("$name left edge ${origin[0]} is outside the sheet (starts at $containerLeft)", origin[0] >= containerLeft)
            assertTrue(
                    "$name right edge ${origin[0] + knob.width} overflows the sheet (ends at $containerRight)",
                    origin[0] + knob.width <= containerRight
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Preference -> knob
    // ---------------------------------------------------------------------------------------------
    @Test
    fun knobs_open_at_the_stored_positions() {
        EqualizerPreferences.setPlaybackSpeed(1.25f)
        EqualizerPreferences.setPitch(-3f)
        EqualizerPreferences.setBalance(0.4f)

        withSheet { sheet ->
            assertEquals(
                    "speed knob did not adopt the stored 1.25x",
                    VolumeKnob.speedToKnobValue(1.25f),
                    sheet.knob(R.id.speedKnob).getKnobPosition(),
                    1f
            )
            assertEquals(
                    "pitch knob did not adopt the stored -3 st",
                    VolumeKnob.pitchSemitonesToKnobValue(-3f),
                    sheet.knob(R.id.pitchKnob).getKnobPosition(),
                    1f
            )
            assertEquals(
                    "balance knob did not adopt the stored 0.4 pan",
                    VolumeKnob.panToKnobValue(0.4f),
                    sheet.knob(R.id.balanceKnob).getKnobPosition(),
                    1f
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Knob -> preference
    // ---------------------------------------------------------------------------------------------

    @Test
    fun dragging_the_speed_knob_commits_the_new_speed() = withSheet { sheet ->
        sheet.rotate(sheet.knob(R.id.speedKnob), degrees = 48f)

        val speed = EqualizerPreferences.getPlaybackSpeed()
        assertTrue("expected a faster speed, was $speed", speed > 1.05f)
        // 48° of rotation is 16 knob units (50 -> 66), i.e. 2^(16/50) = 1.25x.
        assertEquals(2.0.pow((16f / 50f).toDouble()).toFloat(), speed, 0.06f)
    }

    @Test
    fun dragging_the_balance_knob_writes_the_pan() = withSheet { sheet ->
        sheet.rotate(sheet.knob(R.id.balanceKnob), degrees = 48f)

        // 16 knob units of the 50-per-side range is +0.32 pan.
        assertEquals("48° should be roughly +0.32 pan", 0.32f, EqualizerPreferences.getBalance(), 0.06f)
    }

    @Test
    fun the_lock_button_toggles_the_preference() = withSheet { sheet ->
        val lock = sheet.view(R.id.lock_pitch_speed_button)

        sheet.onMain { lock.performClick() }
        assertTrue("lock did not engage", EqualizerPreferences.isPitchSpeedLocked())

        sheet.onMain { lock.performClick() }
        assertFalse("lock did not disengage", EqualizerPreferences.isPitchSpeedLocked())
    }

    @Test
    fun the_lock_mirrors_pitch_when_speed_changes() = withSheet { sheet ->
        sheet.onMain { sheet.view(R.id.lock_pitch_speed_button).performClick() }
        assertTrue(EqualizerPreferences.isPitchSpeedLocked())

        sheet.rotate(sheet.knob(R.id.speedKnob), degrees = 48f)

        val speed = EqualizerPreferences.getPlaybackSpeed()
        val pitch = EqualizerPreferences.getPitch()
        assertTrue("speed did not change: $speed", speed > 1.05f)
        assertEquals("pitch must follow speed: 12 * log2(speed)", 12f * log2(speed), pitch, 0.3f)
    }

    // ---------------------------------------------------------------------------------------------

    private fun resetKnobPreferences() {
        EqualizerPreferences.setPlaybackSpeed(1f)
        EqualizerPreferences.setPitch(0f)
        EqualizerPreferences.setBalance(0f)
        EqualizerPreferences.setPitchSpeedLocked(false)
    }

    /**
     * Opens the volume sheet on a live [MainActivity] and hands its view tree to [block].
     *
     * The block runs on the main thread with the sheet already laid out. Paging to the third page
     * also cancels the sheet's 3 second auto-dismiss timer, which would otherwise race the tests.
     */
    private fun withSheet(block: (Sheet) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val instrumentation = InstrumentationRegistry.getInstrumentation()

            scenario.onActivity { activity ->
                activity.showVolumeKnob()
                activity.supportFragmentManager.executePendingTransactions()
            }

            val sheet = awaitSheet(scenario, instrumentation)
            sheet.onMain { sheet.flipper.displayedChild = 2 }

            block(sheet)
        }
    }

    private fun awaitSheet(scenario: ActivityScenario<MainActivity>, instrumentation: Instrumentation): Sheet {
        val deadline = SystemClock.uptimeMillis() + 5_000
        var sheet: Sheet? = null

        while (sheet == null && SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val fragment = activity.supportFragmentManager.fragments
                        .filterIsInstance<VolumeKnob>()
                        .firstOrNull()
                val decor = fragment?.dialog?.window?.decorView as? ViewGroup
                val flipper = decor?.findViewById<FelicityViewFlipper>(R.id.view_flipper)
                if (decor != null && flipper != null && flipper.width > 0) {
                    sheet = Sheet(decor, flipper)
                }
            }
            if (sheet == null) Thread.sleep(50)
        }

        return requireNotNull(sheet) { "volume sheet did not appear within 5 s" }
    }

    private class Sheet(val root: ViewGroup, val flipper: FelicityViewFlipper) {

        fun view(id: Int): View = requireNotNull(root.findViewById<View>(id)) {
            "no view with id ${root.resources.getResourceEntryName(id)} in the volume sheet"
        }

        fun knob(id: Int): FelicityKnobView = view(id) as FelicityKnobView

        fun onMain(action: () -> Unit) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(action)
        }

        /** Swipes [knob] by [degrees] clockwise around its own centre and checks the release landed. */
        fun rotate(knob: FelicityKnobView, degrees: Float) {
            val startPosition = knob.getKnobPosition()
            require(knob.width > 0 && knob.height > 0) { "knob has not been laid out yet" }

            val centreX = knob.width / 2f
            val centreY = knob.height / 2f
            val radius = minOf(knob.width, knob.height) * 0.3f

            fun xAt(angleDeg: Float) = centreX + radius * sin(Math.toRadians(angleDeg.toDouble())).toFloat()
            fun yAt(angleDeg: Float) = centreY - radius * cos(Math.toRadians(angleDeg.toDouble())).toFloat()

            onMain {
                val down = SystemClock.uptimeMillis()
                // Start at 12 o'clock (0°) and drag clockwise, which is what the angle maths expects.
                knob.dispatchTouchEvent(
                        MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, xAt(0f), yAt(0f), 0)
                )
                knob.dispatchTouchEvent(
                        MotionEvent.obtain(down, down + 16, MotionEvent.ACTION_MOVE, xAt(degrees), yAt(degrees), 0)
                )
                knob.dispatchTouchEvent(
                        MotionEvent.obtain(down, down + 32, MotionEvent.ACTION_UP, xAt(degrees), yAt(degrees), 0)
                )
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            assertEquals(
                    "knob did not rotate: expected ${degrees / 3f} units of travel",
                    startPosition + degrees / 3f,
                    knob.getKnobPosition(),
                    2f
            )
        }
    }
}
