package com.yohai.careerpathmate.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class BackupPrivacyTest {

    @Test
    fun manifestDisablesAndroidBackup() {
        val manifest = parseXml("AndroidManifest.xml")
        val application = manifest.getElementsByTagName("application").item(0) as Element

        assertEquals("false", application.getAttribute("android:allowBackup"))
    }

    @Test
    fun legacyBackupRulesExcludeDatabasesPreferencesAndFiles() {
        val document = parseXml("res/xml/backup_rules.xml")
        val excluded = domains(document.getElementsByTagName("exclude"))

        assertTrue(excluded.containsAll(setOf("database", "sharedpref", "file", "external")))
    }

    @Test
    fun cloudBackupExcludesPrivateWorkspaceAndSessionStorage() {
        val document = parseXml("res/xml/data_extraction_rules.xml")
        val cloudBackup = document.getElementsByTagName("cloud-backup").item(0) as? Element
        assertNotNull("cloud-backup rules must be present", cloudBackup)

        val excluded = domains((cloudBackup as Element).getElementsByTagName("exclude"))
        assertTrue(excluded.containsAll(setOf("database", "sharedpref", "file", "external")))
    }

    @Test
    fun deviceTransferExcludesPrivateWorkspaceAndSessionStorage() {
        val document = parseXml("res/xml/data_extraction_rules.xml")
        val deviceTransfer =
            document.getElementsByTagName("device-transfer").item(0) as? Element
        assertNotNull("device-transfer rules must be present", deviceTransfer)

        val excluded = domains((deviceTransfer as Element).getElementsByTagName("exclude"))
        assertTrue(excluded.containsAll(setOf("database", "sharedpref", "file", "external")))
    }

    @Test
    fun noBackupRuleContainsAnIncludeForPrivateDomains() {
        listOf("res/xml/backup_rules.xml", "res/xml/data_extraction_rules.xml").forEach { path ->
            val document = parseXml(path)
            val includes = domains(document.getElementsByTagName("include"))
            assertTrue("$path must not re-include private data", includes.isEmpty())
        }
    }

    private fun domains(nodes: org.w3c.dom.NodeList): Set<String> =
        buildSet {
            for (index in 0 until nodes.length) {
                val element = nodes.item(index) as? Element ?: continue
                add(element.getAttribute("domain"))
            }
        }

    private fun parseXml(relativePath: String) = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(mainSourceFile(relativePath))

    private fun mainSourceFile(relativePath: String): File {
        val fromModule = File("src/main/$relativePath")
        if (fromModule.isFile) return fromModule

        val fromRoot = File("app/src/main/$relativePath")
        assertTrue("Missing $relativePath", fromRoot.isFile)
        return fromRoot
    }
}
