package io.github.imkamaran.appguard.hook

import android.content.ContentResolver
import android.media.MediaDrm
import android.os.Build
import android.provider.Settings
import io.github.imkamaran.appguard.policy.SyntheticIds
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.imkamaran.appguard.policy.AuditAction
import io.github.imkamaran.appguard.policy.Category
import io.github.imkamaran.appguard.policy.EffectivePolicy
import io.github.imkamaran.appguard.policy.Feature
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.Outcome
import io.github.imkamaran.appguard.policy.Redact

/**
 * Device identifier controls.
 *
 * ANDROID_ID: apps read it through the public static Settings.Secure.getString(ContentResolver,
 * String), which runs in the app process and asks the settings provider over binder. Answering in
 * a before-hook means the real value is never fetched into the process.
 *
 * Build fields: android.os.Build.* are static fields initialized from system properties when the
 * class loads in each process. Overwriting them in this process changes what app code reads; it
 * does not change system properties or other processes.
 */
internal object IdentifierHooks {
    private const val ANDROID_ID_API = "Settings.Secure.getString(android_id)"
    private const val BUILD_API = "android.os.Build fields"
    private const val AD_ID_API = "AdvertisingIdClient.getAdvertisingIdInfo"
    private const val DRM_API = "MediaDrm.getPropertyByteArray(deviceUniqueId)"
    private const val DEVICE_STATE_API = "Settings.Global device state"

    /** What an app sees for a user who opted out of ad personalisation. */
    private const val ZERO_AD_ID = "00000000-0000-0000-0000-000000000000"

    fun installAndroidId(rt: HookRuntime): String {
        val method = Settings.Secure::class.java.getDeclaredMethod("getString", ContentResolver::class.java, String::class.java)
        XposedBridge.hookMethod(method, object : GuardedHook(rt, Feature.ANDROID_ID) {
            override fun accepts(param: MethodHookParam) = param.args.getOrNull(1) == Settings.Secure.ANDROID_ID

            override fun before(param: MethodHookParam, policy: EffectivePolicy) {
                if (policy.androidId == Mode.SIMULATE) {
                    val value = policy.syntheticAndroidId ?: return
                    param.result = value
                    rt.record(policy, Category.IDENTIFIERS, ANDROID_ID_API, Mode.SIMULATE, AuditAction.SIMULATED, Outcome.SUCCEEDED, Redact.value(value, policy.redact))
                } else {
                    rt.record(policy, Category.IDENTIFIERS, ANDROID_ID_API, policy.androidId, AuditAction.OBSERVED, Outcome.SUCCEEDED, "passed through")
                }
            }
        })
        return "hooked Settings.Secure.getString"
    }

    /**
     * Applied once at process start; Build fields are cached by apps and libraries, so changing them
     * mid-run would produce an inconsistent identity. Returns a status description.
     */
    fun applyDeviceInfo(rt: HookRuntime, policy: EffectivePolicy): String {
        if (policy.deviceInfo != Mode.SIMULATE) return "inactive (mode ${policy.deviceInfo}); takes effect on next app start"
        val profile = policy.deviceProfile ?: return "inactive (no profile)"
        val wanted = linkedMapOf(
            "MANUFACTURER" to profile.manufacturer,
            "BRAND" to profile.brand,
            "MODEL" to profile.model,
            "DEVICE" to profile.device,
            "PRODUCT" to profile.product,
            "BOARD" to profile.board,
            "HARDWARE" to profile.hardware,
            "FINGERPRINT" to profile.fingerprint(Build.VERSION.RELEASE, Build.ID, Build.VERSION.INCREMENTAL),
            "DISPLAY" to Build.ID,
        )
        for ((field, value) in wanted) XposedHelpers.setStaticObjectField(Build::class.java, field, value)

        // Read back through reflection (not the compiled constant) to confirm what apps will see.
        val mismatched = wanted.filter { (field, value) -> Build::class.java.getField(field).get(null) != value }.keys
        val outcome = if (mismatched.isEmpty()) Outcome.SUCCEEDED else Outcome.FAILED
        val detail = if (mismatched.isEmpty()) "profile ${profile.id}" else "profile ${profile.id}; not applied: ${mismatched.joinToString()}"
        rt.record(policy, Category.IDENTIFIERS, BUILD_API, Mode.SIMULATE, AuditAction.SIMULATED, outcome, detail)
        if (mismatched.isNotEmpty()) error("Build fields not writable: ${mismatched.joinToString()}")
        return "applied profile ${profile.id}"
    }

    /**
     * Ad personalisation: the app gets the documented "opted out" answer, so no stable advertising
     * id reaches it. Follows the Android ID mode, because it is the same identity decision.
     */
    fun installAdvertisingId(rt: HookRuntime): String {
        val cls = XposedHelpers.findClassIfExists("com.google.android.gms.ads.identifier.AdvertisingIdClient", rt.classLoader)
            ?: return "skipped: ads identifier library not bundled"
        val info = XposedHelpers.findClassIfExists("com.google.android.gms.ads.identifier.AdvertisingIdClient\$Info", rt.classLoader)
            ?: return "skipped: AdvertisingIdClient.Info not found"
        // After the real call, so an app that catches Play services errors still gets them.
        XposedBridge.hookAllMethods(cls, "getAdvertisingIdInfo", object : GuardedHook(rt, Feature.ANDROID_ID) {
            override val hasAfter = true

            override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                if (policy.androidId != Mode.SIMULATE) return
                param.result = XposedHelpers.newInstance(info, ZERO_AD_ID, true)
                rt.record(policy, Category.IDENTIFIERS, AD_ID_API, Mode.SIMULATE, AuditAction.SIMULATED, Outcome.SUCCEEDED, "zero id, limit tracking on")
            }
        })
        return "hooked AdvertisingIdClient"
    }

    /** DRM: a stable per-app device id, so licence requests keep working with a simulated identity. */
    fun installDrm(rt: HookRuntime): String {
        val method = MediaDrm::class.java.getDeclaredMethod("getPropertyByteArray", String::class.java)
        XposedBridge.hookMethod(method, object : GuardedHook(rt, Feature.ANDROID_ID) {
            override fun accepts(param: MethodHookParam) = param.args.getOrNull(0) == MediaDrm.PROPERTY_DEVICE_UNIQUE_ID

            override fun before(param: MethodHookParam, policy: EffectivePolicy) {
                val seed = policy.identitySeed ?: return
                if (policy.androidId != Mode.SIMULATE) return
                param.result = SyntheticIds.deviceUniqueId(policy.packageName, seed)
                rt.record(policy, Category.IDENTIFIERS, DRM_API, Mode.SIMULATE, AuditAction.SIMULATED, Outcome.SUCCEEDED, "stable per-app id")
            }
        })
        return "hooked MediaDrm.getPropertyByteArray"
    }

    /**
     * A simulated device also looks like a stock phone: developer options, wireless debugging and
     * mock locations read as off. Only the two settings getters apps actually use are touched.
     */
    fun installDeviceState(rt: HookRuntime): String {
        val keys = setOf("adb_enabled", "development_settings_enabled", "mock_location")
        for (cls in listOf(Settings.Global::class.java, Settings.Secure::class.java)) {
            XposedBridge.hookAllMethods(cls, "getInt", object : GuardedHook(rt, Feature.DEVICE_INFO) {
                override fun accepts(param: MethodHookParam) = param.args.getOrNull(1) in keys

                override fun before(param: MethodHookParam, policy: EffectivePolicy) {
                    if (policy.deviceInfo != Mode.SIMULATE) return
                    param.result = 0
                    rt.record(policy, Category.IDENTIFIERS, DEVICE_STATE_API, Mode.SIMULATE, AuditAction.SIMULATED, Outcome.SUCCEEDED, param.args[1] as String)
                }
            })
        }
        return "hooked Settings.Global/Secure.getInt"
    }
}
