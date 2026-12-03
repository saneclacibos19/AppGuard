package io.github.imkamaran.appguard.audit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.imkamaran.appguard.AppGuardApp
import io.github.imkamaran.appguard.hook.AuditClient
import io.github.imkamaran.appguard.policy.AuditCodec
import io.github.imkamaran.appguard.policy.AuditEvent
import io.github.imkamaran.appguard.service.NotificationHelper
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Receives audit batches from hooked processes as an explicit broadcast.
 *
 * The sender is authenticated by the framework: [getSentFromUid] is the uid that actually sent the
 * broadcast, so an event is stored only if its package belongs to that uid and that package has an
 * enabled policy. A broadcast, unlike a ContentProvider call, needs no URI grant, so hooked apps
 * never learn that AppGuard is installed.
 *
 * The sender's uid and the configuration are checked before the payload is decoded, and the database
 * write runs on a worker thread, because `onReceive` runs on the app's main thread.
 */
class AuditReceiver : BroadcastReceiver() {

    private class Budget(var windowStart: Long, var used: Int)

    private val budgets = ConcurrentHashMap<Int, Budget>()

    override fun onReceive(context: Context, intent: Intent?) {
        val uid = sentFromUid
        val app = context.applicationContext as? AppGuardApp ?: return
        val config = app.policies.state.value
        if (uid < 0) return
        val ownPackages = context.packageManager.getPackagesForUid(uid)?.toSet().orEmpty()
        if (ownPackages.isEmpty()) return
        val events = AuditCodec.decodeBatch(intent?.getStringExtra(AuditClient.EXTRA_EVENTS))
        val accepted = accept(events, ownPackages) { config.policies[it]?.enabled == true }
        if (accepted.isEmpty() || !consumeBudget(uid, accepted.size)) {
            Log.i(TAG, "dropped uid=$uid events=${events.size} own=$ownPackages")
            return
        }
        val pending = goAsync()
        worker.execute {
            try {
                app.audit.insert(accepted, config.global)
                if (config.global.notifyRestricted) NotificationHelper.notifyRestricted(context, accepted)
                Log.i(TAG, "stored uid=$uid accepted=${accepted.size} thread=${Thread.currentThread().name}")
            } catch (t: Throwable) {
                Log.w(TAG, "storing audit events from uid $uid failed", t)
            } finally {
                pending.finish()
            }
        }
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
        val worker = Executors.newSingleThreadExecutor { Thread(it, "AppGuard-audit-store").apply { isDaemon = true } }
    }
}

/** Keeps only events the sending uid may report: its own packages, with an enabled policy. */
internal fun accept(events: List<AuditEvent>, ownPackages: Set<String>, isEnabled: (String) -> Boolean): List<AuditEvent> =
    events.filter { it.packageName in ownPackages && isEnabled(it.packageName) }
