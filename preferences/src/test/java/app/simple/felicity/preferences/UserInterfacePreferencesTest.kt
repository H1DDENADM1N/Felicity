package app.simple.felicity.preferences

import app.simple.felicity.manager.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Pins the Audio Pipeline score presentation preference: fresh installs must keep the
 * upstream chip-row style, and the large-header opt-in must round-trip under its own key
 * so the Audio Pipeline dialog can switch styles without touching unrelated UI prefs.
 */
@RunWith(RobolectricTestRunner::class)
class UserInterfacePreferencesTest {

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        SharedPreferences.init(context)
        SharedPreferences.getSharedPreferences().edit().clear().commit()
    }

    @Test
    fun `audio pipeline scores default to the bottom chip style`() {
        assertEquals(
                UserInterfacePreferences.AUDIO_PIPELINE_SCORE_STYLE_CHIPS,
                UserInterfacePreferences.getAudioPipelineScoreStyle()
        )
    }

    @Test
    fun `audio pipeline score style round trips to the large header and back`() {
        UserInterfacePreferences.setAudioPipelineScoreStyle(
                UserInterfacePreferences.AUDIO_PIPELINE_SCORE_STYLE_LARGE)
        assertEquals(
                UserInterfacePreferences.AUDIO_PIPELINE_SCORE_STYLE_LARGE,
                UserInterfacePreferences.getAudioPipelineScoreStyle()
        )

        UserInterfacePreferences.setAudioPipelineScoreStyle(
                UserInterfacePreferences.AUDIO_PIPELINE_SCORE_STYLE_CHIPS)
        assertEquals(
                UserInterfacePreferences.AUDIO_PIPELINE_SCORE_STYLE_CHIPS,
                UserInterfacePreferences.getAudioPipelineScoreStyle()
        )
    }

    @Test
    fun `audio pipeline score style is persisted under its own key`() {
        UserInterfacePreferences.setAudioPipelineScoreStyle(
                UserInterfacePreferences.AUDIO_PIPELINE_SCORE_STYLE_LARGE)

        val persisted = SharedPreferences.getSharedPreferences()
                .getInt(
                        UserInterfacePreferences.AUDIO_PIPELINE_SCORE_STYLE,
                        UserInterfacePreferences.AUDIO_PIPELINE_SCORE_STYLE_CHIPS
                )

        assertEquals(UserInterfacePreferences.AUDIO_PIPELINE_SCORE_STYLE_LARGE, persisted)
    }

    @Test
    fun `changing unrelated ui preferences keeps the selected score style`() {
        UserInterfacePreferences.setAudioPipelineScoreStyle(
                UserInterfacePreferences.AUDIO_PIPELINE_SCORE_STYLE_LARGE)

        UserInterfacePreferences.setImmersiveMode(true)
        UserInterfacePreferences.setPathSortNameDisplay(
                UserInterfacePreferences.PATH_SORT_NAME_DISPLAY_PATH)

        assertEquals(
                UserInterfacePreferences.AUDIO_PIPELINE_SCORE_STYLE_LARGE,
                UserInterfacePreferences.getAudioPipelineScoreStyle()
        )
    }
}
