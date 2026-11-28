package org.kaijinlab.gadgetfs

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class ForegroundServiceManifestTest {
    @Test fun ongoingUsbSessionsUseTheDeclaredSpecialUseService() {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val document = factory.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val namespace = "http://schemas.android.com/apk/res/android"
        val permissions = document.getElementsByTagName("uses-permission")
        val names = (0 until permissions.length).map {
            (permissions.item(it) as Element).getAttributeNS(namespace, "name")
        }
        assertTrue("android.permission.FOREGROUND_SERVICE" in names)
        assertTrue("android.permission.FOREGROUND_SERVICE_SPECIAL_USE" in names)
        assertFalse("android.permission.FOREGROUND_SERVICE_DATA_SYNC" in names)
        val services = document.getElementsByTagName("service")
        val service = (0 until services.length).map { services.item(it) as Element }
            .single { it.getAttributeNS(namespace, "name") == ".GadgetForegroundService" }
        assertEquals("specialUse", service.getAttributeNS(namespace, "foregroundServiceType"))
        assertEquals("false", service.getAttributeNS(namespace, "exported"))
        val property = service.getElementsByTagName("property").item(0) as Element
        assertEquals("android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE",
            property.getAttributeNS(namespace, "name"))
        assertTrue(property.getAttributeNS(namespace, "value").isNotBlank())
    }
}
