package io.github.imkamaran.agprobe

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.CellIdentityGsm
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellIdentityWcdma
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import java.net.NetworkInterface
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Calls each API AppGuard intercepts and prints the result as `AGProbe: <probe>=<value>` lines,
 * on screen and in logcat, so behavior can be compared with the module on and off.
 *
 * Automation: adb shell am start -n <pkg>/io.github.imkamaran.agprobe.ProbeActivity --es probe all
 */
@android.annotation.SuppressLint("MissingPermission", "HardwareIds")
class ProbeActivity : Activity() {
    private lateinit var out: TextView
    private val main = Handler(Looper.getMainLooper())
    private val lm by lazy { getSystemService(LocationManager::class.java) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Crash-guard test: crash during start-up on request.
        if (intent?.getStringExtra("probe") == "crash") throw IllegalStateException("AGProbe: requested start-up crash")
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32) }
        for ((label, probe) in PROBES) {
            column.addView(Button(this).apply { text = label; setOnClickListener { run(probe) } })
        }
        out = TextView(this).apply { setTextIsSelectable(true); typeface = android.graphics.Typeface.MONOSPACE }
        column.addView(out)
        setContentView(ScrollView(this).apply { addView(column) })
        // A runtime request opens a system dialog that stays on top and blocks the next automated
        // run of the activity ("Activity not started, its current task has been brought to the
        // front"), so the probe reports the missing grant instead of asking for it. The harness
        // grants permissions over adb before running.
        val locationGranted = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        report("perm.fine_location", if (locationGranted) "granted" else "denied")
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent?.getStringExtra("probe")?.let { run(it) }
    }

    private fun run(probe: String) {
        when (probe) {
            "all" -> listOf("android_id", "build", "last", "current", "updates", "updates_pi").forEach { run(it) }
            // Every documented way to the same secure setting: address URI, table with a name
            // filter, Bundle, call() and the provider client. Values are compared with the getter
            // in-process and never printed, so the log says equal/different/denied/no rows.
            "android_id_forms" -> androidIdForms()
            "android_id" -> {
                val id = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
                report("android_id", id)
                val want = marker()
                verdict(
                    "android_id",
                    // "allow" cannot be confirmed positively: there is no reference value for a real
                    // identifier. It can only be checked for not being the synthetic one.
                    when (expect()) {
                        "none" -> null
                        "simulate" -> if (want.isEmpty()) false else id == want
                        "allow" -> if (want.isEmpty()) null else id != want
                        else -> null
                    },
                    "expect=${expect()} ${if (want.isEmpty()) "" else "marker=$want"}",
                )
            }
            "build" -> report("build", "${Build.MANUFACTURER}|${Build.BRAND}|${Build.MODEL}|${Build.DEVICE}|${Build.PRODUCT}")
            "build_full" -> report("build_full", "${Build.BOARD}|${Build.HARDWARE}|${Build.DISPLAY}|${Build.FINGERPRINT}")
            // One line per field, so a mismatch can be read without guessing which value belongs to
            // which class (Build itself and the nested Build.VERSION).
            "build_all" -> {
                val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "n/a"
                report("build_all", buildString {
                    append("MANUFACTURER=").append(Build.MANUFACTURER)
                    append(" BRAND=").append(Build.BRAND)
                    append(" MODEL=").append(Build.MODEL)
                    append(" DEVICE=").append(Build.DEVICE)
                    append(" PRODUCT=").append(Build.PRODUCT)
                    append(" BOARD=").append(Build.BOARD)
                    append(" HARDWARE=").append(Build.HARDWARE)
                    append(" ID=").append(Build.ID)
                    append(" DISPLAY=").append(Build.DISPLAY)
                    append(" INCREMENTAL=").append(Build.VERSION.INCREMENTAL)
                    append(" TAGS=").append(Build.TAGS)
                    append(" TYPE=").append(Build.TYPE)
                    append(" HOST=").append(Build.HOST)
                    append(" USER=").append(Build.USER)
                    append(" SOC_MODEL=").append(soc)
                    append(" FINGERPRINT=").append(Build.FINGERPRINT)
                    append(" SDK_INT=").append(Build.VERSION.SDK_INT)
                    append(" RELEASE=").append(Build.VERSION.RELEASE)
                })
            }
            "last" -> {
                val got = mutableListOf<String>()
                for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER)) {
                    val text = guard { fmt(lm.getLastKnownLocation(p)) }
                    report("last.$p", text)
                    got += text
                }
                val want = marker()
                verdict(
                    "last",
                    when (expect()) {
                        "none" -> null
                        // Simulate: every provider returns the marker. Allow: no provider hands out
                        // the synthetic value, and a real fix or no fix at all are both fine. Restrict:
                        // nothing real comes back — a real fix here is the failure this check exists for.
                        "simulate" -> if (want.isEmpty()) false else got.isNotEmpty() && got.all { it.startsWith(want) }
                        "allow" -> if (want.isEmpty()) null else got.none { it.startsWith(want) }
                        "restrict" -> got.all { it == "null" || it.startsWith("error:") }
                        else -> null
                    },
                    "expect=${expect()} ${if (want.isEmpty()) "" else "marker=$want"}",
                )
            }
            "current" -> guard {
                lm.getCurrentLocation(LocationManager.GPS_PROVIDER, null, mainExecutor) { report("current", fmt(it)) }
                "requested"
            }.let { if (it != "requested") report("current", it) }
            "updates" -> requestUpdates()
            "updates_pi" -> requestPendingIntentUpdates()
            "bench" -> bench()
            "clip_write" -> {
                val cm = getSystemService(ClipboardManager::class.java)
                val text = "agprobe-${System.currentTimeMillis() % 100000}"
                report("clip_write", guard { cm.setPrimaryClip(ClipData.newPlainText("probe", text)); text })
            }
            // Android 10+ only lets the focused foreground app read the clipboard: wait for focus.
            "clip_read" -> main.postDelayed({
                val cm = getSystemService(ClipboardManager::class.java)
                report("clip_read", guard {
                    "has=${cm.hasPrimaryClip()} desc=${cm.primaryClipDescription?.label} text=${cm.primaryClip?.getItemAt(0)?.text}"
                })
            }, 1_000)
            "single" -> {
                // requestSingleUpdate is the deprecated one-shot request; the policy must still be
                // visible here, and a restricted app must not receive a fix at all.
                val listener = LocationListener {
                    val text = fmt(it)
                    singleFixes += text
                    report("single.fix", text)
                }
                @Suppress("DEPRECATION")
                val started = guard { lm.requestSingleUpdate(LocationManager.GPS_PROVIDER, listener, Looper.getMainLooper()); "requested" }
                report("single", started)
                main.postDelayed({
                    val fixes = pollSingleFixes()
                    when (expect()) {
                        "none" -> Unit
                        "simulate" -> verdict("single", fixes.isNotEmpty() && fixes.all { it.startsWith(marker()) }, "fixes=$fixes")
                        "restrict" -> verdict("single", fixes.isEmpty(), "fixes=$fixes")
                        // "allow" cannot require a real fix: indoors there may be none.
                        "allow" -> verdict("single", if (marker().isEmpty()) null else fixes.none { it.startsWith(marker()) }, "fixes=$fixes")
                        else -> Unit
                    }
                }, 8_000)
            }
            "clip_all" -> clipboardAll()
            // Deprecated text-only clipboard API (CharSequence getText / hasText).
            "clip_legacy" -> main.postDelayed({
                val cm = getSystemService(ClipboardManager::class.java)
                @Suppress("DEPRECATION")
                report("clip_legacy", guard { "hasText=${cm.hasText()} text=${cm.text}" })
            }, 1_000)
            "sensors" -> sensors()
            "sensors_cached" -> registerAccel(getSystemService(SensorManager::class.java), cachedAccel, "sensors.cached_accel")
            "privacy" -> listOf("wifi", "contacts", "calllog", "calendar", "phone").forEach { run(it) }
            "wifi" -> wifi()
            // Confirms whether this app itself can reach a loopback proxy port.
            "proxy" -> {
                val port = intent?.getIntExtra("port", 10808) ?: 10808
                Thread {
                    report("proxy", guard {
                        java.net.Socket().use {
                            it.connect(java.net.InetSocketAddress("127.0.0.1", port), 1500)
                            "reachable:$port"
                        }
                    })
                }.start()
            }
            // Sends audit events for a package this app does not own: the receiver must reject them.
            "audit_spoof" -> {
                val target = intent?.getStringExtra("target") ?: "com.yourvpndead"
                val component = intent?.getStringExtra("component") ?: "io.github.imkamaran.appguard.preview"
                val receiver = intent?.getStringExtra("receiver") ?: "io.github.imkamaran.appguard.audit.AuditReceiver"
                val payload = "[" + "{" +
                    "\"timestamp\":" + System.currentTimeMillis() + "," +
                    "\"packageName\":\"$target\"," +
                    "\"pid\":1," +
                    "\"category\":\"VPN_VISIBILITY\"," +
                    "\"api\":\"forged\"," +
                    "\"policy\":\"RESTRICT\"," +
                    "\"action\":\"RESTRICTED\"," +
                    "\"outcome\":\"SUCCEEDED\"," +
                    "\"detail\":\"forged\"," +
                    "\"count\":1}" + "]"
                report("audit_spoof", guard {
                    if (Build.VERSION.SDK_INT < 34) return@guard "needs API 34"
                    val options = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
                    val sent = Intent()
                        .setClassName(component, receiver)
                        .putExtra("events", payload)
                    sendBroadcast(sent, null, options)
                    "sent target=$target"
                })
            }
            "devstate" -> report("devstate", guard {
                val adb = android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.ADB_ENABLED, -1)
                val dev = android.provider.Settings.Global.getInt(
                    contentResolver, android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, -1,
                )
                val mock = android.provider.Settings.Secure.getInt(contentResolver, "mock_location", -1)
                "adb=$adb dev=$dev mock=$mock"
            })
            "gaid" -> report("gaid", guard {
                // The bundled stand-in can be made to fail like Play services does offline.
                if (intent?.getBooleanExtra("adsError", false) == true) {
                    com.google.android.gms.ads.identifier.AdvertisingIdClient.failWith =
                        java.io.IOException("simulated Play services failure")
                }
                // Reflection, because this is exactly how the real Play services library is called:
                // a static method on AdvertisingIdClient that returns AdvertisingIdClient.Info.
                val cls = Class.forName("com.google.android.gms.ads.identifier.AdvertisingIdClient")
                val info = cls.getMethod("getAdvertisingIdInfo", Context::class.java).invoke(null, this)!!
                val id = info.javaClass.getMethod("getId").invoke(info)
                val limit = info.javaClass.getMethod("isLimitAdTrackingEnabled").invoke(info)
                "id=$id limit=$limit"
            })
            "drm" -> report("drm", guard {
                val drm = android.media.MediaDrm(java.util.UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"))
                try {
                    val bytes = drm.getPropertyByteArray(android.media.MediaDrm.PROPERTY_DEVICE_UNIQUE_ID)
                    "len=${bytes.size} head=${bytes.take(8).joinToString("") { "%02x".format(it) }}"
                } finally {
                    drm.close()
                }
            })
            // Package visibility: without the old URI grant AppGuard must not be listed here.
            "packages" -> report("packages", guard {
                val apps = packageManager.getInstalledApplications(0)
                val third = apps.count { it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 }
                val other = runCatching { packageManager.getApplicationInfo("com.yourvpndead", 0) }.isSuccess
                val self = runCatching { packageManager.getApplicationInfo(packageName, 0) }.isSuccess
                val uid = runCatching { packageManager.getPackageUid("com.yourvpndead", 0) }.getOrElse { -1 }
                val uidPkgs = packageManager.getPackagesForUid(10342)?.toList()
                val gmsUid = runCatching { packageManager.getPackageUid("com.google.android.gms", 0) }.getOrElse { -1 }
                val gmsPkgs = if (gmsUid > 0) packageManager.getPackagesForUid(gmsUid)?.toList() else null
                val versioned = runCatching {
                    packageManager.getPackageInfo(android.content.pm.VersionedPackage("com.yourvpndead", 0), 0)
                }.isSuccess
                "total=${apps.size} third=$third other=$other self=$self uid=$uid versioned=$versioned " +
                    "uidPkgs=$uidPkgs gmsUid=$gmsUid gmsPkgs=$gmsPkgs " +
                    "appguard=${apps.map { it.packageName }.filter { it.contains("appguard") }}"
            })
            // Broadcast receivers are component queries too: the empty profile promises that a
            // hidden app disappears from package queries, and this is one of them.
            "receivers" -> report("receivers", guard {
                val own = packageManager.queryBroadcastReceivers(Intent(this, LocationReceiver::class.java), 0)
                val all = packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_BOOT_COMPLETED), 0)
                fun thirdParty(ri: android.content.pm.ResolveInfo): Boolean {
                    val ai = ri.activityInfo?.applicationInfo ?: return false
                    return ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0
                }
                "own=${own.size} total=${all.size} " +
                    "third_party=${all.filter(::thirdParty).mapNotNull { it.activityInfo?.packageName }.distinct()}"
            })
            "intents" -> report("intents", guard {
                val open = packageManager.resolveActivity(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "*/*" }, 0)
                val send = packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND).apply { type = "text/plain" }, 0)
                "openDocuments=${open?.activityInfo?.packageName} " +
                    "send=${send.map { it.activityInfo?.packageName }}"
            })
            // Loopback UDP: the listening side proves discovery, the sending side proves the rule.
            "udp_listen" -> {
                val port = intent?.getIntExtra("port", 56401) ?: 56401
                Thread {
                    runCatching {
                        val socket = java.net.DatagramSocket(null)
                        socket.reuseAddress = true
                        socket.bind(java.net.InetSocketAddress("127.0.0.1", port))
                        report("udp_listen", "listening:$port")
                        while (true) {
                            val packet = java.net.DatagramPacket(ByteArray(64), 64)
                            socket.receive(packet)
                            report("udp_received", "from=${packet.socketAddress} bytes=${packet.length}")
                        }
                    }.onFailure { report("udp_listen", "failed:${it.javaClass.simpleName}:${it.message}") }
                }.start()
            }
            "udp_probe" -> {
                val port = intent?.getIntExtra("port", 56401) ?: 56401
                Thread {
                    report("udp_probe", guard {
                        java.net.DatagramSocket().use { socket ->
                            socket.soTimeout = 1500
                            socket.connect(java.net.InetSocketAddress("127.0.0.1", port))
                            socket.send(java.net.DatagramPacket(ByteArray(4), 4))
                            try {
                                socket.receive(java.net.DatagramPacket(ByteArray(64), 64))
                                "answered:$port"
                            } catch (_: java.net.PortUnreachableException) {
                                "refused:$port"
                            } catch (_: java.net.SocketTimeoutException) {
                                "silent:$port"
                            }
                        }
                    })
                }.start()
            }
            // Reads hidden fields, which ignores getters: proves returned instances are sanitized too.
            "vpn_deep" -> report("vpn_deep", guard {
                val cm = getSystemService(ConnectivityManager::class.java)
                val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@guard "no caps"
                val info = runCatching {
                    NetworkCapabilities::class.java.getDeclaredField("mTransportInfo").apply { isAccessible = true }.get(caps)
                }.getOrNull()?.javaClass?.simpleName
                val types = runCatching {
                    NetworkCapabilities::class.java.getDeclaredField("mTransportTypes").apply { isAccessible = true }.getLong(caps)
                }.getOrDefault(0L)
                "fieldInfo=$info vpnBit=${types and (1L shl NetworkCapabilities.TRANSPORT_VPN) != 0L}"
            })
            "ifaces" -> report("ifaces", guard {
                java.net.NetworkInterface.getNetworkInterfaces().toList().map { it.name }.sorted().joinToString(",")
            })
            "vpn_visibility" -> report("vpn_visibility", guard {
                val cm = getSystemService(ConnectivityManager::class.java)
                val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                "vpn=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)} " +
                    "notVpn=${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)} " +
                    "transportInfo=${caps?.transportInfo?.javaClass?.simpleName} " +
                    "wifi=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)} " +
                    "cellular=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)}"
            })
            "contacts" -> queryProbe("contacts", ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME))
            "calllog" -> queryProbe("calllog", CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER))
            "calendar" -> queryProbe("calendar", CalendarContract.Events.CONTENT_URI, arrayOf(CalendarContract.Events._ID, CalendarContract.Events.TITLE))
            "phone" -> phone()
            "phone_cached" -> report("phone_cached", guard {
                val sub = cachedSub ?: return@guard "nothing cached"
                "number=${sub.number} carrier=${sub.carrierName} display=${sub.displayName} country=${sub.countryIso}"
            })
            else -> report("error", "unknown probe $probe")
        }
    }

    private fun androidIdForms() {
        val base = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
        report("idforms.baseline", "present=${base != null}")
        // A short digest lets two runs be compared (same or rotated identity) without printing the
        // identifier itself.
        report("idforms.fingerprint", guard {
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest((base ?: "").toByteArray())
            digest.take(4).joinToString("") { "%02x".format(it) }
        })
        fun verdictOf(name: String, read: () -> String?) {
            val text = guard2 {
                val value = read()
                if (value == null) "no rows" else if (value == base) "equal" else "different"
            }
            report("idforms.$name", text)
        }
        verdictOf("address_uri") {
            contentResolver.query(
                android.net.Uri.parse("content://settings/secure/android_id"), arrayOf("value"), null, null, null,
            ).use { c -> c?.takeIf { it.moveToFirst() }?.getString(0) }
        }
        verdictOf("table_name_value") {
            contentResolver.query(
                Settings.Secure.CONTENT_URI, arrayOf("value"), "name=?", arrayOf(Settings.Secure.ANDROID_ID), null,
            ).use { c -> c?.takeIf { it.moveToFirst() }?.getString(0) }
        }
        verdictOf("table_all_columns") {
            contentResolver.query(Settings.Secure.CONTENT_URI, null, "name=?", arrayOf(Settings.Secure.ANDROID_ID), null)
                .use { c ->
                    if (c == null || !c.moveToFirst()) null else c.getString(c.getColumnIndexOrThrow("value"))
                }
        }
        verdictOf("bundle_args") {
            val args = Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "name=?")
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(Settings.Secure.ANDROID_ID))
            }
            contentResolver.query(Settings.Secure.CONTENT_URI, arrayOf("value"), args, null)
                .use { c -> c?.takeIf { it.moveToFirst() }?.getString(0) }
        }
        verdictOf("call_secure") {
            contentResolver.call(
                android.net.Uri.parse("content://settings/secure"), "GET_secure", Settings.Secure.ANDROID_ID, null,
            )?.getString("value")
        }
        verdictOf("call_authority") {
            contentResolver.call(
                android.net.Uri.parse("content://settings"), "GET_secure", Settings.Secure.ANDROID_ID, null,
            )?.getString("value")
        }
        verdictOf("provider_client") {
            try {
                contentResolver.acquireUnstableContentProviderClient(Settings.Secure.CONTENT_URI)?.use { cpc ->
                    @Suppress("DEPRECATION")
                    cpc.query(Settings.Secure.CONTENT_URI, arrayOf("value"), "name=?", arrayOf(Settings.Secure.ANDROID_ID), null)
                        .use { c -> c?.takeIf { it.moveToFirst() }?.getString(0) }
                }
            } catch (t: Throwable) {
                "error:${t.javaClass.simpleName}"
            }
        }
        // Without a name column and without the name= filter there is no way to tell which row is
        // the identifier, so AppGuard leaves such a query alone; this measures whether the real
        // value is still reachable that way.
        report("idforms.whole_table_value_only", guard {
            contentResolver.query(Settings.Secure.CONTENT_URI, arrayOf("value"), null, null, null).use { c ->
                if (c == null) "no cursor" else {
                    var matches = 0
                    var real = 0
                    val want = marker()
                    while (c.moveToNext()) {
                        val v = c.getString(0)
                        if (v == base) matches++
                        if (want.isNotEmpty() && v == want) real++
                    }
                    "rows=${c.count} matches=$matches" + if (want.isEmpty()) "" else " real_matches=$real"
                }
            }
        })
        // A neighbouring key must not be replaced by accident.
        report("idforms.neighbour", guard {
            val other = Settings.Secure.getString(contentResolver, "adb_enabled")
            when (other) {
                null -> "no rows"
                "equal" -> "equal to the baseline (wrong)"
                else -> "different from the baseline (expected)"
            }
        })
    }

    private inline fun guard2(block: () -> String): String = try {
        block()
    } catch (t: Throwable) {
        "error:${t.javaClass.simpleName}:${t.message}"
    }

    private fun requestUpdates() {
        var n = 0
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                n++
                report("updates.$n", fmt(location))
                if (n >= 3) {
                    lm.removeUpdates(this)
                    report("updates", "removed after 3")
                }
            }
        }
        val r = guard { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, listener, Looper.getMainLooper()); "registered" }
        report("updates", r)
        main.postDelayed({
            if (n < 3) {
                lm.removeUpdates(listener)
                report("updates", "timeout after $n fixes")
            }
        }, 15_000)
    }

    private fun requestPendingIntentUpdates() {
        val pi = PendingIntent.getBroadcast(
            this, 7, Intent(this, LocationReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        LocationReceiver.remaining = 2
        LocationReceiver.onDone = { lm.removeUpdates(pi); report("updates_pi", "removed after 2") }
        report("updates_pi", guard { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, pi); "registered" })
        main.postDelayed({
            if (LocationReceiver.remaining > 0) {
                lm.removeUpdates(pi)
                report("updates_pi", "timeout, ${LocationReceiver.remaining} fixes missing")
            }
        }, 15_000)
    }

    private fun sensors() {
        val sm = getSystemService(SensorManager::class.java)
        val all = sm.getSensorList(Sensor.TYPE_ALL)
        @Suppress("DEPRECATION")
        report(
            "sensors.list",
            "total=${all.size} accel=${all.count { it.type == Sensor.TYPE_ACCELEROMETER }} " +
                "orientation=${all.count { it.type == Sensor.TYPE_ORIENTATION }} light=${all.count { it.type == Sensor.TYPE_LIGHT }} " +
                "types=${all.map { it.type }.sorted().joinToString(",")}",
        )
        report("sensors.default_accel", sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.name ?: "null")
        // Dynamic sensors have their own list; a device without any simply reports an empty one.
        report("sensors.dynamic", guard {
            val dyn = sm.getDynamicSensorList(Sensor.TYPE_ALL)
            "count=${dyn.size} types=${dyn.map { it.type }.sorted().joinToString(",")}"
        })
        all.firstOrNull { it.type == Sensor.TYPE_ACCELEROMETER }?.let { cachedAccel = it }
        verdict(
            "sensors",
            when (expect()) {
                "none" -> null
                "allow" -> all.any { it.type == Sensor.TYPE_ACCELEROMETER }
                "restrict" -> all.none { it.type == Sensor.TYPE_ACCELEROMETER || it.type == Sensor.TYPE_ORIENTATION }
                else -> false
            },
            "expect=${expect()} total=${all.size}",
        )
        registerAccel(sm, all.firstOrNull { it.type == Sensor.TYPE_ACCELEROMETER }, "sensors.register_accel")
        val light = sm.getDefaultSensor(Sensor.TYPE_LIGHT)
        report("sensors.register_light", if (light == null) "no sensor" else "returned=${sm.registerListener(lightListener, light, SensorManager.SENSOR_DELAY_NORMAL)}")
        main.postDelayed({ sm.unregisterListener(lightListener) }, 2_000)
    }

    private val lightListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {}
        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
    }

    /** Fixes delivered to the one-shot request, so the verdict can be made after a delay. */
    private val singleFixes = java.util.Collections.synchronizedList(mutableListOf<String>())

    private fun pollSingleFixes(): List<String> = synchronized(singleFixes) { singleFixes.toList() }

    /** Accelerometer seen by an earlier "sensors" probe; lets "sensors_cached" test registration alone. */
    private var cachedAccel: Sensor? = null

    /** SubscriptionInfo kept by an earlier "phone" probe in this process, for "phone_cached". */
    private var cachedSub: android.telephony.SubscriptionInfo? = null

    private fun registerAccel(sm: SensorManager, accel: Sensor?, key: String) {
        if (accel == null) {
            report(key, "no sensor object")
            return
        }
        var events = 0
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) { events++ }
            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
        }
        report(key, "returned=${sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_NORMAL)}")
        main.postDelayed({
            sm.unregisterListener(listener)
            report("$key.events", "$events in 2s")
        }, 2_000)
    }

    @Suppress("DEPRECATION")
    private fun wifi() {
        val wm = getSystemService(WifiManager::class.java)
        val info = wm.connectionInfo
        report("wifi.info", "ssid=${info?.ssid} bssid=${info?.bssid} mac=${info?.macAddress} ip=${info?.ipAddress}")
        report("wifi.scan", guard { "count=${wm.scanResults.size}" })
        val cm = getSystemService(ConnectivityManager::class.java)
        val transport = cm.getNetworkCapabilities(cm.activeNetwork)?.transportInfo as? WifiInfo
        report("wifi.transport", "ssid=${transport?.ssid} bssid=${transport?.bssid}")
        // The Wi-Fi address is also available through LinkProperties; compare the two without
        // writing either address into the log.
        report("net.linkprops", guard {
            val cm2 = getSystemService(ConnectivityManager::class.java)
            val lp = cm2.getLinkProperties(cm2.activeNetwork)
            val ipv4 = lp?.linkAddresses?.mapNotNull { (it.address as? java.net.Inet4Address)?.hostAddress }.orEmpty()
            val raw = info?.ipAddress ?: 0
            val wifi = if (raw == 0) "" else listOf(0, 8, 16, 24).joinToString(".") { ((raw shr it) and 0xFF).toString() }
            "iface=${lp?.interfaceName} ipv4=${ipv4.size} same_as_wifiinfo=${wifi.isNotEmpty() && ipv4.contains(wifi)} dns=${lp?.dnsServers?.size ?: 0}"
        })
        // Resolvers the network hands out, counted and classified: an address list is enough to
        // see a rewrite, and no resolver address ends up in the log.
        report("net.dns", guard {
            val cm2 = getSystemService(ConnectivityManager::class.java)
            val lp = cm2.getLinkProperties(cm2.activeNetwork)
            val dns = lp?.dnsServers.orEmpty()
            fun private(a: java.net.InetAddress): Boolean {
                val b = a.address
                if (b.size == 4) {
                    val x = b[0].toInt() and 0xFF
                    val y = b[1].toInt() and 0xFF
                    return x == 10 || (x == 172 && y in 16..31) || (x == 192 && y == 168) || x == 127
                }
                return b.isEmpty() || (b[0].toInt() and 0xFE) == 0xFC || (b[0].toInt() and 0xFF) == 0xFE
            }
            "count=${dns.size} private=${dns.count(::private)} public=${dns.count { !private(it) }} iface=${lp?.interfaceName}"
        })
        report("net.hwaddr", guard {
            val all = NetworkInterface.getNetworkInterfaces()?.toList()
            all?.joinToString { "${it.name}:${it.hardwareAddress?.size ?: "null"}" } ?: "interfaces unavailable"
        })
    }

    /**
     * Queries [uri] with and without a projection, through the resolver and through a provider
     * client; reports row and column counts only.
     */
    private fun queryProbe(key: String, uri: android.net.Uri, projection: Array<String>) {
        val rows = LinkedHashMap<String, Int?>()
        fun form(name: String, block: () -> android.database.Cursor?) {
            val text = guard { block().use { c -> "rows=${c?.count} cols=${c?.columnCount}" } }
            report("$key.$name", text)
            rows[name] = Regex("rows=(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
        }
        form("projection") { contentResolver.query(uri, projection, null, null, null) }
        form("all_columns") { contentResolver.query(uri, null, null, null, null) }
        // Acquiring the client can throw when the permission is missing; the probe must survive it.
        val client = try {
            contentResolver.acquireUnstableContentProviderClient(uri)
        } catch (t: Throwable) {
            report("$key.client", "error:${t.javaClass.simpleName}")
            verdict(key, if (expect() == "none") null else false, "expect=${expect()} provider client unavailable")
            return
        }
        if (client == null) {
            report("$key.client", "null client")
            verdict(key, if (expect() == "none") null else false, "expect=${expect()} null provider client")
            return
        }
        client.use { cpc ->
            form("resolver_bundle") {
            val args = Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, null)
            }
            contentResolver.query(uri, projection, args, null)
        }
        form("client_legacy") { @Suppress("DEPRECATION") cpc.query(uri, projection, null, null, null) }
            form("client_bundle") { cpc.query(uri, projection, Bundle(), null) }
            form("client_all_columns") { @Suppress("DEPRECATION") cpc.query(uri, null, null, null, null) }
        }
        val counts = rows.values.toList()
        verdict(
            key,
            when (expect()) {
                "none" -> null
                "allow" -> counts.size == 6 && counts.all { it != null && it > 0 }
                "restrict" -> counts.size == 6 && counts.all { it == 0 }
                else -> false
            },
            "expect=${expect()} " + rows.entries.joinToString(" ") { "${it.key}=${it.value}" },
        )
    }

    /**
     * Every public read method plus a write of our own marker. The marker makes the comparison
     * honest without copying anyone's clipboard content into the log; the read methods are called
     * one second after the write, because Android 10+ only lets the focused app read it.
     */
    private fun clipboardAll() {
        val cm = getSystemService(ClipboardManager::class.java)
        val want = marker().ifEmpty { "agprobe-" + (System.currentTimeMillis() % 100000) }
        report("clip_all.write", guard { cm.setPrimaryClip(ClipData.newPlainText("agprobe", want)); want })
        main.postDelayed({
            val seen = LinkedHashMap<String, String>()
            seen["getPrimaryClip"] = guard { cm.primaryClip?.getItemAt(0)?.text?.toString() ?: "null" }
            seen["hasPrimaryClip"] = guard { cm.hasPrimaryClip().toString() }
            seen["getPrimaryClipDescription"] = guard { cm.primaryClipDescription?.label?.toString() ?: "null" }
            @Suppress("DEPRECATION") seen["getText"] = guard { cm.text?.toString() ?: "null" }
            @Suppress("DEPRECATION") seen["hasText"] = guard { cm.hasText().toString() }
            seen.forEach { (k, v) -> report("clip_all.$k", v) }
            verdict(
                "clip_all",
                when (expect()) {
                    "none" -> null
                    "allow" -> seen["getPrimaryClip"] == want && seen["getText"] == want &&
                        seen["hasPrimaryClip"] == "true" && seen["hasText"] == "true"
                    "restrict" -> seen["getPrimaryClip"] == "null" && seen["getText"] == "null" &&
                        seen["hasPrimaryClip"] == "false" && seen["hasText"] == "false"
                    else -> false
                },
                "expect=${expect()} marker=$want",
            )
        }, 1_000)
    }

    private fun phone() {
        val tm = getSystemService(TelephonyManager::class.java)
        report(
            "phone.operator",
            "sim=${tm.simOperator} simName=${tm.simOperatorName} simIso=${tm.simCountryIso} " +
                "net=${tm.networkOperator} netName=${tm.networkOperatorName} netIso=${tm.networkCountryIso}",
        )
        report("phone.carrier", "id=${tm.simCarrierId} name=${tm.simCarrierIdName}")
        @Suppress("DEPRECATION")
        report("phone.number", guard { tm.line1Number ?: "null" })
        val sm = getSystemService(SubscriptionManager::class.java)
        report("phone.subs", guard {
            val subs = sm.activeSubscriptionInfoList
            "count=${subs?.size} first=${subs?.firstOrNull()?.carrierName}"
        })
        // Every list method separately: an app may ask for the complete, all, accessible or
        // opportunistic list, and each of them used to be an unfiltered path to the same record.
        report("phone.subs_complete", guard { "count=${sm.completeActiveSubscriptionInfoList?.size}" })
        report("phone.subs_all", guard { "count=${sm.allSubscriptionInfoList?.size}" })
        report("phone.subs_accessible", guard { "count=${sm.accessibleSubscriptionInfoList?.size}" })
        report("phone.subs_opportunistic", guard { "count=${sm.opportunisticSubscriptions?.size}" })
        report("phone.subs_count", guard { sm.activeSubscriptionInfoCount.toString() })
        report("phone.number_v33", guard {
            sm.getPhoneNumber(SubscriptionManager.getDefaultSubscriptionId()) ?: "null"
        })
        // Kept in a static so a later run in the *same* process can read it after a policy change:
        // a value object obtained earlier must not keep answering.
        report("phone.cache", guard {
            cachedSub = sm.activeSubscriptionInfoList?.firstOrNull()
            "kept=${cachedSub != null}"
        })
        // ServiceState and CellIdentity are parcelable value objects built in this process, so an
        // app that reads the carrier from them never calls a TelephonyManager getter.
        report("phone.servicestate", guard {
            val ss = tm.serviceState ?: return@guard "null"
            "numeric=${ss.operatorNumeric} long=${ss.operatorAlphaLong} short=${ss.operatorAlphaShort}"
        })
        // Only Lte/Gsm/Wcdma expose the int getters; Nr and Tdscdma only the string ones.
        @Suppress("DEPRECATION")
        report("phone.cell", guard {
            val id = tm.allCellInfo?.firstOrNull()?.cellIdentity ?: return@guard "none"
            val mcc = when (id) {
                is CellIdentityLte -> "${id.mcc}/${id.mccString}"
                is CellIdentityGsm -> "${id.mcc}/${id.mccString}"
                is CellIdentityWcdma -> "${id.mcc}/${id.mccString}"
                is CellIdentityNr -> id.mccString
                else -> "?"
            }
            val mnc = when (id) {
                is CellIdentityLte -> "${id.mnc}/${id.mncString}"
                is CellIdentityGsm -> "${id.mnc}/${id.mncString}"
                is CellIdentityWcdma -> "${id.mnc}/${id.mncString}"
                is CellIdentityNr -> id.mncString
                else -> "?"
            }
            val mno = when (id) {
                is CellIdentityLte -> id.mobileNetworkOperator
                is CellIdentityGsm -> id.mobileNetworkOperator
                is CellIdentityWcdma -> id.mobileNetworkOperator
                else -> "?"
            }
            "${id.javaClass.simpleName} mcc=$mcc mnc=$mnc mobileNetworkOperator=$mno"
        })
    }

    /** Median per-call cost of hooked APIs over several rounds; compare target vs control. */
    private fun bench() {
        Thread {
            fun measure(n: Int, block: () -> Unit): Long {
                repeat(n / 10) { block() } // warm-up
                val rounds = LongArray(7) {
                    val t0 = System.nanoTime()
                    repeat(n) { block() }
                    (System.nanoTime() - t0) / n
                }
                rounds.sort()
                return rounds[rounds.size / 2]
            }
            val id = measure(5_000) { Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) }
            val other = measure(5_000) { Settings.Secure.getString(contentResolver, Settings.Secure.ADB_ENABLED) }
            val last = measure(500) { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }
            report("bench", "android_id=${id}ns other_setting=${other}ns last_known=${last}ns")
        }.start()
    }

    private fun report(key: String, value: String?) {
        val line = "$key=${value ?: "null"}"
        Log.i(TAG, line)
        runOnUiThread { out.append(line + "\n") }
    }

    /** What this run is supposed to observe; "none" means "just report, no verdict". */
    private fun expect(): String = intent?.getStringExtra("expect") ?: "none"

    /** The synthetic value a simulated or allowed run must return. */
    private fun marker(): String = intent?.getStringExtra("marker") ?: ""

    /**
     * In-process verdict: the probe compares what it got with [expect] and its own [marker], so a
     * run states PASS/FAIL itself instead of leaving the comparison to whoever reads the log.
     * N/A means the caller did not ask for a verdict.
     */
    private fun verdict(key: String, ok: Boolean?, detail: String = "") {
        val word = when (ok) { null -> "N/A"; true -> "PASS"; false -> "FAIL" }
        report("verdict.$key", listOf(word, detail).filter { it.isNotEmpty() }.joinToString(" "))
    }

    private inline fun guard(block: () -> String): String = try {
        block()
    } catch (t: Throwable) {
        "error:${t.javaClass.simpleName}:${t.message}"
    }

    companion object {
        const val TAG = "AGProbe"
        private val PROBES = listOf(
            "Run all" to "all",
            "Android ID" to "android_id",
            "Build info" to "build",
            "Last known location" to "last",
            "Current location" to "current",
            "Location updates (listener)" to "updates",
            "Location updates (PendingIntent)" to "updates_pi",
            "Clipboard write" to "clip_write",
            "Clipboard read" to "clip_read",
            "Sensors" to "sensors",
            "Wi-Fi & network" to "wifi",
            "Contacts" to "contacts",
            "Call log" to "calllog",
            "Calendar" to "calendar",
            "Phone & SIM" to "phone",
        )

        fun fmt(l: Location?): String =
            if (l == null) "null" else "${l.latitude},${l.longitude} acc=${l.accuracy} alt=${if (l.hasAltitude()) l.altitude else "-"} provider=${l.provider}"
    }
}

class LocationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        @Suppress("DEPRECATION")
        val loc = intent.getParcelableExtra<Location>(LocationManager.KEY_LOCATION_CHANGED) ?: return
        if (remaining <= 0) return
        remaining--
        Log.i(ProbeActivity.TAG, "updates_pi.fix=${ProbeActivity.fmt(loc)}")
        if (remaining == 0) onDone?.invoke()
    }

    companion object {
        @Volatile
        var remaining = 0
        var onDone: (() -> Unit)? = null
    }
}
