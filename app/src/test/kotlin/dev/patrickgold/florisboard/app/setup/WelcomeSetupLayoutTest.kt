/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.patrickgold.florisboard.app.setup

import dev.patrickgold.florisboard.app.settings.AksharAppLanguage
import dev.patrickgold.florisboard.app.settings.AksharAppLanguagePolicy
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WelcomeSetupLayoutTest {

    private fun resolveAppDir(): File {
        val candidates = listOf(File("."), File("app"))
        return candidates.firstOrNull {
            File(it, "src/main/res/values/strings.xml").isFile
        } ?: error("Could not locate app module directory from ${File(".").absolutePath}")
    }

    private fun parseStringResources(file: File): Map<String, String> {
        assertTrue(file.isFile, "Missing strings.xml at ${file.path}")
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        val result = LinkedHashMap<String, String>(nodes.length)
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as? Element ?: continue
            val name = element.getAttribute("name").orEmpty()
            if (name.isNotBlank()) {
                result[name] = element.textContent.orEmpty()
            }
        }
        return result
    }

    @Test
    fun `hero title matches bilingual Akshar brand contract`() {
        assertEquals("अक्षर Akshar", AKSHAR_HERO_TITLE)
    }

    @Test
    fun `welcome illustration shows only when viewport is at least 340dp wide and 600dp tall`() {
        // 320dp x 568dp phone after app bar and system insets (~432dp available)
        assertFalse(shouldShowWelcomeIllustration(availableWidthDp = 320f, availableHeightDp = 432f))
        // Narrow tall phone (below 340dp width)
        assertFalse(shouldShowWelcomeIllustration(availableWidthDp = 320f, availableHeightDp = 640f))
        // Wide enough but shorter than 600dp
        assertFalse(shouldShowWelcomeIllustration(availableWidthDp = 360f, availableHeightDp = 599f))
        // Landscape phone viewport
        assertFalse(shouldShowWelcomeIllustration(availableWidthDp = 800f, availableHeightDp = 260f))

        // Exact threshold and standard portrait phones
        assertTrue(shouldShowWelcomeIllustration(availableWidthDp = 340f, availableHeightDp = 600f))
        assertTrue(shouldShowWelcomeIllustration(availableWidthDp = 393f, availableHeightDp = 715f))
    }

    @Test
    fun `setup wizard builds ordered single-step-per-screen flow ending with theme and height`() {
        assertEquals(
            listOf(
                SetupWizardStep.CHOOSE_LANGUAGE,
                SetupWizardStep.ENABLE_IME,
                SetupWizardStep.SELECT_IME,
                SetupWizardStep.NOTIFICATIONS,
                SetupWizardStep.CHOOSE_LAYOUTS,
                SetupWizardStep.CUSTOMIZE_APPEARANCE,
            ),
            SetupWizard.steps(requiresNotificationPermission = true),
        )

        assertEquals(
            listOf(
                SetupWizardStep.CHOOSE_LANGUAGE,
                SetupWizardStep.ENABLE_IME,
                SetupWizardStep.SELECT_IME,
                SetupWizardStep.CHOOSE_LAYOUTS,
                SetupWizardStep.CUSTOMIZE_APPEARANCE,
            ),
            SetupWizard.steps(requiresNotificationPermission = false),
        )

        assertEquals(listOf(85, 100, 115, 130), SetupWizard.ONBOARDING_HEIGHT_PRESET_PERCENTS)
    }

    @Test
    fun `setup wizard resolves initial step across fresh install and partial completion states`() {
        // Brand-new launch always asks app language first
        assertEquals(
            SetupWizardStep.CHOOSE_LANGUAGE,
            SetupWizard.resolveInitialStep(
                hasChosenLanguage = false,
                isImeEnabled = false,
                isImeSelected = false,
                requiresNotificationPermission = true,
                notificationPermissionState = NotificationPermissionState.NOT_SET,
                hasConfirmedLayouts = false,
            ),
        )

        // Language chosen, IME not yet enabled
        assertEquals(
            SetupWizardStep.ENABLE_IME,
            SetupWizard.resolveInitialStep(
                hasChosenLanguage = true,
                isImeEnabled = false,
                isImeSelected = false,
                requiresNotificationPermission = true,
                notificationPermissionState = NotificationPermissionState.NOT_SET,
                hasConfirmedLayouts = false,
            ),
        )

        // Returning from System Settings after enabling Akshar advances directly to Select IME
        assertEquals(
            SetupWizardStep.SELECT_IME,
            SetupWizard.resolveInitialStep(
                hasChosenLanguage = true,
                isImeEnabled = true,
                isImeSelected = false,
                requiresNotificationPermission = true,
                notificationPermissionState = NotificationPermissionState.NOT_SET,
                hasConfirmedLayouts = false,
            ),
        )

        // API 33+ asks notification permission before layout selection
        assertEquals(
            SetupWizardStep.NOTIFICATIONS,
            SetupWizard.resolveInitialStep(
                hasChosenLanguage = true,
                isImeEnabled = true,
                isImeSelected = true,
                requiresNotificationPermission = true,
                notificationPermissionState = NotificationPermissionState.NOT_SET,
                hasConfirmedLayouts = false,
            ),
        )

        // Pre-API 33 skips notifications and proceeds to Choose Layouts
        assertEquals(
            SetupWizardStep.CHOOSE_LAYOUTS,
            SetupWizard.resolveInitialStep(
                hasChosenLanguage = true,
                isImeEnabled = true,
                isImeSelected = true,
                requiresNotificationPermission = false,
                notificationPermissionState = NotificationPermissionState.NOT_SET,
                hasConfirmedLayouts = false,
            ),
        )

        // API 33+ with permission denied (skipped) proceeds to Choose Layouts
        assertEquals(
            SetupWizardStep.CHOOSE_LAYOUTS,
            SetupWizard.resolveInitialStep(
                hasChosenLanguage = true,
                isImeEnabled = true,
                isImeSelected = true,
                requiresNotificationPermission = true,
                notificationPermissionState = NotificationPermissionState.DENIED,
                hasConfirmedLayouts = false,
            ),
        )

        // All prerequisites done reaches Theme & Keyboard Height (final screen)
        assertEquals(
            SetupWizardStep.CUSTOMIZE_APPEARANCE,
            SetupWizard.resolveInitialStep(
                hasChosenLanguage = true,
                isImeEnabled = true,
                isImeSelected = true,
                requiresNotificationPermission = true,
                notificationPermissionState = NotificationPermissionState.GRANTED,
                hasConfirmedLayouts = true,
            ),
        )
    }

    @Test
    fun `setup wizard next, previous, progress and name parsing obey step boundaries`() {
        val api33Steps = SetupWizard.steps(requiresNotificationPermission = true)

        assertNull(SetupWizard.previousStep(api33Steps, SetupWizardStep.CHOOSE_LANGUAGE))
        assertEquals(SetupWizardStep.ENABLE_IME, SetupWizard.nextStep(api33Steps, SetupWizardStep.CHOOSE_LANGUAGE))
        assertEquals(SetupWizardStep.CHOOSE_LANGUAGE, SetupWizard.previousStep(api33Steps, SetupWizardStep.ENABLE_IME))
        assertEquals(
            SetupWizardStep.CHOOSE_LAYOUTS,
            SetupWizard.previousStep(api33Steps, SetupWizardStep.CUSTOMIZE_APPEARANCE),
        )
        assertNull(SetupWizard.nextStep(api33Steps, SetupWizardStep.CUSTOMIZE_APPEARANCE))

        assertEquals(1 to 6, SetupWizard.progress(api33Steps, SetupWizardStep.CHOOSE_LANGUAGE))
        assertEquals(6 to 6, SetupWizard.progress(api33Steps, SetupWizardStep.CUSTOMIZE_APPEARANCE))

        val preApi33Steps = SetupWizard.steps(requiresNotificationPermission = false)
        assertEquals(1 to 5, SetupWizard.progress(preApi33Steps, SetupWizardStep.CHOOSE_LANGUAGE))
        assertEquals(5 to 5, SetupWizard.progress(preApi33Steps, SetupWizardStep.CUSTOMIZE_APPEARANCE))
        assertEquals(
            SetupWizardStep.CHOOSE_LAYOUTS,
            SetupWizard.fromNameOrDefault(
                name = SetupWizardStep.NOTIFICATIONS.name,
                steps = preApi33Steps,
                fallback = SetupWizardStep.CHOOSE_LAYOUTS,
            ),
        )
        assertEquals(
            SetupWizardStep.SELECT_IME,
            SetupWizard.fromNameOrDefault(
                name = SetupWizardStep.SELECT_IME.name,
                steps = preApi33Steps,
                fallback = SetupWizardStep.CHOOSE_LANGUAGE,
            ),
        )
    }

    @Test
    fun `app language policy resolves explicit, regional, and auto tags and toggles cleanly`() {
        assertEquals(AksharAppLanguage.ENGLISH, AksharAppLanguagePolicy.resolveActiveLanguage("en", "ne"))
        assertEquals(AksharAppLanguage.NEPALI, AksharAppLanguagePolicy.resolveActiveLanguage("ne", "en"))
        assertEquals(AksharAppLanguage.NEPALI, AksharAppLanguagePolicy.resolveActiveLanguage("ne-NP", "en"))
        assertEquals(AksharAppLanguage.NEPALI, AksharAppLanguagePolicy.resolveActiveLanguage("ne_NP", "en"))
        assertEquals(AksharAppLanguage.NEPALI, AksharAppLanguagePolicy.resolveActiveLanguage("auto", "ne"))
        assertEquals(AksharAppLanguage.NEPALI, AksharAppLanguagePolicy.resolveActiveLanguage("auto", "ne-NP"))
        assertEquals(AksharAppLanguage.ENGLISH, AksharAppLanguagePolicy.resolveActiveLanguage("auto", "en"))
        assertEquals(AksharAppLanguage.ENGLISH, AksharAppLanguagePolicy.resolveActiveLanguage("auto", "fr"))
        assertEquals(AksharAppLanguage.ENGLISH, AksharAppLanguagePolicy.resolveActiveLanguage("", "en"))

        assertEquals("ne", AksharAppLanguagePolicy.toggledTag("en", "en"))
        assertEquals("en", AksharAppLanguagePolicy.toggledTag("ne", "en"))
        assertEquals("en", AksharAppLanguagePolicy.toggledTag("auto", "ne"))
        assertEquals("ne", AksharAppLanguagePolicy.toggledTag("auto", "en"))
    }

    @Test
    fun `welcome and onboarding wizard strings exist in default and Nepali resources without em dashes`() {
        val appDir = resolveAppDir()
        val enStrings = parseStringResources(File(appDir, "src/main/res/values/strings.xml"))
        val neStrings = parseStringResources(File(appDir, "src/main/res/values-ne/strings.xml"))

        val enTagline = assertNotNull(enStrings["akshar__welcome__tagline"], "Missing default akshar__welcome__tagline")
        val neTagline = assertNotNull(neStrings["akshar__welcome__tagline"], "Missing Nepali akshar__welcome__tagline")

        assertEquals("Type Nepali your way. Offline and private.", enTagline)
        assertEquals("आफ्नै तरिकाले नेपाली लेख्नुहोस्। अफलाइन र सुरक्षित।", neTagline)

        val requiredNames = listOf(
            "akshar__welcome__tagline",
            "akshar__app_lang__switch_to_nepali",
            "akshar__app_lang__switch_to_english",
            "akshar__setup__step_of",
            "akshar__setup__language__title",
            "akshar__setup__language__description",
            "akshar__setup__continue_btn",
            "akshar__setup__skip_btn",
            "akshar__setup__status_enabled",
            "akshar__setup__status_selected",
            "akshar__setup__status_allowed",
            "akshar__setup__choose_layouts__title",
            "akshar__setup__choose_layouts__description",
            "akshar__setup__choose_layouts__continue_btn",
            "akshar__setup__choose_layouts_btn",
            "akshar__setup__appearance__title",
            "akshar__setup__appearance__description",
            "akshar__setup__appearance__theme_section",
            "akshar__setup__appearance__height_section",
            "akshar__setup__appearance__height_preset_compact",
            "akshar__setup__appearance__height_preset_default",
            "akshar__setup__appearance__height_preset_tall",
            "akshar__setup__appearance__height_preset_extra_tall",
            "akshar__setup__appearance__reset_height",
        )

        for (name in requiredNames) {
            val en = assertNotNull(enStrings[name], "Missing default string '$name'")
            val ne = assertNotNull(neStrings[name], "Missing Nepali string '$name'")
            assertTrue(en.isNotBlank(), "Blank default string '$name'")
            assertTrue(ne.isNotBlank(), "Blank Nepali string '$name'")
            assertFalse(en.contains('\u2014'), "Default string '$name' must not contain an em dash")
            assertFalse(ne.contains('\u2014'), "Nepali string '$name' must not contain an em dash")
        }

        assertTrue(enStrings.getValue("akshar__setup__step_of").contains("{current}"))
        assertTrue(enStrings.getValue("akshar__setup__step_of").contains("{total}"))
        assertTrue(neStrings.getValue("akshar__setup__step_of").contains("{current}"))
        assertTrue(neStrings.getValue("akshar__setup__step_of").contains("{total}"))
    }
}
