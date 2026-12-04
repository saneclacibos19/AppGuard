package io.github.imkamaran.agprobe

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.location.LocationManager
import android.provider.ContactsContract
import android.provider.Settings
import android.util.Log

/**
 * Runs a few of the same checks in the app's own second process (`:remote`). A scoped app with a
 * policy must behave identically there: hooks install per process, so a report from the main
 * process alone does not prove the policy.
 *
 * adb shell am broadcast -n <package>/io.github.imkamaran.agprobe.RemoteProbeReceiver \
 *     --es probe contacts --es expect restrict
 */
class RemoteProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // The work happens off the main thread, so the receiver has to stay alive until it ends.
        val pending = goAsync()
        val probe = intent.getStringExtra("probe") ?: "android_id"
        val expect = intent.getStringExtra("expect") ?: "none"
        val marker = intent.getStringExtra("marker") ?: ""
        Thread {
            try {
                say("remote.process", android.os.Process.myPid().toString())
                when (probe) {
                    "android_id" -> {
                        val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
                        say("remote.android_id", id ?: "null")
                        say(
                            "remote.verdict.android_id",
                            line(if (marker.isEmpty()) null else id == marker, expect, "marker=$marker"),
                        )
                    }

                    "last" -> {
                        val lm = context.getSystemService(LocationManager::class.java)
                        @Suppress("DEPRECATION")
                        val location = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                        val text = if (location == null) "null" else "${location.latitude},${location.longitude}"
                        say("remote.last.gps", text)
                        say(
                            "remote.verdict.last",
                            line(
                                when (expect) {
                                    "none" -> null
                                    "allow" -> marker.isNotEmpty() && text.startsWith(marker)
                                    "restrict" -> text == "null"
                                    else -> false
                                },
                                expect,
                                "marker=$marker",
                            ),
                        )
                    }

                    "contacts" -> {
                        val uri = ContactsContract.Contacts.CONTENT_URI
                        val projection = arrayOf(ContactsContract.Contacts._ID)
                        val error = try {
                            @Suppress("DEPRECATION")
                            val cursor = context.contentResolver.query(uri, projection, null, null, null)
                            val rows = cursor?.use { it.count } ?: -1
                            say("remote.contacts.projection", "rows=$rows")
                            val ok = when (expect) {
                                "none" -> null
                                "allow" -> rows > 0
                                "restrict" -> rows == 0
                                else -> false
                            }
                            say("remote.verdict.contacts", line(ok, expect, "rows=$rows"))
                            null
                        } catch (t: Throwable) {
                            t
                        }
                        if (error != null) {
                            say("remote.contacts.projection", "error:${error.javaClass.simpleName}")
                            say("remote.verdict.contacts", line(if (expect == "none") null else false, expect, "exception"))
                        }
                    }

                    "build" -> {
                        // The same read in the second process: the policy must produce one table there too.
                        say(
                            "remote.build",
                            "MANUFACTURER=${Build.MANUFACTURER} BRAND=${Build.BRAND} MODEL=${Build.MODEL} " +
                                "DEVICE=${Build.DEVICE} PRODUCT=${Build.PRODUCT} BOARD=${Build.BOARD} " +
                                "HARDWARE=${Build.HARDWARE} ID=${Build.ID} DISPLAY=${Build.DISPLAY} " +
                                "INCREMENTAL=${Build.VERSION.INCREMENTAL} TAGS=${Build.TAGS} TYPE=${Build.TYPE} " +
                                "HOST=${Build.HOST} USER=${Build.USER} FINGERPRINT=${Build.FINGERPRINT} " +
                                "SDK_INT=${Build.VERSION.SDK_INT} RELEASE=${Build.VERSION.RELEASE}",
                        )
                        say("remote.verdict.build", line(null, expect, "table printed"))
                    }

                    else -> say("remote.error", "unknown probe $probe")
                }
            } finally {
                pending.finish()
            }
        }.start()
    }

    private fun line(ok: Boolean?, expect: String, detail: String): String {
        val word = when (ok) {
            null -> "N/A"
            true -> "PASS"
            false -> "FAIL"
        }
        return "$word expect=$expect $detail".trim()
    }

    private fun say(key: String, value: String) = Log.i(ProbeActivity.TAG, "$key=$value")
}
