package io.github.imkamaran.appguard.hook

import android.net.NetworkCapabilities
import de.robv.android.xposed.XposedBridge
import io.github.imkamaran.appguard.policy.AuditAction
import io.github.imkamaran.appguard.policy.Category
import io.github.imkamaran.appguard.policy.EffectivePolicy
import io.github.imkamaran.appguard.policy.Feature
import io.github.imkamaran.appguard.policy.Mode
import io.github.imkamaran.appguard.policy.Outcome

internal object VpnVisibilityHooks {
    private const val API = "NetworkCapabilities.hasTransport"
    private const val CAPABILITIES_API = "NetworkCapabilities.getTransportInfo/hasCapability"

    /** Bit [NetworkCapabilities.TRANSPORT_VPN] in the hidden transport bitmask. */
    private val TRANSPORT_TYPES = runCatching {
        NetworkCapabilities::class.java.getDeclaredField("mTransportTypes").apply { isAccessible = true }
    }.getOrNull()
    private val TRANSPORT_INFO = runCatching {
        NetworkCapabilities::class.java.getDeclaredField("mTransportInfo").apply { isAccessible = true }
    }.getOrNull()
    private val CAPABILITY_BITS = runCatching {
        NetworkCapabilities::class.java.getDeclaredField("mNetworkCapabilities").apply { isAccessible = true }
    }.getOrNull()

    /** A copy with the VPN transport bit cleared and no transport info, for apps that read fields. */
    private fun sanitized(capabilities: NetworkCapabilities): NetworkCapabilities? {
        val types = TRANSPORT_TYPES ?: return null
        return runCatching {
            val copy = NetworkCapabilities(capabilities)
            types.setLong(copy, types.getLong(copy) and (1L shl NetworkCapabilities.TRANSPORT_VPN).inv())
            // Field readers must agree with the hooked getters: ordinary network, NOT_VPN present.
            CAPABILITY_BITS?.let {
                it.setLong(copy, it.getLong(copy) or (1L shl NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
            }
            TRANSPORT_INFO?.set(copy, null)
            copy
        }.getOrNull()
    }

    private fun isVpnNetwork(capabilities: Any): Boolean {
        val types = TRANSPORT_TYPES ?: return false
        return runCatching {
            types.getLong(capabilities) and (1L shl NetworkCapabilities.TRANSPORT_VPN) != 0L
        }.getOrDefault(false)
    }

    private val VPN_INTERFACE = Regex("^(tun|wg)\\d*(:\\d+)?$")

    /** A private, loopback, link-local or carrier-grade NAT address: a common "inside the tunnel" hint. */
    private fun isPrivateAddress(address: java.net.InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress) return true
        val bytes = address.address
        return bytes.size == 4 && bytes[0] == 100.toByte() && (bytes[1].toInt() and 0xC0) == 64
    }

    private fun publicDns(): List<java.net.InetAddress> = runCatching {
        listOf(java.net.InetAddress.getByName("1.1.1.1"), java.net.InetAddress.getByName("1.0.0.1"))
    }.getOrDefault(emptyList())

    fun install(rt: HookRuntime): String {
        val method = NetworkCapabilities::class.java.getDeclaredMethod("hasTransport", Int::class.javaPrimitiveType)
        XposedBridge.hookMethod(method, object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
            override val hasAfter = true
            override fun accepts(param: MethodHookParam) = false // No policy lookup before the original call.

            override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                if (param.args[0] != NetworkCapabilities.TRANSPORT_VPN || policy.vpnVisibility != Mode.RESTRICT ||
                    param.hasThrowable() || param.result != true
                ) return
                runtime.record(policy, Category.VPN_VISIBILITY, API, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                param.result = false
            }
        })
        val interfaceApi = "NetworkInterface.getNetworkInterfaces"
        val status = runCatching {
            XposedBridge.hookMethod(java.net.NetworkInterface::class.java.getDeclaredMethod("getNetworkInterfaces"),
                object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                    override val hasAfter = true
                    override fun accepts(param: MethodHookParam) = false

                    override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                        if (policy.vpnVisibility != Mode.RESTRICT || param.hasThrowable()) return
                        val interfaces = param.result as? java.util.Enumeration<*> ?: return
                        val entries = interfaces.toList()
                        // shortcut: recognizes conventional Android TUN names (tun0, tun0:1, tun1), not arbitrary VPN interfaces.
                        val visible = entries.filterNot { entry ->
                            (entry as? java.net.NetworkInterface)?.name?.let { VPN_INTERFACE.matches(it) } == true
                        }
                        param.result = java.util.Collections.enumeration(visible)
                        if (visible.size != entries.size) {
                            runtime.record(policy, Category.VPN_VISIBILITY, interfaceApi, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                        }
                    }
                })
        }
        val capabilities = runCatching {
            XposedBridge.hookMethod(NetworkCapabilities::class.java.getDeclaredMethod("getTransportInfo"),
                object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                    override val hasAfter = true
                    override fun accepts(param: MethodHookParam) = false

                    override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                        if (policy.vpnVisibility != Mode.RESTRICT || param.hasThrowable()) return
                        if (param.result == null || !isVpnNetwork(param.thisObject)) return
                        runtime.record(policy, Category.VPN_VISIBILITY, CAPABILITIES_API, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                        param.result = null
                    }
                })
            // Both the public one-argument method and its hidden overloads.
            XposedBridge.hookAllMethods(
                NetworkCapabilities::class.java, "hasCapability",
                object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                    override val hasAfter = true
                    override fun accepts(param: MethodHookParam) = false

                    override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                        if (policy.vpnVisibility != Mode.RESTRICT || param.hasThrowable() || param.result == true) return
                        if (param.args.firstOrNull() != NetworkCapabilities.NET_CAPABILITY_NOT_VPN || !isVpnNetwork(param.thisObject)) return
                        runtime.record(policy, Category.VPN_VISIBILITY, CAPABILITIES_API, Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                        // The app sees an ordinary network; the VPN transport itself stays hidden by the other hooks.
                        param.result = true
                    }
                })
        }
        val copies = runCatching {
            XposedBridge.hookMethod(
                android.net.ConnectivityManager::class.java.getDeclaredMethod("getNetworkCapabilities", android.net.Network::class.java),
                object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                    override val hasAfter = true
                    override fun accepts(param: MethodHookParam) = false

                    override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                        if (policy.vpnVisibility != Mode.RESTRICT || param.hasThrowable()) return
                        val caps = param.result as? NetworkCapabilities ?: return
                        if (!isVpnNetwork(caps)) return
                        val copy = sanitized(caps) ?: return
                        runtime.record(policy, Category.VPN_VISIBILITY, "ConnectivityManager.getNetworkCapabilities", Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                        param.result = copy
                    }
                })
            XposedBridge.hookMethod(
                android.net.ConnectivityManager.NetworkCallback::class.java.getDeclaredMethod(
                    "onCapabilitiesChanged", android.net.Network::class.java, NetworkCapabilities::class.java,
                ),
                object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                    override val hasAfter = true
                    override fun accepts(param: MethodHookParam) = false

                    override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                        if (policy.vpnVisibility != Mode.RESTRICT || param.hasThrowable()) return
                        val caps = param.args[1] as? NetworkCapabilities ?: return
                        if (!isVpnNetwork(caps)) return
                        sanitized(caps)?.let { param.args[1] = it }
                    }
                })
        }
        val dns = runCatching {
            XposedBridge.hookMethod(android.net.LinkProperties::class.java.getDeclaredMethod("getDnsServers"),
                object : GuardedHook(rt, Feature.VPN_VISIBILITY) {
                    override val hasAfter = true
                    override fun accepts(param: MethodHookParam) = false

                    override fun after(param: MethodHookParam, policy: EffectivePolicy) {
                        if (policy.vpnVisibility != Mode.RESTRICT || param.hasThrowable()) return
                        @Suppress("UNCHECKED_CAST")
                        val servers = param.result as? List<java.net.InetAddress> ?: return
                        if (servers.none(::isPrivateAddress)) return
                        val kept = servers.filterNot(::isPrivateAddress).ifEmpty { publicDns() }
                        if (kept.isEmpty()) return
                        runtime.record(policy, Category.VPN_VISIBILITY, "LinkProperties.getDnsServers", Mode.RESTRICT, AuditAction.RESTRICTED, Outcome.SUCCEEDED)
                        param.result = kept
                    }
                })
        }
        val hooked = listOf(status.isSuccess, capabilities.isSuccess, copies.isSuccess, dns.isSuccess).count { it }
        return if (hooked == 4) "hooked: $API, $interfaceApi, $CAPABILITIES_API, copies, dns" else "hooked: $API; ${hooked - 1}/3 optional hook groups"
    }
}
