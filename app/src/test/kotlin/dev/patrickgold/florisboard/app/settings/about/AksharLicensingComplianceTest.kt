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

package dev.patrickgold.florisboard.app.settings.about

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AksharLicensingComplianceTest {

    private fun resolveAppDir(): File {
        val candidates = listOf(File("."), File("app"))
        return candidates.firstOrNull { File(it, "src/main/assets/license/project_license.txt").isFile }
            ?: error("Could not locate app module directory from ${File(".").absolutePath}")
    }

    private fun resolveRepoRoot(): File {
        val appDir = resolveAppDir().canonicalFile
        return if (File(appDir, "LICENSE").isFile) appDir else appDir.parentFile
    }

    @Test
    fun `project license screen combines Apache 2 NOTICE and full license text cleanly`() {
        val appDir = resolveAppDir()
        val repoRoot = resolveRepoRoot()

        val bundledLicense = File(appDir, "src/main/assets/${AksharLicensePresentation.PROJECT_LICENSE_ASSET}")
            .readText(Charsets.UTF_8)
        val bundledNotice = File(appDir, "src/main/assets/${AksharLicensePresentation.NOTICE_ASSET}")
            .readText(Charsets.UTF_8)
        val rootLicense = File(repoRoot, "LICENSE").readText(Charsets.UTF_8)
        val rootNotice = File(repoRoot, "NOTICE").readText(Charsets.UTF_8)

        assertEquals(rootLicense, bundledLicense, "Bundled project_license.txt must match root LICENSE")
        assertEquals(rootNotice, bundledNotice, "Bundled notice.txt must match root NOTICE")

        val combined = AksharLicensePresentation.combineNoticeAndLicense(bundledNotice, bundledLicense)
        assertTrue(combined.contains("NOTICE (Apache License 2.0 Section 4(d))"))
        assertTrue(combined.contains("FlorisBoard"))
        assertTrue(combined.contains("Madan Puraskar Pustakalaya"))
        // The lexicon section of NOTICE is written from the record of the lexicon build by
        // tools/provenance/sync.py, which also checks every source's credit; this is a spot check.
        assertTrue(combined.contains("Leipzig Corpora Collection"))
        assertTrue(combined.contains("SCOWL"))
        assertTrue(combined.contains("Apache License"))
        assertTrue(combined.contains("Version 2.0, January 2004"))

        // Fallback when NOTICE is unavailable returns raw Apache 2.0 text untouched.
        assertEquals(bundledLicense, AksharLicensePresentation.combineNoticeAndLicense(null, bundledLicense))
        assertEquals(bundledLicense, AksharLicensePresentation.combineNoticeAndLicense("   ", bundledLicense))
    }

    @Test
    fun `AboutLibraries configs expose all required third-party notices and omit stale ICU4C`() {
        val appDir = resolveAppDir()
        val libDir = File(appDir, "src/main/config/libraries")
        val licDir = File(appDir, "src/main/config/licenses")
        assertTrue(libDir.isDirectory, "Missing AboutLibraries libraries config directory")
        assertTrue(licDir.isDirectory, "Missing AboutLibraries licenses config directory")

        val customLicenses = licDir.listFiles { f -> f.extension == "json" }.orEmpty().map { file ->
            val obj = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
            val hash = obj["hash"]?.jsonPrimitive?.content.orEmpty()
            assertTrue(hash.isNotBlank(), "License ${file.name} missing hash")
            assertTrue(obj["content"]?.jsonPrimitive?.content.orEmpty().isNotBlank(), "License ${file.name} missing content")
            hash
        }.toSet()

        val standardSpdx = setOf("Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "ISC", "EPL-2.0", "MPL-2.0")
        val libIds = mutableMapOf<String, List<String>>()
        for (file in libDir.listFiles { f -> f.extension == "json" }.orEmpty()) {
            val obj = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
            val uid = obj["uniqueId"]?.jsonPrimitive?.content.orEmpty()
            assertTrue(uid.isNotBlank(), "Library ${file.name} missing uniqueId")
            val lics = obj["licenses"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            assertTrue(lics.isNotEmpty(), "Library $uid has no licenses")
            for (lic in lics) {
                assertTrue(
                    lic in customLicenses || lic in standardSpdx,
                    "Library $uid references unknown license '$lic'",
                )
            }
            libIds[uid] = lics
        }

        val requiredIds = listOf(
            "florisboard-upstream",
            "aosp-components",
            "google-material-icons",
            "pictogrammers-material-icons",
            "unicode-cldr-v48",
            "nepali-hunspell-mpp",
            "leipzig-nepali-corpora",
            "akshar-nepali-lexicon-sources",
            "akshar-nepali-lm-open-sa",
            "scowl-en-us",
            "rust-jni-rs",
        )
        for (req in requiredIds) {
            assertTrue(req in libIds, "Missing required in-app AboutLibraries entry: $req")
        }
        assertFalse("icu4c" in libIds, "Stale unused icu4c entry must not appear in AboutLibraries")

        // The word lists without a licence were quarantined on 2026-12-24 and are not in this build
        // (docs/DATA_SOURCES.md), so their entry must not come back under any licence label.
        assertFalse(
            "nepali-extended-headwords" in libIds,
            "Quarantined word lists must not be listed in AboutLibraries",
        )
    }

    @Test
    fun `source manifests preserve Strict Offline zero-INTERNET and zero-RECORD_AUDIO guarantees`() {
        val appDir = resolveAppDir()
        val baseManifest = File(appDir, "src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        val fullManifest = File(appDir, "src/full/AndroidManifest.xml").readText(Charsets.UTF_8)

        assertFalse(baseManifest.contains("android.permission.INTERNET"), "Base/Offline manifest must not declare INTERNET")
        assertFalse(baseManifest.contains("android.permission.RECORD_AUDIO"), "Base/Offline manifest must not declare RECORD_AUDIO")
        assertFalse(
            baseManifest.contains("android.speech.RecognitionService"),
            "Base/Offline manifest must not query speech recognition services",
        )
        assertTrue(fullManifest.contains("android.permission.RECORD_AUDIO"), "Full manifest must declare RECORD_AUDIO")
        assertFalse(fullManifest.contains("android.permission.INTERNET"), "Full manifest must not declare INTERNET")

        // Offline Complete Edition: microphone + Android 11+ visibility for on-device English only; zero INTERNET.
        val voiceManifest = File(appDir, "src/voice/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertTrue(
            voiceManifest.contains("android.permission.RECORD_AUDIO"),
            "Voice manifest must declare RECORD_AUDIO",
        )
        assertFalse(voiceManifest.contains("android.permission.INTERNET"), "Voice manifest must not declare INTERNET")
        assertTrue(
            voiceManifest.contains("android.speech.RecognitionService"),
            "Voice manifest must declare RecognitionService visibility for Android on-device English recognition",
        )
        assertFalse(File(appDir, "src/offline/AndroidManifest.xml").exists(), "Strict Offline must add no permissions")
    }

    @Test
    fun `bundled dictionary notices exist and forbidden GPL han sqlite3 stays absent`() {
        val appDir = resolveAppDir()
        val requiredAssets = listOf(
            "ime/dict/ne_NP/LICENSE_LGPL-2.1.txt",
            "ime/dict/ne_NP/README_ne_NP.txt",
            "ime/dict/ne_NP/PROVENANCE.json",
            "ime/dict/ne_NP/akshar_ne_v1.akd",
            "ime/dict/en_US/README_en_US.txt",
            "ime/dict/en_US/PROVENANCE.json",
            "ime/emoji/PROVENANCE.json",
        )
        for (rel in requiredAssets) {
            assertTrue(File(appDir, "src/main/assets/$rel").isFile, "Missing required bundled asset: $rel")
        }
        val hanPack = File(appDir, "src/main/assets/ime/languagepack/org.florisboard.hanshapebasedbasicpack")
        assertFalse(hanPack.exists(), "Forbidden GPL-conflicting han.sqlite3 pack must stay removed")
    }

    @Test
    fun `about screen has no upstream headline entry`() {
        val appDir = resolveAppDir()
        val aboutScreen = File(
            appDir,
            "src/main/kotlin/dev/patrickgold/florisboard/app/settings/about/AboutScreen.kt",
        ).readText(Charsets.UTF_8)
        val defaultStrings = File(appDir, "src/main/res/values/strings.xml").readText(Charsets.UTF_8)
        val nepaliStrings = File(appDir, "src/main/res/values-ne/strings.xml").readText(Charsets.UTF_8)

        assertFalse(
            aboutScreen.contains("about__upstream__"),
            "AboutScreen must not display an upstream headline entry",
        )
        assertFalse(
            defaultStrings.contains("name=\"about__upstream__"),
            "Default strings.xml must not define about__upstream__* strings",
        )
        assertFalse(
            nepaliStrings.contains("name=\"about__upstream__"),
            "Nepali strings.xml must not define about__upstream__* strings",
        )
    }
}
