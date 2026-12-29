package com.zvpn.app.core

import com.zvpn.app.vpn.ProbePolicy
import com.zvpn.app.vpn.Reachability
import org.junit.Assert.*
import org.junit.Test

class ConnectionRegressionTest {
    private val key = "A".repeat(43) + "="
    private val config = """
        [Interface]
        Address = 10.0.0.2/32
        PrivateKey = $key
        [Peer]
        PublicKey = $key
        Endpoint = example.org:51820
        AllowedIPs = 0.0.0.0/0
    """.trimIndent()

    @Test fun rejectsMultiplePeers() {
        val result = WireGuardParser.parse(config + "\n[pEeR] # second\nEndpoint = another.example:1")
        assertTrue(result.exceptionOrNull()?.message?.contains("[Peer]") == true)
    }

    @Test fun omittedKeepaliveDefaultsTo25() {
        assertEquals(25, WireGuardParser.parse(config).getOrThrow().persistentKeepalive)
    }

    @Test fun explicitZeroDisablesKeepalive() {
        assertEquals(0, WireGuardParser.parse(config + "\nPersistentKeepalive = 0").getOrThrow().persistentKeepalive)
    }

    @Test fun rejectsInvalidKeepalive() {
        for (value in listOf("-1", "65536", "bad")) {
            assertTrue(WireGuardParser.parse(config + "\nPersistentKeepalive = $value").isFailure)
        }
    }

    @Test fun onlyExpectedNoContentResponsePasses() {
        assertTrue(LatencyTester.validProbe(204))
        for (code in listOf(200, 301, 302, 307, 403, 500)) assertFalse(LatencyTester.validProbe(code))
    }

    @Test fun oneResetPerOutageThenBackOff() {
        val policy = ProbePolicy()
        assertEquals(Reachability.FAILED, policy.record(false))
        assertFalse(policy.shouldReset)
        assertEquals(5000L, policy.delayMs)
        policy.record(false)
        assertTrue(policy.shouldReset)
        repeat(10) {
            policy.record(false)
            assertFalse(policy.shouldReset)
            assertEquals(120000L, policy.delayMs)
        }
    }

    @Test fun successfulProbeRearmsRecovery() {
        val policy = ProbePolicy()
        repeat(3) { policy.record(false) }
        assertEquals(Reachability.ONLINE, policy.record(true))
        assertFalse(policy.shouldReset)
        assertEquals(300000L, policy.delayMs)
        repeat(2) { policy.record(false) }
        assertTrue(policy.shouldReset)
    }
}
