package com.yohai.careerpathmate.localization

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.annotation.LayoutRes
import androidx.annotation.StringRes
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.databinding.ItemJobStepBinding
import com.yohai.careerpathmate.screens.jobdetails.JobStepViewHolder
import com.yohai.careerpathmate.uiformatting.bidiIsolated
import com.yohai.careerpathmate.uiformatting.formatLocalizedDate
import com.yohai.careerpathmate.uimodels.JobStepUiModel
import com.yohai.careerpathmate.uimodels.StepLocationUi
import com.yohai.careerpathmate.uimodels.StepStatusUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalizationTest {

    @Test
    fun everyTranslatableStringHasAHebrewValue() {
        val english = readStrings("values/strings.xml")
        val hebrew = readStrings("values-iw/strings.xml")

        val missing = english.filterValues { it.translatable }.keys - hebrew.keys
        val blank = hebrew.filterValues { it.value.isBlank() }.keys

        assertTrue("Missing Hebrew translations: $missing", missing.isEmpty())
        assertTrue("Blank Hebrew translations: $blank", blank.isEmpty())
    }

    @Test
    fun knownUntranslatedTitlesAndTyposAreFixedInHebrew() {
        val english = readStrings("values/strings.xml")
        val hebrew = readStrings("values-iw/strings.xml")

        assertEquals("רשימת משרות", hebrew.getValue("job_list_title").value)
        assertEquals("עריכת משרה", hebrew.getValue("edit_job_title").value)
        assertEquals("יצירת שלב", hebrew.getValue("create_step_title").value)
        assertEquals("עריכת שלב", hebrew.getValue("edit_step_title").value)

        listOf("job_list_title", "edit_job_title", "create_step_title", "edit_step_title")
            .forEach { key ->
                assertNotEquals(
                    "$key still falls back to English",
                    english.getValue(key).value,
                    hebrew.getValue(key).value
                )
                assertFalse(
                    "$key still contains untranslated Latin letters",
                    hebrew.getValue(key).value.any { it in 'A'..'Z' || it in 'a'..'z' }
                )
            }
    }

    @Test
    fun englishAndHebrewResourcesResolveForTheirLocales() {
        val english = contextFor("en-US").getString(R.string.job_list_title)
        val hebrew = contextFor("iw-IL").getString(R.string.job_list_title)

        assertEquals("Job List", english)
        assertEquals("רשימת משרות", hebrew)
        assertNotEquals(english, hebrew)
    }

    @Test
    fun localeConfigAdvertisesOnlyLanguagesThatHaveResources() {
        val config = resourceFile("xml/locales_config.xml").readText()
        val declared = Regex("""android:name="([^"]+)"""")
            .findAll(config)
            .map { it.groupValues[1] }
            .toSet()
        val manifest = resourceFile("../AndroidManifest.xml").readText()

        assertEquals(setOf("en", "iw"), declared)
        assertTrue(
            "Manifest must reference the locale config",
            manifest.contains("""android:localeConfig="@xml/locales_config"""")
        )
    }

    @Test
    fun jobStepDateUsesTheLocaleAwareFormatter() {
        val context = contextFor("iw-IL")
        val date = Calendar.getInstance(Locale.US).apply {
            clear()
            set(2026, Calendar.DECEMBER, 4, 12, 0, 0)
        }
        val binding = ItemJobStepBinding.inflate(LayoutInflater.from(context))
        val step = JobStepUiModel(
            date = date,
            name = "Phone screen",
            status = StepStatusUi.Current,
            location = StepLocationUi.Remote,
            jobId = "job-1"
        )

        JobStepViewHolder(binding, {}, {}).bind(step)

        val locale = context.resources.configuration.locales[0]
        val expected = formatLocalizedDate(date, locale)
        val oldUsPattern = SimpleDateFormat("EEE, MMM d, ''yy", Locale.US).format(date.time)
        assertEquals(expected, binding.date.text.toString())
        assertNotEquals(oldUsPattern, binding.date.text.toString())
    }

    @Test
    fun localizedDatesFollowLanguageOrdering() {
        val date = Calendar.getInstance(Locale.US).apply {
            clear()
            set(2026, Calendar.DECEMBER, 4, 12, 0, 0)
        }

        val english = formatLocalizedDate(date, Locale.US)
        val hebrew = formatLocalizedDate(date, Locale.forLanguageTag("he-IL"))

        assertTrue(english.contains("2026"))
        assertTrue(hebrew.contains("2026"))
        assertNotEquals(english, hebrew)
    }

    @Test
    fun dynamicNamesAndEmailsAreBidiIsolatedInHebrew() {
        val context = contextFor("iw-IL")
        val ltrName = context.bidiIsolated("Acme Corp")
        val email = context.bidiIsolated("person@example.com")

        assertTrue(ltrName.toString().contains("Acme Corp"))
        assertTrue(email.toString().contains("person@example.com"))
        assertNotEquals("Acme Corp", ltrName.toString())
        assertNotEquals("person@example.com", email.toString())
    }

    @Test
    fun hebrewLayoutsInflateWithRtlAndLargeFont() {
        val context = contextFor("iw-IL", fontScale = 2f)

        assertEquals(
            View.LAYOUT_DIRECTION_RTL,
            context.resources.configuration.layoutDirection
        )
        layoutResources.forEach { layoutRes ->
            val root = inflate(layoutRes, context)
            assertTrue(
                "${context.resources.getResourceEntryName(layoutRes)} should inflate in Hebrew",
                root.context.resources.configuration.locales[0].language in setOf("iw", "he")
            )
        }

        val sync = inflate(R.layout.dialog_sync_status, context)
        assertEquals(
            context.getString(R.string.sync_status_title),
            sync.findViewById<android.widget.TextView>(R.id.syncTitle).text.toString()
        )
        assertEquals(
            context.getString(R.string.sync_pending_label),
            sync.findViewById<android.widget.TextView>(R.id.syncPendingLabel).text.toString()
        )
    }

    @Test
    fun userFacingDialogAndLayoutTextReferencesResources() {
        val textAttributes = listOf(
            "android:text",
            "android:contentDescription",
            "android:hint",
            "android:title",
            "app:label"
        )
        val literal = Regex("""(${textAttributes.joinToString("|")})="([^"]+)"""")
        val offenders = mutableListOf<String>()

        layoutFiles().forEach { file ->
            literal.findAll(file.readText()).forEach { match ->
                val value = match.groupValues[2]
                if (!value.startsWith("@") && !value.startsWith("?")) {
                    offenders += "${file.path}: ${match.value}"
                }
            }
        }

        assertTrue("Hardcoded user-facing text found: $offenders", offenders.isEmpty())
    }

    @Test
    fun autoCreatedStepNameIsNotHardcodedInKotlin() {
        val source = File("src/main/java").takeIf { it.isDirectory }
            ?: File("app/src/main/java")
        val offenders = source.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filterNot { it.path.contains("/test/") }
            .filter { file -> "auto created" in file.readText() }
            .map { it.path }
            .toList()

        assertTrue("Hardcoded auto-created step name found in $offenders", offenders.isEmpty())
    }

    private fun contextFor(languageTag: String, fontScale: Float = 1f): Context {
        val app = RuntimeEnvironment.getApplication()
        val locale = Locale.forLanguageTag(languageTag)
        val configuration = Configuration(app.resources.configuration).apply {
            setLocale(locale)
            setLayoutDirection(locale)
            this.fontScale = fontScale
        }
        return ContextThemeWrapper(
            app.createConfigurationContext(configuration),
            R.style.Theme_careerpathmate
        )
    }

    private fun inflate(@LayoutRes layoutRes: Int, context: Context): View =
        LayoutInflater.from(context).inflate(layoutRes, null)

    private fun layoutFiles(): List<File> {
        val directories = listOf(
            File("src/main/res/layout"),
            File("app/src/main/res/layout")
        )
        val directory = directories.firstOrNull { it.isDirectory } ?: return emptyList()
        return directory.listFiles { file -> file.extension == "xml" }.orEmpty().toList()
    }

    private fun readStrings(path: String): Map<String, ResourceString> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(resourceFile(path))
        val nodes = document.getElementsByTagName("string")
        return buildMap {
            for (index in 0 until nodes.length) {
                val element = nodes.item(index) as Element
                put(
                    element.getAttribute("name"),
                    ResourceString(
                        value = element.textContent.orEmpty(),
                        translatable = element.getAttribute("translatable") != "false"
                    )
                )
            }
        }
    }

    private fun resourceFile(path: String): File {
        val candidates = listOf(
            File("src/main/res/$path"),
            File("app/src/main/res/$path")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Resource file not found: $path")
    }

    private data class ResourceString(val value: String, val translatable: Boolean)

    private companion object {
        val layoutResources = listOf(
            R.layout.bottom_sheet_list_item,
            R.layout.dialog_delete_account,
            R.layout.dialog_job_list_long_click,
            R.layout.dialog_step_long_click,
            R.layout.dialog_sync_conflict,
            R.layout.dialog_sync_status,
            R.layout.filter_menu,
            R.layout.form_input_spinner,
            R.layout.form_input_text,
            R.layout.fragment_account,
            R.layout.fragment_auth_callback,
            R.layout.fragment_create_job,
            R.layout.fragment_create_job_step,
            R.layout.fragment_detail_placeholder,
            R.layout.fragment_forgot_password,
            R.layout.fragment_guest_import,
            R.layout.fragment_job_details,
            R.layout.fragment_jobs_list,
            R.layout.fragment_local_backup,
            R.layout.fragment_recovery,
            R.layout.fragment_sign_in,
            R.layout.fragment_sign_up,
            R.layout.fragment_verify_email,
            R.layout.item_job,
            R.layout.item_job_step,
            R.layout.view_jobs_list_pane,
            R.layout.view_screen_state
        )
    }
}
