package io.github.imkamaran.appguard

import android.app.Application
import io.github.imkamaran.appguard.apps.InstalledAppsRepository
import io.github.imkamaran.appguard.audit.AuditRepository
import io.github.imkamaran.appguard.config.PolicyRepository
import io.github.imkamaran.appguard.config.LocationDenial
import io.github.imkamaran.appguard.config.VpnBlockCoordinator
import io.github.imkamaran.appguard.service.NotificationHelper

class AppGuardApp : Application() {
    // Lazy: AuditReceiver can be invoked before onCreate() finishes.
    val policies: PolicyRepository by lazy { PolicyRepository(this) }
    val audit: AuditRepository by lazy { AuditRepository(this) }
    val apps: InstalledAppsRepository by lazy { InstalledAppsRepository(this) }
    val vpnBlocks: VpnBlockCoordinator by lazy { VpnBlockCoordinator(this, policies) }
    val locationDenial: LocationDenial by lazy { LocationDenial(this, policies) }

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createChannel(this)
        policies.republish()
        vpnBlocks.start()
        locationDenial.start()
        // A reinstall keeps the policy but changes the UID; reconcile once at start as well, since
        // the package-change broadcast is not delivered to a manifest receiver on modern Android.
        vpnBlocks.refreshNow()
    }
}
