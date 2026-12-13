package app.showhow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class OnboardingTest {

    @Test
    fun readinessCoversAllFourCombinations() {
        assertFalse(SetupRouter.isReady(serviceConnected = false, micGranted = false))
        assertFalse(SetupRouter.isReady(serviceConnected = true, micGranted = false))
        assertFalse(SetupRouter.isReady(serviceConnected = false, micGranted = true))
        assertTrue(SetupRouter.isReady(serviceConnected = true, micGranted = true))
    }

    @Test
    fun entryStepRoutesCorrectlyForFirstRunAndOemRecovery() {
        // Ready -> go straight to MainActivity (null)
        assertNull(SetupRouter.entryStep(serviceConnected = true, micGranted = true, hasSavedLanguage = false))
        assertNull(SetupRouter.entryStep(serviceConnected = true, micGranted = true, hasSavedLanguage = true))

        // First run (no saved language) -> Screen 1 (LANGUAGE)
        assertEquals(
            SetupStep.LANGUAGE,
            SetupRouter.entryStep(serviceConnected = false, micGranted = false, hasSavedLanguage = false),
        )
        assertEquals(
            SetupStep.LANGUAGE,
            SetupRouter.entryStep(serviceConnected = true, micGranted = false, hasSavedLanguage = false),
        )

        // Language already saved, OEM killed service or mic revoked -> Screen 2 (PERMISSIONS)
        assertEquals(
            SetupStep.PERMISSIONS,
            SetupRouter.entryStep(serviceConnected = false, micGranted = true, hasSavedLanguage = true),
        )
        assertEquals(
            SetupStep.PERMISSIONS,
            SetupRouter.entryStep(serviceConnected = true, micGranted = false, hasSavedLanguage = true),
        )
    }

    @Test
    fun allElevenSarvamLanguagesRoundTripAndResolveHints() {
        assertEquals(11, AppLang.entries.size)
        for (lang in AppLang.entries) {
            assertEquals(lang, AppLang.fromCode(lang.bcp47))
            assertEquals(lang, AppLang.fromCode(lang.androidTag))
        }
        // Odia alias: Sarvam uses od-IN while Android uses or
        assertEquals(AppLang.OD, AppLang.fromCode("od-IN"))
        assertEquals(AppLang.OD, AppLang.fromCode("or"))

        val hint = Hint(hi = "यहाँ दबाइए", en = "Tap here", mr = "येथे दाबा")
        assertEquals("Tap here", hint.textFor(AppLang.EN))
        assertEquals("यहाँ दबाइए", hint.textFor(AppLang.HI))
        assertEquals("येथे दाबा", hint.textFor(AppLang.MR))
        // Unspecified regional language still falls back to Hindi
        assertEquals("यहाँ दबाइए", hint.textFor(AppLang.TA))

        // Blank fallback
        assertEquals("Tap here", Hint(hi = "", en = "Tap here").textFor(AppLang.HI))
        assertEquals("यहाँ दबाइए", Hint(hi = "यहाँ दबाइए", en = "").textFor(AppLang.EN))

        // Bundled offline flow parses and has localized titles for all 11 languages
        val flowFile = listOf(
            File("../../flows/settings-text-size.json"),
            File("../flows/settings-text-size.json"),
            File("flows/settings-text-size.json"),
        ).firstOrNull { it.isFile } ?: File("../../flows/settings-text-size.json")
        assertTrue("Expected flow file at ${flowFile.absolutePath}", flowFile.isFile)
        val flow = FlowParser.parse(flowFile.readText())
        assertEquals("अक्षरे मोठी करा", flow.title.textFor(AppLang.MR))
        for (lang in AppLang.entries) {
            assertTrue("Blank title for $lang", flow.title.textFor(lang).isNotBlank())
            if (lang != AppLang.HI) {
                assertFalse("Title for $lang fell back to Hindi", flow.title.textFor(lang) == flow.title.hi)
            }
        }
    }

    @Test
    fun everyTranslatableStringExistsInAllElevenLocales() {
        val resDir = File("src/main/res").takeIf { it.isDirectory }
            ?: File("android/app/src/main/res")
        assertTrue("Expected res directory at ${resDir.absolutePath}", resDir.isDirectory)

        val baseStrings = parseStringKeys(File(resDir, "values/strings.xml"), includeNonTranslatable = false)
        assertTrue("Base strings should not be empty", baseStrings.isNotEmpty())

        val regionalTags = AppLang.entries.map { it.androidTag }.filter { it != "en" }
        assertEquals(10, regionalTags.size)

        for (tag in regionalTags) {
            val file = File(resDir, "values-$tag/strings.xml")
            assertTrue("Missing localization file: ${file.path}", file.isFile)
            val localizedKeys = parseStringKeys(file, includeNonTranslatable = true)
            val missing = baseStrings - localizedKeys
            assertTrue("values-$tag/strings.xml is missing keys: $missing", missing.isEmpty())
        }
    }

    private fun parseStringKeys(file: File, includeNonTranslatable: Boolean): Set<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val keys = mutableSetOf<String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as org.w3c.dom.Element
            if (!includeNonTranslatable && el.getAttribute("translatable") == "false") continue
            val name = el.getAttribute("name")
            if (name.isNotBlank()) keys.add(name)
        }
        return keys
    }
}
