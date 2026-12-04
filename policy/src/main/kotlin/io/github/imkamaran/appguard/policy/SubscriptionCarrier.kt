package io.github.imkamaran.appguard.policy

import kotlinx.serialization.Serializable

/** Public carrier fields only. Never store subscriber or SIM-card identifiers here. */
@Serializable
data class SubscriptionCarrier(val name: String, val mccMnc: String, val countryIso: String) {
    fun profile(): CarrierProfile? = CarrierProfile("custom", name, mccMnc, name, countryIso)
        .takeIf { name.length in 1..64 && name.isNotBlank() && name.none(Char::isISOControl) && mccMnc.all { ch -> ch in '0'..'9' } && it.isWellFormed() }
}
