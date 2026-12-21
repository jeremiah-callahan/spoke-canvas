package io.github.jeremiahcallahan.spokecanvas

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Enforces SpokeCanvas offline-first & zero-location security invariants (GEMINI.md §9).
 */
class ManifestSecurityTest {

    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun parseManifest(): Element {
        val manifestFile = File("src/main/AndroidManifest.xml")
        assertTrue("Manifest file must exist at ${manifestFile.absolutePath}", manifestFile.exists())
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(manifestFile).documentElement
    }

    @Test
    fun `manifest declares zero internet and zero location permissions`() {
        val root = parseManifest()
        val permissions = root.getElementsByTagName("uses-permission")
        val declared = mutableMapOf<String, String>()
        for (i in 0 until permissions.length) {
            val el = permissions.item(i) as Element
            val name = el.getAttributeNS(androidNs, "name")
            val flags = el.getAttributeNS(androidNs, "usesPermissionFlags")
            declared[name] = flags
        }

        assertFalse("INTERNET must never be declared", "android.permission.INTERNET" in declared)
        assertFalse("ACCESS_FINE_LOCATION must never be declared", "android.permission.ACCESS_FINE_LOCATION" in declared)
        assertFalse("ACCESS_COARSE_LOCATION must never be declared", "android.permission.ACCESS_COARSE_LOCATION" in declared)
        assertFalse("ACCESS_BACKGROUND_LOCATION must never be declared", "android.permission.ACCESS_BACKGROUND_LOCATION" in declared)
        assertFalse("Legacy BLUETOOTH permission must be omitted for minSdk 31+", "android.permission.BLUETOOTH" in declared)
        assertFalse("Legacy BLUETOOTH_ADMIN permission must be omitted for minSdk 31+", "android.permission.BLUETOOTH_ADMIN" in declared)

        assertEquals(
            setOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"),
            declared.keys,
        )
        assertEquals(
            "neverForLocation",
            declared["android.permission.BLUETOOTH_SCAN"],
        )
    }

    @Test
    fun `manifest disables backup and exports only MainActivity`() {
        val root = parseManifest()
        val app = root.getElementsByTagName("application").item(0) as Element
        assertEquals("false", app.getAttributeNS(androidNs, "allowBackup"))

        for (tag in listOf("activity", "service", "receiver", "provider")) {
            val nodes = app.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                val name = el.getAttributeNS(androidNs, "name")
                val exported = el.getAttributeNS(androidNs, "exported")
                if (tag == "activity" && name == ".MainActivity") {
                    assertEquals("true", exported)
                } else {
                    assertEquals("Component $tag:$name must not be exported", "false", exported)
                }
            }
        }
    }
}
