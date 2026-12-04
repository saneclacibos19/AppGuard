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

/**
 * Receives audit batches from hooked processes as an explicit broadcast.
 *
 * The sender is authenticated by the framework: [getSentFromUid] is the uid that actually sent the
 * broadcast, so an event is stored only if its package belongs to that uid and that package has an
 * enabled policy. This authenticates the UID, not the contents of events reported by that UID.
 *
 * The sender's uid and the configuration are checked before the payload is decoded, and the database
 * write runs on a worker thread, because `onReceive` runs on the app's main thread.
 */
class AuditReceiver : BroadcastReceiver() {

    private class Budget(var windowStart: Long, var used: Int)

    override fun onReceive(context: Context, intent: Intent?) {
        val uid = sentFromUid
        val app = context.applicationContext as? AppGuardApp ?: return
        val config = app.policies.state.value
        if (uid < 0) return
        val ownPackages = context.packageManager.getPackagesForUid(uid)?.toSet().orEmpty()
        if (ownPackages.none { config.policies[it]?.enabled == true }) return
        val raw = intent?.getStringExtra(AuditClient.EXTRA_EVENTS) ?: return
        if (raw.isEmpty() || raw.length > AuditCodec.MAX_PAYLOAD_CHARS || !consumeBudget(uid, 1)) {
            dropped.incrementAndGet()
            return
        }
        val pending = goAsync()
        val queued = try {
            worker.execute {
                try {
                    val current = app.policies.state.value
                    val accepted = accept(AuditCodec.decodeBatch(raw), ownPackages) {
                        current.policies[it]?.enabled == true
                    }
                    if (accepted.isEmpty() || !consumeBudget(uid, accepted.size - 1)) {
                        dropped.incrementAndGet()
                        return@execute
                    }
                    app.audit.insert(accepted, current.global)
                    if (current.global.notifyRestricted) NotificationHelper.notifyRestricted(context, accepted)
                    Log.i(TAG, "stored uid=$uid accepted=${accepted.size}")
                } catch (t: Throwable) {
                    Log.w(TAG, "storing audit events from uid $uid failed", t)
                } finally {
                    pending.finish()
                }
            }
            true
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            false
        }
        if (!queued) {
            dropped.incrementAndGet()
            pending.finish()
        }
    }

    private fun consumeBudget(uid: Int, n: Int): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        val b = BUDGETS.getOrPut(uid) { Budget(now, 0) }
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

        /** How many batches may wait for the store. Full queue = dropped batches, counted below. */
        const val MAX_QUEUED_BATCHES = 8

        /** Shared across receiver instances: the budget is per process, not per broadcast. */
        val BUDGETS = ConcurrentHashMap<Int, Budget>()

        val dropped = java.util.concurrent.atomic.AtomicInteger()

        val worker = java.util.concurrent.ThreadPoolExecutor(
            1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
            java.util.concurrent.ArrayBlockingQueue(MAX_QUEUED_BATCHES),
            { r -> Thread(r, "AppGuard-audit-store").apply { isDaemon = true } },
            java.util.concurrent.ThreadPoolExecutor.AbortPolicy(),
        )
    }
}

/** Keeps only events the sending uid may report: its own packages, with an enabled policy. */
internal fun accept(events: List<AuditEvent>, ownPackages: Set<String>, isEnabled: (String) -> Boolean): List<AuditEvent> =
    events.filter { it.packageName in ownPackages && isEnabled(it.packageName) }
