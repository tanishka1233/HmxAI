package com.hmx.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Guarding the network security configuration: The self-built services on the enterprise intranet are directly connected by these two statements (plain text http + user-installed CA),
 * Deleting any one will degenerate into "encrypted endpoints that only trust the system certificate", and the #361 scenario cannot be reconnected.
 */
class NetworkSecurityConfigTest {

    private fun baseConfig(): Element {
        val file = File("src/main/res/xml/network_security_config.xml")
        assertTrue("network security config not found from ${File(".").absolutePath}", file.exists())
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val configs = doc.getElementsByTagName("base-config")
        assertEquals("expected exactly one base-config", 1, configs.length)
        return configs.item(0) as Element
    }

    /** Most of the model services users run on their local machine or local area network are only http. If this is deleted, they will not be able to connect at all. */
    @Test
    fun cleartextStaysPermitted() {
        assertEquals("true", baseConfig().getAttribute("cleartextTrafficPermitted"))
    }

    /**
     * The self-built endpoints (category GPUStack/vLLM issued within the company by CA all rely on the user CA This article: After explicitly declaring the anchor point, the system defaults
     * User certificates are no longer accepted. Ordinary users without root cannot install into the system trust zone. Installation CA requires the user to actively operate in the system settings.
     */
    @Test
    fun trustAnchorsIncludeUserInstalledCertificates() {
        val anchors = baseConfig().getElementsByTagName("certificates")
        val sources = (0 until anchors.length).map { (anchors.item(it) as Element).getAttribute("src") }
        assertEquals(setOf("system", "user"), sources.toSet())
    }
}
