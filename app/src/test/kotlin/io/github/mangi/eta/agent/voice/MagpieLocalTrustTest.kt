package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.voice.audio.MagpieLocalTrust
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MagpieLocalTrustTest {
    @Test
    fun `loopback hostnames are matched strictly`() {
        assertTrue(MagpieLocalTrust.isLoopbackHostname("127.0.0.1"))
        assertTrue(MagpieLocalTrust.isLoopbackHostname("localhost"))
        assertTrue(MagpieLocalTrust.isLoopbackHostname("::1"))
        assertFalse(MagpieLocalTrust.isLoopbackHostname("192.168.0.173"))
        assertFalse(MagpieLocalTrust.isLoopbackHostname("evil.example.com"))
    }
}
