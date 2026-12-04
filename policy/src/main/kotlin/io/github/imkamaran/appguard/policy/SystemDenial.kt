package io.github.imkamaran.appguard.policy

import kotlinx.serialization.Serializable

/**
 * The reversible "system denial" of location: the companion app withdraws ACCESS_FINE_LOCATION and
 * ACCESS_COARSE_LOCATION through the platform package manager, after writing down what it is about
 * to change. Nothing here runs in the target process and no hook is involved.
 *
 * The journal is the only source of truth for what this app may undo: a permission is granted back
 * only when this app recorded that it was granted before, and the app has not been updated or
 * reinstalled since. Anything else is a conflict that the user resolves in Settings.
 */
object SystemDenial {
    /** Fine first: the platform pairs the two, so both are recorded and re-read after every action. */
    val PERMISSIONS: List<String> = listOf(
        "android.permission.ACCESS_FINE_LOCATION",
        "android.permission.ACCESS_COARSE_LOCATION",
    )

    fun label(permission: String): String = permission.substringAfterLast('.').removePrefix("ACCESS_")

    /**
     * The Android user a uid belongs to: uid = userId * PER_USER_RANGE + appId. `Context.getUserId`
     * and `UserHandle.myUserId` are not in the public SDK, and this split is the documented one.
     */
    fun userId(uid: Int): Int = uid / PER_USER_RANGE

    private const val PER_USER_RANGE = 100_000

    private val GRANT_LINE = Regex("""^\s*(\S+): granted=(true|false)(?:, flags=\[([^\]]*)\])?\s*$""")

    /**
     * Reads the runtime grant of [permissions] from `dumpsys package <pkg>` output. Only the
     * "requested permissions" block carries `: granted=`, and one line per permission appears there
     * first, so the first match is the grant that matters.
     */
    fun parseGrants(dumpsys: String, permissions: List<String> = PERMISSIONS): Map<String, PermissionState> {
        val out = LinkedHashMap<String, PermissionState>()
        for (line in dumpsys.lineSequence()) {
            val m = GRANT_LINE.matchEntire(line) ?: continue
            val permission = m.groupValues[1]
            if (permission !in permissions || permission in out) continue
            out[permission] = PermissionState(permission, m.groupValues[2] == "true", m.groupValues[3])
        }
        return out
    }

    /** Flags that make a manual grant the user's decision, or one made by a device owner. */
    private val FIXED_FLAGS = listOf("USER_FIXED", "POLICY_FIXED")

    /**
     * What the denial would change. Nothing is revoked for a permission that is already denied or
     * that the platform or the user fixed; those are reported instead of silently skipped.
     */
    fun planDenial(current: Map<String, PermissionState>): DenialPlan {
        val revoke = mutableListOf<String>()
        val alreadyDenied = mutableListOf<String>()
        val skipped = mutableListOf<Pair<String, String>>()
        for (permission in PERMISSIONS) {
            val state = current[permission] ?: run {
                skipped += permission to "not reported by the platform"
                continue
            }
            if (!state.granted) {
                alreadyDenied += permission
                continue
            }
            val fixed = FIXED_FLAGS.firstOrNull { it in state.flags }
            if (fixed != null) skipped += permission to "$fixed by the user or the device policy"
            else revoke += permission
        }
        return DenialPlan(revoke, alreadyDenied, skipped)
    }

    /**
     * What can be undone. A permission that is granted again was not necessarily granted by this
     * app: without an unambiguous origin nothing is granted automatically.
     */
    fun planRestore(
        record: DenialRecord,
        current: Map<String, PermissionState>,
        versionCode: Long,
        lastUpdateTime: Long,
    ): RestorePlan {
        if (versionCode != record.versionCode || lastUpdateTime != record.lastUpdateTime) {
            return RestorePlan.Conflict("the app was updated or reinstalled after AppGuard changed the permissions")
        }
        val wasGranted = record.original.filter { it.granted }.map { it.permission }
        if (wasGranted.isEmpty()) return RestorePlan.Nothing("no location permission was granted before")
        val toGrant = wasGranted.filter { current[it]?.granted != true }
        if (toGrant.isEmpty()) return RestorePlan.Nothing("the permission is granted again already")
        // Only a permission this app would grant back counts: one that is still granted and only
        // fixed by the user is none of this app's business.
        val fixed = toGrant.firstOrNull { permission ->
            val flags = current[permission]?.flags ?: ""
            FIXED_FLAGS.any { it in flags }
        }
        if (fixed != null) return RestorePlan.Conflict("${label(fixed)} was fixed by the user or the device policy")
        val unknown = toGrant.filter { current[it] == null }
        if (unknown.isNotEmpty()) return RestorePlan.Conflict("the platform no longer reports ${unknown.joinToString { label(it) }}")
        return RestorePlan.Grant(toGrant)
    }
}

data class DenialPlan(
    /** Currently granted, will be withdrawn. */
    val revoke: List<String>,
    val alreadyDenied: List<String>,
    /** Permission to why it is left alone. */
    val skipped: List<Pair<String, String>>,
)

sealed interface RestorePlan {
    data class Grant(val permissions: List<String>) : RestorePlan
    data class Conflict(val reason: String) : RestorePlan
    data class Nothing(val reason: String) : RestorePlan
}

@Serializable
data class PermissionState(
    val permission: String,
    val granted: Boolean,
    /** As reported, e.g. `USER_SET|USER_SENSITIVE_WHEN_GRANTED`; never parsed into a bitmask. */
    val flags: String = "",
)

@Serializable
enum class DenialState {
    /** The journal was written, the platform actions have not been observed yet. */
    PENDING,
    APPLIED,
    /** Some of the intended permissions are still granted; the record is not a success. */
    PARTIAL,
    RESTORED,
    /** The installation changed or the user fixed a permission; only Settings can resolve it. */
    CONFLICT,
    UNKNOWN,
}

@Serializable
data class DenialRecord(
    val userId: Int = 0,
    val packageName: String = "",
    /** Install identity at the time of the change, to detect an update before granting anything back. */
    val versionCode: Long = 0,
    val lastUpdateTime: Long = 0,
    /** `AppPolicy.updatedAt` of the policy that requested the denial. */
    val policyUpdatedAt: Long = 0,
    val appliedAt: Long = 0,
    val state: DenialState = DenialState.PENDING,
    /** Grants as they were before this app touched them; includes permissions that were denied. */
    val original: List<PermissionState> = emptyList(),
    /** Grants as read back after the last action. */
    val observed: List<PermissionState> = emptyList(),
    /** `cmd appops get` output: an observation, never an action this app reverses. */
    val appOp: String = "",
    val note: String = "",
)

@Serializable
data class DenialJournal(val records: List<DenialRecord> = emptyList()) {
    fun find(userId: Int, packageName: String): DenialRecord? =
        records.firstOrNull { it.userId == userId && it.packageName == packageName }

    fun put(record: DenialRecord): DenialJournal = copy(
        records = records.filterNot { it.userId == record.userId && it.packageName == record.packageName } + record,
    )

    fun remove(userId: Int, packageName: String): DenialJournal =
        copy(records = records.filterNot { it.userId == userId && it.packageName == packageName })
}
