package app.simple.felicity.shared.res

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pins the one rule Android lint already enforces as an *error* but nobody runs in CI:
 * a key a translation defines must also exist in the default resource set. Lint calls
 * this `ExtraTranslation`; the failure mode is silent - the stale string is dead weight
 * that looks maintained, and the next translator keeps translating it.
 *
 * Regression (upstream sync `abbc56cb`): `volume_knob_position` and
 * `volume_knob_position_summary` were deleted from `values/strings.xml` when the volume
 * knob position setting went away, but all ten translations kept their copy - 20 lint
 * errors, none of which any test noticed.
 *
 * The default set is read from every `values/\*.xml` ([strings.xml], `play_strings.xml`,
 * `non_translatable_string.xml`, ...), not from `strings.xml` alone: `artflow`, `amoled`
 * and `replay_gain` live in `non_translatable_string.xml`, and reading one file would
 * report them as orphans in six locales on every run.
 *
 * Missing translations are deliberately not asserted - they fall back to the default at
 * runtime and are ordinary translation lag, tracked by `tools/i18n`, not a build defect.
 */
class StringResourceParityTest {

    @Test
    fun `no locale defines a string the default set does not`() {
        val res = resDir()
        val default = stringKeys(File(res, "values"))

        assertTrue(
                "read no default strings from ${File(res, "values")} - the test is looking at the wrong directory",
                default.size > 500
        )

        // key -> the locales that define it, so the report names the fix per key rather
        // than repeating the same key ten times.
        val orphans = sortedMapOf<String, MutableList<String>>()

        for (locale in localeDirs(res)) {
            val extra = stringKeys(locale) - default
            for (key in extra) {
                orphans.getOrPut(key) { mutableListOf() }.add(locale.name)
            }
        }

        if (orphans.isEmpty()) return

        val report = orphans.entries.joinToString("\n") { (key, locales) ->
            "  $key -> ${locales.joinToString(", ")}"
        }
        fail(
                buildString {
                    append("Locale resources define string keys that do not exist in ")
                    append("values/. Lint reports each of these as ExtraTranslation (Error).\n")
                    append("Either restore the default entry or delete the translations:\n")
                    append(report)
                }
        )
    }

    // -------------------------------------------------------------------------------------

    /** `src/main/res` of the module under test - the unit-test working directory is the module. */
    private fun resDir(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile

        while (dir != null) {
            val res = File(dir, "src/main/res")
            if (File(res, "values/strings.xml").isFile) return res

            // Gradle can also be run from the repository root; anchor on the settings file.
            if (File(dir, "settings.gradle").isFile) {
                val fromRoot = File(dir, "shared/src/main/res")
                require(File(fromRoot, "values/strings.xml").isFile) {
                    "found the repository root at $dir but $fromRoot does not look like the shared resources"
                }
                return fromRoot
            }

            dir = dir.parentFile
        }

        throw IllegalStateException(
                "could not locate shared/src/main/res from ${System.getProperty("user.dir")}"
        )
    }

    private fun localeDirs(res: File): List<File> = res.listFiles()
            .orEmpty()
            .filter { it.isDirectory && it.name.startsWith("values-") }
            .sortedBy { it.name }

    private fun stringKeys(dir: File): Set<String> {
        val xml = dir.listFiles { file -> file.isFile && file.extension == "xml" }.orEmpty()
        return xml.flatMap { stringKeysIn(it) }.toSet()
    }

    private fun stringKeysIn(file: File): List<String> {
        val document = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            // No DTDs here, and parsing must never reach out to the network.
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }.newDocumentBuilder().parse(file)

        val strings = document.getElementsByTagName("string")
        return (0 until strings.length)
                .map { strings.item(it) as Element }
                .mapNotNull { it.getAttribute("name").takeIf { name -> name.isNotEmpty() } }
    }
}
