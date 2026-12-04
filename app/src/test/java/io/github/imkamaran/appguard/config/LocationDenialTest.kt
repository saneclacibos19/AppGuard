package io.github.imkamaran.appguard.config

import io.github.imkamaran.appguard.policy.AppPolicy
import io.github.imkamaran.appguard.policy.ConfigState
import io.github.imkamaran.appguard.policy.ContactsPolicy
import io.github.imkamaran.appguard.policy.GlobalSettings
import io.github.imkamaran.appguard.policy.LocationPolicy
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.PolicySchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationDenialTest {
    private val active = AppPolicy(
        packageName = "org.example.app",
        enabled = true,
        location = LocationPolicy(mode = Mode.RESTRICT, systemDenial = true),
        contacts = ContactsPolicy(mode = Mode.RESTRICT, systemDenial = true),
        mediaSystemDenial = true,
    )

    private fun permissions(policy: AppPolicy, master: Boolean = true): List<String> = desiredPermissions(
        ConfigState(global = GlobalSettings(masterEnabled = master), policies = mapOf(policy.packageName to policy)),
        policy.packageName,
    ).map { it.removePrefix("android.permission.") }

    @Test fun onlyExplicitlyEnabledGroupsAreRevoked() {
        val all = permissions(active)
        assertEquals(13, all.size)
        assertTrue(all.containsAll(listOf("ACCESS_BACKGROUND_LOCATION", "READ_CONTACTS", "READ_MEDIA_VISUAL_USER_SELECTED", "READ_EXTERNAL_STORAGE")))
        assertEquals(listOf("READ_CONTACTS", "WRITE_CONTACTS", "GET_ACCOUNTS"), permissions(active.copy(
            location = active.location.copy(mode = Mode.SIMULATE), mediaSystemDenial = false,
        )))
        assertFalse("READ_CONTACTS" in permissions(active.copy(contacts = active.contacts.copy(mode = Mode.ALLOW))))
    }

    @Test fun disabledUnsetInvalidAndProtectedPoliciesCauseNoRevokes() {
        assertTrue(permissions(AppPolicy(active.packageName, enabled = true)).isEmpty())
        assertTrue(permissions(active.copy(enabled = false)).isEmpty())
        assertTrue(permissions(active, master = false).isEmpty())
        assertTrue(permissions(active.copy(packageName = "com.google.android.gms")).isEmpty())
        assertTrue(permissions(active.copy(packageName = PolicySchema.MODULE_PACKAGE)).isEmpty())
        assertTrue(permissions(active.copy(packageName = "bad;command")).isEmpty())
    }

    @Test fun uidMatchingExcludesOtherProfilesButKeepsSharedOwners() {
        val listing = """
            package:org.example.app uid:1010123
            package:org.example.peer uid:1010123
            package:org.example.otherprofile uid:10123
            invalid:org.example.fake uid:1010123
        """.trimIndent()
        assertEquals(setOf("org.example.app", "org.example.peer"), uidPackages(listing, 1010123))
        assertEquals(setOf("org.example.otherprofile"), uidPackages(listing, 10123))
        assertTrue(uidPackages(listing, 1012).isEmpty())
    }
}
