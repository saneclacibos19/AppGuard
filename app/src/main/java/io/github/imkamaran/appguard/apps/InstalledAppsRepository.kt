package io.github.imkamaran.appguard.apps

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import io.github.imkamaran.appguard.BuildConfig
import io.github.imkamaran.appguard.policy.PolicySchema
import io.github.imkamaran.appguard.policy.RootCommand
import io.github.imkamaran.appguard.policy.ProtectedPackages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class InstalledApp(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    /** Non-null when AppGuard refuses to apply policies to this package. */
    val protectedReason: String?,
)

class InstalledAppsRepository(context: Context) {
    private val pm: PackageManager = context.applicationContext.packageManager
    private val icons = LruCache<String, Bitmap>(256)

    suspend fun load(): List<InstalledApp> = withContext(Dispatchers.IO) {
        pm.getInstalledApplications(0)
            .asSequence()
            .filter { it.packageName != BuildConfig.APPLICATION_ID }
            .map {
                InstalledApp(
                    packageName = it.packageName,
                    label = it.loadLabel(pm).toString().ifBlank { it.packageName },
                    isSystem = it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                    protectedReason = ProtectedPackages.reason(it.packageName),
                )
            }
            .sortedWith(compareBy({ it.label.lowercase() }, { it.packageName }))
            .toList()
    }

    suspend fun find(packageName: String): InstalledApp? = withContext(Dispatchers.IO) {
        try {
            val info = pm.getApplicationInfo(packageName, 0)
            InstalledApp(
                packageName = packageName,
                label = info.loadLabel(pm).toString().ifBlank { packageName },
                isSystem = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                protectedReason = ProtectedPackages.reason(packageName),
            )
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    suspend fun icon(packageName: String, sizePx: Int): Bitmap? {
        icons.get(packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val d = pm.getApplicationIcon(packageName)
                val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, sizePx, sizePx)
                d.draw(Canvas(bmp))
                icons.put(packageName, bmp)
                bmp
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
    }
}

/** Optional root helper: restarts a target app so start-up-time policies take effect. */
object RootShell {
    private val userId: Int = android.os.Process.myUid() / 100_000

    suspend fun forceStop(packageName: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!PolicySchema.isValidPackageName(packageName)) return@withContext Result.failure(IllegalArgumentException("invalid package"))
        // An explicit user: without it the command acts on the caller's user, which is not
        // necessarily the user this policy belongs to.
        run("am force-stop --user $userId $packageName").map { }
    }

    /**
     * Runs one shell command as root and returns its combined output. Output is capped and read on a
     * separate thread, so a command that floods stdout cannot block the timeout; the child is killed
     * on timeout or on too much output.
     */
    suspend fun run(command: String, timeoutSeconds: Long = 15): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = StringBuilder()
            val reader = thread(isDaemon = true) {
                runCatching {
                    process.inputStream.bufferedReader().use { stream ->
                        val buffer = CharArray(4096)
                        while (output.length < MAX_OUTPUT_CHARS) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            output.append(buffer, 0, count)
                        }
                    }
                }
            }
            try {
                val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
                reader.join(1_000)
                val stuck = finished && (reader.isAlive || output.length > RootCommand.MAX_OUTPUT_CHARS)
                when (val outcome = RootCommand.decide(output.toString(), if (finished) process.exitValue() else -1, timedOut = !finished, readerStuck = stuck)) {
                    is RootCommand.Outcome.Ok -> outcome.output
                    is RootCommand.Outcome.Failed -> error(outcome.reason)
                }
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        }
    }

    private const val MAX_OUTPUT_CHARS = 262_144
}
