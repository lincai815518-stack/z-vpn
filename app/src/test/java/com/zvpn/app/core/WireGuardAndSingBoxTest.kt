package com.zvpn.app.core

import com.zvpn.app.data.NodeStorageCodec
import com.zvpn.app.model.NodeProtocol
import com.zvpn.app.model.ProxyMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64

class WireGuardAndSingBoxTest {

    private val sampleIpv4Conf = """
        # Name: 日本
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

    private val geositePath: String
        get() = File("src/main/assets/rules/geosite-cn.srs").absolutePath

    private val geoipPath: String
        get() = File("src/main/assets/rules/geoip-cn.srs").absolutePath

    @Test
    fun parseStandardWireGuardConf() {
        val result = WireGuardParser.parse(sampleIpv4Conf)
        assertTrue(result.isSuccess)
        val cfg = result.getOrThrow()
        assertEquals("日本", cfg.suggestedName)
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
    fun legacySingleNodeMigratesLosslesslyToMultiNodeStorage() {
        val migrated = NodeStorageCodec.migrateLegacySingleNode(
            legacyName = "日本",
            legacyRawConf = sampleIpv4Conf,
        )
        assertNotNull(migrated)
        assertEquals("日本", migrated!!.name)
        assertEquals(NodeProtocol.WIREGUARD, migrated.protocol)
        assertEquals("203.0.113.10", migrated.serverHost)
        assertEquals(51820, migrated.serverPort)
        assertEquals(sampleIpv4Conf.trim(), migrated.rawContent)

        val encoded = NodeStorageCodec.encodeNodes(listOf(migrated))
        val decoded = NodeStorageCodec.decodeNodes(encoded)
        assertEquals(1, decoded.size)
        assertEquals(migrated.id, decoded[0].id)
        assertEquals("日本", decoded[0].name)
        assertEquals(sampleIpv4Conf.trim(), decoded[0].rawContent)
    }

    @Test
    fun smartModeConfigPreservesIntranetBeforePrivateLanAndSplitsDns() {
        val cfg = WireGuardParser.parse(sampleIpv4Conf).getOrThrow()

        val jsonStr = SingBoxConfigBuilder.build(cfg, ProxyMode.SMART, geositePath, geoipPath)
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

        // Verify route rule ordering: VPS direct -> 10.66.66.0/24 proxy-out -> ip_is_private direct -> CN rule_set direct
        val route = root.getJSONObject("route")
        assertEquals(SingBoxConfigBuilder.TAG_PROXY, route.getString("final"))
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
                if (cidr == "10.66.66.0/24" && r.optString("outbound") == SingBoxConfigBuilder.TAG_PROXY) idxIntranet = i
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

        validateWithSingBoxBinaryIfPresent(jsonStr)
    }

    @Test
    fun globalModeConfigRoutesAllNonLanThroughWireGuard() {
        val cfg = WireGuardParser.parse(sampleDualStackDomainConf).getOrThrow()
        assertTrue(cfg.hasIpv6Address)

        val jsonStr = SingBoxConfigBuilder.build(cfg, ProxyMode.GLOBAL, geositePath, geoipPath)
        val root = JSONObject(jsonStr)

        val dns = root.getJSONObject("dns")
        assertEquals("prefer_ipv4", dns.getString("strategy"))
        val dnsRules = dns.getJSONArray("rules")
        assertEquals("wg.example.com", dnsRules.getJSONObject(0).getJSONArray("domain").getString(0))
        assertEquals("dns-local", dnsRules.getJSONObject(0).getString("server"))

        val route = root.getJSONObject("route")
        assertFalse(route.has("rule_set"))
        assertEquals(SingBoxConfigBuilder.TAG_PROXY, route.getString("final"))

        validateWithSingBoxBinaryIfPresent(jsonStr)
    }

    @Test
    fun parseAndValidateVlessRealityLink() {
        val uri = "vless://11111111-2222-3333-4444-555555555555@jp.example.com:443" +
            "?encryption=none&flow=xtls-rprx-vision&security=reality" +
            "&sni=www.microsoft.com&fp=chrome&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&sid=1234abcd" +
            "&type=tcp#%E6%97%A5%E6%9C%AC%20VLESS"
        val parsed = ProxyLinkParser.parse(uri).getOrThrow()
        assertEquals(NodeProtocol.VLESS, parsed.protocol)
        assertEquals("日本 VLESS", parsed.suggestedName)
        assertEquals("jp.example.com", parsed.serverHost)
        assertEquals(443, parsed.serverPort)

        val configJson = SingBoxConfigBuilder.build(parsed, ProxyMode.SMART, geositePath, geoipPath)
        validateWithSingBoxBinaryIfPresent(configJson)
    }

    @Test
    fun parseAndValidateTrojanWsLink() {
        val uri = "trojan://my-secret-pass@sg.example.com:443?security=tls&sni=sg.example.com&type=ws&path=%2Fws&host=sg.example.com#%E6%96%B0%E5%8A%A0%E5%9D%A1%20Trojan"
        val parsed = ProxyLinkParser.parse(uri).getOrThrow()
        assertEquals(NodeProtocol.TROJAN, parsed.protocol)
        assertEquals("新加坡 Trojan", parsed.suggestedName)

        val configJson = SingBoxConfigBuilder.build(parsed, ProxyMode.SMART, geositePath, geoipPath)
        validateWithSingBoxBinaryIfPresent(configJson)
    }

    @Test
    fun parseAndValidateShadowsocksSip002AndLegacyLinks() {
        val sip002Creds = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("aes-256-gcm:ss-pass-123".toByteArray(StandardCharsets.UTF_8))
        val sip002Uri = "ss://$sip002Creds@198.51.100.2:8388#%E9%A6%99%E6%B8%AFSS"
        val parsedSip = ProxyLinkParser.parse(sip002Uri).getOrThrow()
        assertEquals(NodeProtocol.SHADOWSOCKS, parsedSip.protocol)
        assertEquals("香港SS", parsedSip.suggestedName)
        validateWithSingBoxBinaryIfPresent(
            SingBoxConfigBuilder.build(parsedSip, ProxyMode.SMART, geositePath, geoipPath),
        )

        val legacyBody = Base64.getEncoder()
            .encodeToString("chacha20-ietf-poly1305:legacy-pass@198.51.100.3:9000".toByteArray(StandardCharsets.UTF_8))
        val legacyUri = "ss://$legacyBody#LegacySS"
        val parsedLegacy = ProxyLinkParser.parse(legacyUri).getOrThrow()
        assertEquals("198.51.100.3", parsedLegacy.serverHost)
        assertEquals(9000, parsedLegacy.serverPort)
        validateWithSingBoxBinaryIfPresent(
            SingBoxConfigBuilder.build(parsedLegacy, ProxyMode.GLOBAL, geositePath, geoipPath),
        )
    }

    @Test
    fun parseAndValidateHysteria2Link() {
        val uri = "hy2://hy2-auth-secret@us.example.com:8443?sni=us.example.com&obfs=salamander&obfs-password=obfs123&insecure=0#%E7%BE%8E%E5%9B%BD%20Hy2"
        val parsed = ProxyLinkParser.parse(uri).getOrThrow()
        assertEquals(NodeProtocol.HYSTERIA2, parsed.protocol)
        assertEquals("美国 Hy2", parsed.suggestedName)
        assertEquals("us.example.com", parsed.serverHost)
        assertEquals(8443, parsed.serverPort)

        val configJson = SingBoxConfigBuilder.build(parsed, ProxyMode.SMART, geositePath, geoipPath)
        validateWithSingBoxBinaryIfPresent(configJson)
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
