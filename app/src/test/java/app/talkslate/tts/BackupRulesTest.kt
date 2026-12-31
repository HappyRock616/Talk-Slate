package app.talkslate.tts

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Element

/**
 * What leaves the phone through Android's backup. `allowBackup="false"` stops
 * cloud backup; the rules do so again for Android 12 and up, and let the app's
 * files (models, voices, settings) move to a new phone.
 */
class BackupRulesTest {

    private val allDomains = setOf(
        "root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref",
    )

    private fun parse(path: String) =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File(path)).documentElement

    private fun section(name: String): Element {
        val node = parse("src/main/res/xml/data_extraction_rules.xml").getElementsByTagName(name).item(0)
        assertNotNull("$name missing", node)
        return node as Element
    }

    private fun Element.rules(tag: String): Set<Pair<String, String>> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .map { it.getAttribute("domain") to it.getAttribute("path") }
            .toSet()
    }

    @Test
    fun manifestTurnsOffBackupAndPointsAtTheRules() {
        val app = parse("src/main/AndroidManifest.xml").getElementsByTagName("application").item(0) as Element
        val ns = "http://schemas.android.com/apk/res/android"
        assertEquals("false", app.getAttributeNS(ns, "allowBackup"))
        assertEquals("@xml/data_extraction_rules", app.getAttributeNS(ns, "dataExtractionRules"))
    }

    @Test
    fun cloudBackupExcludesEveryDomain() {
        val cloud = section("cloud-backup")
        assertEquals("cloud backup must not include anything", emptySet<Pair<String, String>>(), cloud.rules("include"))
        assertEquals(allDomains.map { it to "." }.toSet(), cloud.rules("exclude"))
    }

    @Test
    fun deviceTransferCarriesTheAppsFiles() {
        val transfer = section("device-transfer")
        assertEquals(setOf("file" to "."), transfer.rules("include"))
        assertEquals(emptySet<Pair<String, String>>(), transfer.rules("exclude"))
    }
}
