package io.github.imkamaran.appguard.audit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.imkamaran.appguard.AppGuardApp

/**
 * Package changes change UIDs and chains: a reinstalled app keeps its policy but gets a new UID, so
 * the firewall rules of the previous UID have to be removed and new ones installed. The
 * configuration itself did not change, so the configuration stream alone would never reconcile.
 */
class PackageChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? AppGuardApp ?: return
        app.vpnBlocks.refreshNow()
    }
}
