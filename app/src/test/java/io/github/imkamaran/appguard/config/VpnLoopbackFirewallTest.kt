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

    @Test(expected = IllegalArgumentException::class)
    fun endpointRejectsNonLoopbackAddresses() {
        LoopbackEndpoint("10.0.0.1", 80)
    }
}
