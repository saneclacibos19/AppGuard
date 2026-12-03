package io.github.imkamaran.appguard.hook

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The visibility rule behind the empty profile and the VPN client hiding. */
class PackageVisibilityTest {

    private val self = "com.example.target"
    private val system = ApplicationInfo.FLAG_SYSTEM
    private val updatedSystem = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP

    @Test
    fun withoutTheEmptyProfileEveryPackageStaysVisible() {
        assertTrue(VpnClientHidingHooks.keepVisible("com.example.other", 0, self, emptyProfile = false))
    }

    @Test
    fun theEmptyProfileHidesThirdPartyPackages() {
        assertFalse(VpnClientHidingHooks.keepVisible("com.example.other", 0, self, emptyProfile = true))
    }

    @Test
    fun theEmptyProfileKeepsSystemPackages() {
        assertTrue(VpnClientHidingHooks.keepVisible("com.android.documentsui", system, self, emptyProfile = true))
        assertTrue(VpnClientHidingHooks.keepVisible("com.android.chrome", updatedSystem, self, emptyProfile = true))
    }

    @Test
    fun theAppAlwaysSeesItself() {
        assertTrue(VpnClientHidingHooks.keepVisible(self, 0, self, emptyProfile = true))
    }

    @Test
    fun nullPackageNamesAreNeverHidden() {
        assertTrue(VpnClientHidingHooks.keepVisible(null, 0, self, emptyProfile = true))
    }

    @Test
    fun aThirdPartyAppFakedAsSystemStillFollowsItsOwnFlags() {
        // flags are what the platform reports; this pins that the rule reads them and not the name.
        assertTrue(VpnClientHidingHooks.keepVisible("io.github.imkamaran.appguard.preview", system, self, true))
    }
}
