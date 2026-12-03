package io.github.imkamaran.appguard.config

import org.junit.Assert.assertEquals
import org.junit.Test

class VpnLoopbackFirewallTest {
    @Test
    fun parserKeepsLoopbackListenersOfTheRequestedUid() {
        val output = """
            State Recv-Q Send-Q Local Address:Port Peer Address:Port
            LISTEN 0 128 127.0.0.1:10808 0.0.0.0:* users:(("lity:XRayDaemon",pid=31383,fd=159)) uid:10323
            LISTEN 0 128 [::1]:10085 [::]:* users:(("lity:XRayDaemon",pid=31383,fd=158)) uid:10323
            LISTEN 0 128 192.168.0.47:5555 0.0.0.0:* uid:10323
            LISTEN 0 128 127.0.0.1:9999 0.0.0.0:* uid:10400
        """.trimIndent()
        assertEquals(
            setOf(LoopbackEndpoint("127.0.0.1", 10808), LoopbackEndpoint("::1", 10085)),
            VpnLoopbackFirewall.parseListeners(output, 10323),
        )
    }

    /** WireGuard and Amnezia tunnels listen on UDP and usually bind every address, not loopback only. */
    @Test
    fun parserMapsUdpAndWildcardListenersToLoopback() {
        val output = """
            State Recv-Q Send-Q Local Address:Port Peer Address:Port
            UNCONN 0 0 0.0.0.0:56401 0.0.0.0:* uid:10292
            UNCONN 0 0 *:56401 *:* uid:10292
            UNCONN 0 0 *:53317 *:* uid:10400
        """.trimIndent()
        assertEquals(
            setOf(
                LoopbackEndpoint("127.0.0.1", 56401),
                LoopbackEndpoint("::1", 56401),
            ),
            VpnLoopbackFirewall.parseListeners(output, 10292),
        )
    }

    /** A Java socket bound to 127.0.0.1 is reported by ss as an IPv4-mapped IPv6 address. */
    @Test
    fun parserAcceptsIpv4MappedLoopback() {
        val output = """
            State Recv-Q Send-Q Local Address:Port Peer Address:Port
            UNCONN 0 0 [::ffff:127.0.0.1]:56401 *:* users:(("Thread-3",pid=22505,fd=44)) uid:10339
        """.trimIndent()
        assertEquals(
            setOf(LoopbackEndpoint("127.0.0.1", 56401)),
            VpnLoopbackFirewall.parseListeners(output, 10339),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun endpointRejectsNonLoopbackAddresses() {
        LoopbackEndpoint("10.0.0.1", 80)
    }
}
