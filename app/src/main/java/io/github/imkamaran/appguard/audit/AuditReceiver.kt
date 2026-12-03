package io.github.imkamaran.appguard.audit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import io.github.imkamaran.appguard.AppGuardApp
import io.github.imkamaran.appguard.hook.AuditClient
import io.github.imkamaran.appguard.policy.AuditCodec
import io.github.imkamaran.appguard.service.NotificationHelper
import java.util.concurrent.ConcurrentHashMap

/**
 * Receives audit batches from hooked processes as an explicit broadcast.
 *
 * The sender is authenticated by the framework: [getSentFromUid] (API 34+) is the uid that actually
 * sent the broadcast, so an event is stored only if its package belongs to that uid and that package
 * currently has an enabled policy. A broadcast, unlike a ContentProvider call, needs no URI grant,
 * so hooked apps never learn that AppGuard is installed. Hooked processes older than API 34 cannot
 * be authenticated and their events are dropped.
 */
class AuditReceiver : BroadcastReceiver() {

    private class Budget(var windowStart: Long, var used: Int)

    private val budgets = ConcurrentHashMap<Int, Budget>()

    override fun onReceive(context: Context, intent: Intent?) {
        val uid = if (Build.VERSION.SDK_INT >= 34) sentFromUid else -1
        val events = AuditCodec.decodeBatch(intent?.getStringExtra(AuditClient.EXTRA_EVENTS))
        val app = context.applicationContext as? AppGuardApp
        val ownPackages = if (uid >= 0) context.packageManager.getPackagesForUid(uid)?.toSet().orEmpty() else emptySet()
        val config = app?.policies?.state?.value
        val accepted = if (config != null) {
            events.filter { it.packageName in ownPackages && config.policies[it.packageName]?.enabled == true }
        } else {
            emptyList()
        }
        Log.i(TAG, "batch uid=$uid events=${events.size} own=$ownPackages accepted=${accepted.size}")
        if (uid < 0 || app == null || config == null) return
        if (accepted.isEmpty() || !consumeBudget(uid, accepted.size)) return

        app.audit.insert(accepted, config.global)
        if (config.global.notifyRestricted) NotificationHelper.notifyRestricted(context, accepted)
    }

    private fun consumeBudget(uid: Int, n: Int): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        val b = budgets.getOrPut(uid) { Budget(now, 0) }
        synchronized(b) {
            if (now - b.windowStart > 60_000) {
                b.windowStart = now
                b.used = 0
            }
            if (b.used + n > MAX_EVENTS_PER_MINUTE) return false
            b.used += n
            return true
        }
    }

    private companion object {
        const val TAG = "AppGuardAudit"
        const val MAX_EVENTS_PER_MINUTE = 600
    }
}
