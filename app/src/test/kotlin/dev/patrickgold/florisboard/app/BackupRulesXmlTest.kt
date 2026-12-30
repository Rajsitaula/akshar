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

package dev.patrickgold.florisboard.app

import dev.patrickgold.florisboard.ime.nlp.personalization.PersonalizationStore
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BackupRulesXmlTest {

    companion object {
        private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

        private val EXPECTED_ALLOWLIST: Set<Pair<String, String>> = setOf(
            "root" to "jetpref_datastore",
            "file" to "ime/keyboard",
            "file" to "ime/languagepack",
        )

        private val FORBIDDEN_PATH_MARKERS: List<String> = listOf(
            "floris_user_dictionary",
            "personal",
            "learn",
            "clipboard",
            "no_backup",
            "ime/theme",
        )
    }

    private fun ruleCoversFileRelativePath(domain: String, path: String, targetFileRelativePath: String): Boolean {
        val normDomain = domain.trim().lowercase()
        val normPath = path.trim().replace('\\', '/').trim('/').lowercase()
        val normTarget = targetFileRelativePath.trim().replace('\\', '/').trim('/').lowercase()
        if (normDomain != "file") return false
        if (normPath.isEmpty() || normPath == ".") return true
        return normPath == normTarget ||
            normTarget.startsWith("$normPath/") ||
            normPath.startsWith("$normTarget/")
    }

    private fun ruleCoversRootRelativePath(domain: String, path: String, targetRootRelativePath: String): Boolean {
        val normDomain = domain.trim().lowercase()
        val normPath = path.trim().replace('\\', '/').trim('/').lowercase()
        val normTarget = targetRootRelativePath.trim().replace('\\', '/').trim('/').lowercase()
        if (normDomain.contains("no_backup")) return true
        if (normDomain != "root") return false
        if (normPath.isEmpty() || normPath == ".") return true
        return normPath == normTarget ||
            normTarget.startsWith("$normPath/") ||
            normPath.startsWith("$normTarget/")
    }

    private fun resolveAppDir(): File {
        val candidates = listOf(File("."), File("app"))
        return candidates.firstOrNull {
            File(it, "src/main/AndroidManifest.xml").isFile
        } ?: error("Could not locate app module directory from ${File(".").absolutePath}")
    }

    private fun parseXml(file: File): Document {
        assertTrue(file.isFile, "Missing XML file at ${file.path}")
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newDocumentBuilder().parse(file)
    }

    private fun directChildElements(parent: Element, tagName: String): List<Element> {
        val children = parent.childNodes
        val result = ArrayList<Element>()
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val element = node as Element
                if (element.tagName == tagName) {
                    result.add(element)
                }
            }
        }
        return result
    }

    private fun allRuleElements(document: Document): List<Element> {
        val result = ArrayList<Element>()
        for (tag in listOf("include", "exclude")) {
            val nodes = document.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val element = nodes.item(i) as? Element ?: continue
                result.add(element)
            }
        }
        return result
    }

    private fun assertNoForbiddenRules(document: Document, sourceLabel: String) {
        val rules = allRuleElements(document)
        assertTrue(rules.isNotEmpty(), "$sourceLabel must declare explicit allowlist <include> rules")
        for (rule in rules) {
            val domain = rule.getAttribute("domain").trim()
            val path = rule.getAttribute("path").trim()
            assertNotEquals(
                "database",
                domain.lowercase(),
                "$sourceLabel must never reference the database domain (found <${rule.tagName} domain=\"$domain\" path=\"$path\"/>)",
            )
            val lowerPath = path.lowercase()
            for (marker in FORBIDDEN_PATH_MARKERS) {
                assertFalse(
                    lowerPath.contains(marker),
                    "$sourceLabel rule path '$path' must not mention '$marker'",
                )
            }
        }
    }

    private fun assertSectionMatchesAllowlist(section: Element, sectionLabel: String) {
        val includes = directChildElements(section, "include")
        val excludes = directChildElements(section, "exclude")
        assertTrue(
            excludes.isEmpty(),
            "$sectionLabel must rely on allowlist semantics without out-of-include <exclude> rules",
        )
        val actualPairs = includes.map { it.getAttribute("domain").trim() to it.getAttribute("path").trim() }
        assertEquals(
            EXPECTED_ALLOWLIST.size,
            actualPairs.size,
            "$sectionLabel must contain exactly ${EXPECTED_ALLOWLIST.size} <include> entries",
        )
        assertEquals(
            EXPECTED_ALLOWLIST,
            actualPairs.toSet(),
            "$sectionLabel must allowlist only $EXPECTED_ALLOWLIST",
        )
    }

    @Test
    fun `manifest points at split backup_rules and data_extraction_rules resources`() {
        val appDir = resolveAppDir()
        val manifest = parseXml(File(appDir, "src/main/AndroidManifest.xml"))
        val applications = manifest.getElementsByTagName("application")
        assertEquals(1, applications.length, "Expected exactly one <application> element")
        val application = applications.item(0) as? Element
        assertNotNull(application, "Missing <application> element in AndroidManifest.xml")

        assertEquals(
            "@xml/data_extraction_rules",
            application.getAttributeNS(ANDROID_NS, "dataExtractionRules"),
            "android:dataExtractionRules must reference @xml/data_extraction_rules",
        )
        assertEquals(
            "@xml/backup_rules",
            application.getAttributeNS(ANDROID_NS, "fullBackupContent"),
            "android:fullBackupContent must reference @xml/backup_rules",
        )
        assertFalse(
            File(appDir, "src/main/res/xml-v31/backup_rules.xml").exists(),
            "Legacy res/xml-v31/backup_rules.xml must be deleted so API 31+ uses res/xml/data_extraction_rules.xml",
        )
    }

    @Test
    fun `backup_rules allows only preferences and ime files with zero database rules`() {
        val appDir = resolveAppDir()
        val doc = parseXml(File(appDir, "src/main/res/xml/backup_rules.xml"))
        val root = doc.documentElement
        assertEquals("full-backup-content", root.tagName)

        assertNoForbiddenRules(doc, "res/xml/backup_rules.xml")
        assertSectionMatchesAllowlist(root, "res/xml/backup_rules.xml <full-backup-content>")
    }

    @Test
    fun `data_extraction_rules excludes databases from both cloud-backup and device-transfer`() {
        val appDir = resolveAppDir()
        val doc = parseXml(File(appDir, "src/main/res/xml/data_extraction_rules.xml"))
        val root = doc.documentElement
        assertEquals("data-extraction-rules", root.tagName)

        assertNoForbiddenRules(doc, "res/xml/data_extraction_rules.xml")

        val cloudBackupSections = directChildElements(root, "cloud-backup")
        assertEquals(1, cloudBackupSections.size, "Expected exactly one <cloud-backup> section")
        assertSectionMatchesAllowlist(cloudBackupSections.first(), "res/xml/data_extraction_rules.xml <cloud-backup>")

        val deviceTransferSections = directChildElements(root, "device-transfer")
        assertEquals(1, deviceTransferSections.size, "Expected exactly one <device-transfer> section")
        assertSectionMatchesAllowlist(deviceTransferSections.first(), "res/xml/data_extraction_rules.xml <device-transfer>")
    }

    @Test
    fun `no backup or extraction include rule covers no_backup personalization directory`() {
        val appDir = resolveAppDir()
        val targetPath = "no_backup/${PersonalizationStore.DIRECTORY_NAME}"
        assertEquals("no_backup/personalization", targetPath)
        assertEquals("learned-v1.tsv", PersonalizationStore.FILE_NAME)

        val backupDoc = parseXml(File(appDir, "src/main/res/xml/backup_rules.xml"))
        val extractionDoc = parseXml(File(appDir, "src/main/res/xml/data_extraction_rules.xml"))

        val sections = listOf(
            "backup_rules.xml <full-backup-content>" to backupDoc.documentElement,
            "data_extraction_rules.xml <cloud-backup>" to directChildElements(
                extractionDoc.documentElement,
                "cloud-backup",
            ).single(),
            "data_extraction_rules.xml <device-transfer>" to directChildElements(
                extractionDoc.documentElement,
                "device-transfer",
            ).single(),
        )

        for ((label, section) in sections) {
            val includes = directChildElements(section, "include")
            assertTrue(includes.isNotEmpty(), "$label must keep allowlist <include> semantics")
            for (rule in includes) {
                val domain = rule.getAttribute("domain").trim()
                val path = rule.getAttribute("path").trim()
                assertFalse(
                    ruleCoversRootRelativePath(domain, path, targetPath),
                    "$label include rule domain='$domain' path='$path' must not cover '$targetPath'",
                )
            }
        }
    }

    @Test
    fun `no cloud backup or extraction include rule covers ime theme directory`() {
        val appDir = resolveAppDir()
        val targetPath = "ime/theme"

        val backupDoc = parseXml(File(appDir, "src/main/res/xml/backup_rules.xml"))
        val extractionDoc = parseXml(File(appDir, "src/main/res/xml/data_extraction_rules.xml"))

        val sections = listOf(
            "backup_rules.xml <full-backup-content>" to backupDoc.documentElement,
            "data_extraction_rules.xml <cloud-backup>" to directChildElements(
                extractionDoc.documentElement,
                "cloud-backup",
            ).single(),
            "data_extraction_rules.xml <device-transfer>" to directChildElements(
                extractionDoc.documentElement,
                "device-transfer",
            ).single(),
        )

        for ((label, section) in sections) {
            val includes = directChildElements(section, "include")
            assertTrue(includes.isNotEmpty(), "$label must keep allowlist <include> semantics")
            for (rule in includes) {
                val domain = rule.getAttribute("domain").trim()
                val path = rule.getAttribute("path").trim()
                assertFalse(
                    ruleCoversFileRelativePath(domain, path, targetPath),
                    "$label include rule domain='$domain' path='$path' must not cover '$targetPath'",
                )
            }
        }
    }
}
