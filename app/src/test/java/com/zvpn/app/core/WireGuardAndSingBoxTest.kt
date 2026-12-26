package com.zvpn.app.core

import com.zvpn.app.model.ProxyMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WireGuardAndSingBoxTest {

    private val sampleIpv4Conf = """
        # Name: 香港 VPS
        [Interface]
        PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
        Address = 10.66.66.2/32
        DNS = 1.1.1.1, 8.8.8.8
        MTU = 1380

        [Peer]
        PublicKey = BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=
        PresharedKey = CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC=
        Endpoint = 203.0.113.10:51820
        AllowedIPs = 0.0.0.0/0, ::/0
        PersistentKeepalive = 20
    """.trimIndent()

    private val sampleDualStackDomainConf = """
        [Interface]
        PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
        Address = 10.66.66.5/32, fd42:42:42::5/128
        DNS = 10.66.66.1

        [Peer]
        PublicKey = BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=
        Endpoint = wg.example.com:51820
        AllowedIPs = 0.0.0.0/0, ::/0
    """.trimIndent()

    @Test
    fun parseStandardWireGuardConf() {
        val result = WireGuardParser.parse(sampleIpv4Conf)
        assertTrue(result.isSuccess)
        val cfg = result.getOrThrow()
        assertEquals("香港 VPS", cfg.suggestedName)
        assertEquals("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", cfg.privateKey)
        assertEquals(listOf("10.66.66.2/32"), cfg.addresses)
        assertEquals(listOf("1.1.1.1", "8.8.8.8"), cfg.dnsServers)
        assertEquals(1380, cfg.mtu)
        assertEquals("BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=", cfg.publicKey)
        assertEquals("CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC=", cfg.presharedKey)
        assertEquals("203.0.113.10", cfg.endpointHost)
        assertEquals(51820, cfg.endpointPort)
        assertEquals(listOf("0.0.0.0/0", "::/0"), cfg.allowedIps)
        assertEquals(20, cfg.persistentKeepalive)
        assertFalse(cfg.hasIpv6Address)
    }

    @Test
    fun parseRejectsMissingRequiredFields() {
        val missingKey = """
            [Interface]
            Address = 10.66.66.2/32
            [Peer]
            PublicKey = BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=
            Endpoint = 1.2.3.4:51820
        """.trimIndent()
        assertTrue(WireGuardParser.parse(missingKey).isFailure)

        val badEndpoint = """
            [Interface]
            PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
            Address = 10.66.66.2/32
            [Peer]
            PublicKey = BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=
            Endpoint = not-a-valid-endpoint
        """.trimIndent()
        assertTrue(WireGuardParser.parse(badEndpoint).isFailure)
    }

    @Test
    fun smartModeConfigPreservesIntranetBeforePrivateLanAndSplitsDns() {
        val cfg = WireGuardParser.parse(sampleIpv4Conf).getOrThrow()
        val geosite = File("src/main/assets/rules/geosite-cn.srs").absolutePath
        val geoip = File("src/main/assets/rules/geoip-cn.srs").absolutePath

        val jsonStr = SingBoxConfigBuilder.build(cfg, ProxyMode.SMART, geosite, geoip)
        val root = JSONObject(jsonStr)

        // Verify DNS split routing
        val dns = root.getJSONObject("dns")
        assertEquals("dns-remote", dns.getString("final"))
        assertEquals("ipv4_only", dns.getString("strategy"))
        val dnsRules = dns.getJSONArray("rules")
        assertEquals("geosite-cn", dnsRules.getJSONObject(0).getString("rule_set"))
        assertEquals("dns-cn", dnsRules.getJSONObject(0).getString("server"))

        // Verify TUN route_exclude_address does NOT overlap 172.19.0.1/30 or 10.66.66.0/24
        val tun = root.getJSONArray("inbounds").getJSONObject(0)
        val excludes = tun.getJSONArray("route_exclude_address")
        val excludeList = (0 until excludes.length()).map { excludes.getString(it) }
        assertTrue(excludeList.contains("203.0.113.10/32"))
        assertTrue(excludeList.contains("192.168.0.0/16"))
        assertFalse(excludeList.contains("172.16.0.0/12"))
        assertFalse(excludeList.contains("10.0.0.0/8"))

        // Verify route rule ordering: VPS direct -> 10.66.66.0/24 wg-out -> ip_is_private direct -> CN rule_set direct
        val route = root.getJSONObject("route")
        assertEquals("wg-out", route.getString("final"))
        val rules = route.getJSONArray("rules")
        var idxVps = -1
        var idxIntranet = -1
        var idxPrivate = -1
        var idxCn = -1
        for (i in 0 until rules.length()) {
            val r = rules.getJSONObject(i)
            if (r.has("ip_cidr")) {
                val cidr = r.getJSONArray("ip_cidr").getString(0)
                if (cidr == "203.0.113.10/32" && r.optString("outbound") == "direct") idxVps = i
                if (cidr == "10.66.66.0/24" && r.optString("outbound") == "wg-out") idxIntranet = i
            }
            if (r.optBoolean("ip_is_private") && r.optString("outbound") == "direct") idxPrivate = i
            if (r.has("rule_set") && r.optString("outbound") == "direct") idxCn = i
        }
        assertTrue("VPS anti-loop rule missing", idxVps >= 0)
        assertTrue("10.66.66.0/24 rule missing", idxIntranet >= 0)
        assertTrue("ip_is_private rule missing", idxPrivate >= 0)
        assertTrue("CN rule_set missing", idxCn >= 0)
        assertTrue("10.66.66.0/24 MUST precede ip_is_private", idxIntranet < idxPrivate)
        assertTrue("ip_is_private MUST precede CN rule_set", idxPrivate < idxCn)

        // Validate against real sing-box v1.14.11 binary if available on build host
        validateWithSingBoxBinaryIfPresent(jsonStr)
    }

    @Test
    fun globalModeConfigRoutesAllNonLanThroughWireGuard() {
        val cfg = WireGuardParser.parse(sampleDualStackDomainConf).getOrThrow()
        assertTrue(cfg.hasIpv6Address)
        val geosite = File("src/main/assets/rules/geosite-cn.srs").absolutePath
        val geoip = File("src/main/assets/rules/geoip-cn.srs").absolutePath

        val jsonStr = SingBoxConfigBuilder.build(cfg, ProxyMode.GLOBAL, geosite, geoip)
        val root = JSONObject(jsonStr)

        val dns = root.getJSONObject("dns")
        assertEquals("prefer_ipv4", dns.getString("strategy"))
        val dnsRules = dns.getJSONArray("rules")
        assertEquals("wg.example.com", dnsRules.getJSONObject(0).getJSONArray("domain").getString(0))
        assertEquals("dns-local", dnsRules.getJSONObject(0).getString("server"))

        val route = root.getJSONObject("route")
        assertFalse(route.has("rule_set"))
        assertEquals("wg-out", route.getString("final"))

        validateWithSingBoxBinaryIfPresent(jsonStr)
    }

    private fun validateWithSingBoxBinaryIfPresent(configJson: String) {
        val binPath = System.getenv("SING_BOX_CHECK_BIN") ?: return
        val binFile = File(binPath)
        if (!binFile.exists()) return

        val tmp = File.createTempFile("z_singbox_check_", ".json")
        try {
            tmp.writeText(configJson)
            val proc = ProcessBuilder(binFile.absolutePath, "check", "-c", tmp.absolutePath)
                .redirectErrorStream(true)
                .start()
            val output = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            assertEquals("sing-box check failed: $output", 0, code)
            assertFalse("sing-box check emitted deprecation warning: $output", output.contains("deprecated", ignoreCase = true))
            assertNotNull(output)
        } finally {
            tmp.delete()
        }
    }
}
