package io.github.imkamaran.appguard.audit

import io.github.imkamaran.appguard.policy.AuditAction
import io.github.imkamaran.appguard.policy.AuditEvent
import io.github.imkamaran.appguard.policy.Category
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.Outcome
import org.junit.Assert.assertEquals
import org.junit.Test

/** The uid check and the policy check are the whole protection of the broadcast audit channel. */
class AuditAcceptTest {

    private fun event(pkg: String) = AuditEvent(
        timestamp = 0L,
        packageName = pkg,
        pid = 1,
        category = Category.VPN_VISIBILITY,
        api = "NetworkCapabilities.hasTransport",
        policy = Mode.RESTRICT,
        action = AuditAction.RESTRICTED,
        outcome = Outcome.SUCCEEDED,
    )

    @Test
    fun dropsEventsForPackagesTheSenderDoesNotOwn() {
        val accepted = accept(listOf(event("com.example.bank")), setOf("io.github.imkamaran.agprobe")) { true }
        assertEquals(emptyList<AuditEvent>(), accepted)
    }

    @Test
    fun dropsEventsForAnOwnedPackageWithoutAnEnabledPolicy() {
        val accepted = accept(listOf(event("io.github.imkamaran.agprobe")), setOf("io.github.imkamaran.agprobe")) { false }
        assertEquals(emptyList<AuditEvent>(), accepted)
    }

    @Test
    fun keepsOwnEventsOfAPackageWithAnEnabledPolicy() {
        val own = event("io.github.imkamaran.agprobe")
        val accepted = accept(listOf(own), setOf("io.github.imkamaran.agprobe")) { true }
        assertEquals(listOf(own), accepted)
    }

    @Test
    fun aMixedBatchKeepsOnlyTheAllowedEvents() {
        val own = event("io.github.imkamaran.agprobe")
        val foreign = event("com.example.bank")
        val disabled = event("io.github.imkamaran.agprobe.control")
        val accepted = accept(
            listOf(foreign, own, disabled),
            setOf("io.github.imkamaran.agprobe", "io.github.imkamaran.agprobe.control"),
        ) { it == "io.github.imkamaran.agprobe" }
        assertEquals(listOf(own), accepted)
    }
}
