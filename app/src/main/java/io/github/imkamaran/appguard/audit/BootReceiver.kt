package io.github.imkamaran.appguard.audit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.imkamaran.appguard.AppGuardApp

/** Restores state that does not survive a reboot: published configuration and firewall rules. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as? AppGuardApp ?: return
        app.policies.republish()
        app.vpnBlocks.start()
    }
}
