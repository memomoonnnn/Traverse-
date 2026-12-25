package org.fossify.gallery

import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Element

class StartupManifestTest {
    @Test fun appRequestsItsOwnSignaturePermissionForPrivateReceivers() {
        val config = Properties()
        checkNotNull(javaClass.getResourceAsStream("/com/android/tools/test_config.properties")).use { config.load(it) }
        val manifest = File(config.getProperty("android_merged_manifest"))
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifest).documentElement
        val permission = "${root.getAttribute("package")}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        fun matching(tag: String): Element? {
            val nodes = root.getElementsByTagName(tag)
            return (0 until nodes.length).map { nodes.item(it) as Element }
                .firstOrNull { it.getAttribute("android:name") == permission }
        }
        assertEquals("signature", matching("permission")?.getAttribute("android:protectionLevel"))
        // ContextCompat checks the grant before registering the screen receiver on API 26–32.
        assertNotNull("Missing uses-permission for $permission", matching("uses-permission"))
    }
}
