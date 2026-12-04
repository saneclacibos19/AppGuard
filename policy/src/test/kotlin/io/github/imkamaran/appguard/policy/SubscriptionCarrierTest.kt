package io.github.imkamaran.appguard.policy

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class SubscriptionCarrierTest {
    private val custom = SubscriptionCarrier("Example", "26201", "de")

    @Test fun oldPoliciesStillUseTheStandardPreset() {
        val policy = PolicySchema.json.decodeFromString<TelephonyPolicy>("""{"mode":"SIMULATE"}""")
        val effective = resolve(policy)
        assertEquals(CarrierProfiles.byId(CarrierProfiles.DEFAULT_ID), effective.carrierForSubscription(null))
    }

    @Test fun overridesStayBoundToTheMatchingSubscription() {
        val policy = TelephonyPolicy(Mode.SIMULATE, subscriptionCarriers = mapOf(12 to custom, 23 to custom.copy(name = "Second")))
        val copy = PolicySchema.json.decodeFromString<TelephonyPolicy>(PolicySchema.json.encodeToString(policy))
        val effective = resolve(copy)
        assertEquals("Example", effective.carrierForSubscription(12)?.name)
        assertEquals("Second", effective.carrierForSubscription(23)?.name)
        assertEquals(effective.carrier, effective.carrierForSubscription(33))
        assertNull(effective.carrierForSubscription(null))
        assertNull(effective.carrierForSubscription(Int.MAX_VALUE))
    }

    @Test fun invalidOverrideDoesNotLeakAnotherCarrier() {
        val bad = custom.copy(mccMnc = "２６２０１")
        assertNull(bad.profile())
        assertNull(resolve(TelephonyPolicy(Mode.SIMULATE, subscriptionCarriers = mapOf(12 to bad))).carrierForSubscription(12))
    }

    private fun resolve(policy: TelephonyPolicy): EffectivePolicy {
        val pkg = "com.example.test"
        return PolicyResolver.resolve(pkg, AppPolicy(pkg, enabled = true, telephony = policy), GlobalSettings())!!.effective
    }
}
