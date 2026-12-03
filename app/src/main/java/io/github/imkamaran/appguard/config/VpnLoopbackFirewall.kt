package io.github.imkamaran.appguard.config

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class LoopbackEndpoint(val address: String, val port: Int) {
    init {
        require(address == "::1" || IPV4.matches(address) && address.split('.').all { it.toInt() <= 255 })
        require(port in 1..65535)
    }

    companion object {
        private val IPV4 = Regex("127(?:\\.(?:0|[1-9][0-9]{0,2})){3}")
    }
}

/** App-owned rules only. Callers must resolve package UIDs in the correct user and reject shared UIDs. */
internal object VpnLoopbackFirewall {
    private val lock = Mutex()
    private val uidField = Regex("(?:^|\\s)uid:([0-9]+)(?=\\s|$)")
    /** Both protocols are blocked per endpoint, so one rule pair covers TCP proxies and WireGuard tunnels. */
    private val PROTOCOLS = setOf("tcp", "udp")
    private val SOCKET_STATES = setOf("LISTEN", "UNCONN")
    private val WILDCARD_HOSTS = setOf("0.0.0.0", "::", "*")
    private val LOOPBACK = listOf("127.0.0.1", "::1")

    suspend fun discover(clientUid: Int): Result<Set<LoopbackEndpoint>> = run {
        appUid(clientUid)
        val tcp = parseListeners(root("ss -ltn -e"), clientUid)
        tcp + parseListeners(root("ss -lun -e"), clientUid)
    }

    /** Replaces this UID's rules, including matches for packets of already-established TCP flows. */
    suspend fun apply(targetUid: Int, endpoints: Set<LoopbackEndpoint>): Result<Unit> = run {
        appUid(targetUid)
        applyRules(targetUid, endpoints)
    }

    /** Makes the installed rules match [desired] exactly, removing rules of UIDs that are gone. */
    suspend fun reconcile(desired: Map<Int, Set<LoopbackEndpoint>>): Result<Unit> = run {
        desired.keys.forEach(::appUid)
        val installed = installedUids()
        for (uid in installed - desired.keys) applyRules(uid, emptySet())
        for ((uid, endpoints) in desired) applyRules(uid, endpoints)
    }

    private fun applyRules(targetUid: Int, endpoints: Set<LoopbackEndpoint>) {
        require(endpoints.size <= 128) { "Too many loopback endpoints" }
        val v4 = Table("iptables", targetUid)
        val v6 = Table("ip6tables", targetUid)
        val before4 = v4.snapshot()
        val before6 = v6.snapshot()
        try {
            v4.replace(before4, endpoints.filterNot { it.address == "::1" }.toSet())
            v6.replace(before6, endpoints.filter { it.address == "::1" }.toSet())
        } catch (failure: Exception) {
            for ((table, before) in listOf(v6 to before6, v4 to before4)) {
                try {
                    table.replace(table.snapshot(), before.endpoints)
                } catch (rollback: Exception) {
                    failure.addSuppressed(rollback)
                }
            }
            if (failure.suppressed.isNotEmpty()) throw IllegalStateException("Firewall update and rollback failed; inspect the rules", failure)
            throw failure
        }
    }

    suspend fun remove(targetUid: Int): Result<Unit> = apply(targetUid, emptySet())

    private fun installedUids(): Set<Int> = buildSet {
        for (tool in listOf("iptables", "ip6tables")) {
            for (line in root("$tool -w 5 -S").lineSequence()) {
                val name = line.trim().removePrefix("-N AGVPN_")
                if (name != line.trim()) name.toIntOrNull()?.let { add(it) }
            }
        }
    }

    internal fun parseListeners(output: String, uid: Int): Set<LoopbackEndpoint> = buildSet {
        val lines = output.lineSequence().filter { it.isNotBlank() }.iterator()
        check(lines.hasNext() && lines.next().trimStart().startsWith("State")) { "Unexpected ss output" }
        while (lines.hasNext()) {
            val line = lines.next().trim()
            val columns = line.split(Regex("\\s+"), limit = 6)
            if (columns.size < 5 || columns[0] !in SOCKET_STATES) continue
            val owner = uidField.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (owner != uid) continue
            val local = columns[3]
            val port = local.substringAfterLast(':', "").toIntOrNull() ?: continue
            // A wildcard listener is reachable on loopback too, which is the address the rules target.
            // Java sockets bound to 127.0.0.1 show up as IPv4-mapped IPv6 ([::ffff:127.0.0.1]).
            val host = local.substringBeforeLast(':').removeSurrounding("[", "]").substringBefore('%')
                .removePrefix("::ffff:")
            val addresses = if (host in WILDCARD_HOSTS) LOOPBACK else listOf(host)
            for (address in addresses) {
                val endpoint = try { LoopbackEndpoint(address, port) } catch (_: IllegalArgumentException) { continue }
                add(endpoint)
            }
        }
    }

    private fun appUid(uid: Int) {
        require(uid >= 0 && uid % 100_000 in 10_000..19_999) { "Expected a regular Android application UID" }
    }

    private suspend fun <T> run(block: () -> T): Result<T> = withContext(Dispatchers.IO) {
        lock.withLock { runCatching(block) }
    }

    private data class Snapshot(val exists: Boolean, val endpoints: Set<LoopbackEndpoint>, val complete: Boolean)

    private class Table(private val tool: String, uid: Int) {
        private val chain = "AGVPN_$uid"
        private val jump = "-o lo -m owner --uid-owner $uid -j $chain"
        private val ipv6 = tool == "ip6tables"

        private fun reject(protocol: String): String = when {
            protocol == "tcp" -> "tcp-reset"
            ipv6 -> "icmp6-port-unreachable"
            else -> "icmp-port-unreachable"
        }

        fun snapshot(): Snapshot {
            val rules = root("$tool -w 5 -S").lineSequence().map(String::trim).toList()
            val references = rules.filter { it.endsWith(" -j $chain") || it.endsWith(" -g $chain") }
            val exists = "-N $chain" in rules
            check(references == if (exists) listOf("-A OUTPUT $jump") else emptyList()) { "Unexpected firewall chain references: $chain" }
            val parsed = rules.filter { it.startsWith("-A $chain ") }.map { rule ->
                val match = CHECK_RULE.matchEntire(rule.removePrefix("-A $chain ")) ?: error("Unexpected rule in $chain")
                val (address, prefix, protocol, port, target) = match.destructured
                val endpoint = LoopbackEndpoint(address, port.toInt())
                check((endpoint.address == "::1") == ipv6 && prefix == if (ipv6) "128" else "32")
                check(target == reject(protocol)) { "Unexpected reject target in $chain" }
                endpoint to protocol
            }
            val byEndpoint = parsed.groupBy({ it.first }, { it.second })
            check(!exists || byEndpoint.isNotEmpty()) { "Unexpected empty firewall chain: $chain" }
            return Snapshot(
                exists = exists,
                endpoints = byEndpoint.keys,
                complete = byEndpoint.values.all { it.size == PROTOCOLS.size && it.toSet() == PROTOCOLS },
            )
        }

        fun replace(before: Snapshot, endpoints: Set<LoopbackEndpoint>) {
            if (before.endpoints == endpoints && before.complete) return
            val transaction = buildString {
                appendLine("*filter")
                if (before.exists) {
                    appendLine("-D OUTPUT $jump")
                    appendLine("-F $chain")
                    appendLine("-X $chain")
                }
                if (endpoints.isNotEmpty()) {
                    appendLine("-N $chain")
                    for (endpoint in endpoints.sortedWith(compareBy({ it.address }, { it.port }))) {
                        for (protocol in PROTOCOLS) {
                            appendLine("-A $chain -d ${endpoint.address} -p $protocol -m $protocol --dport ${endpoint.port} -j REJECT --reject-with ${reject(protocol)}")
                        }
                    }
                    appendLine("-I OUTPUT 1 $jump")
                }
                appendLine("COMMIT")
            }
            root("${tool}-restore -w 5 --noflush <<'AGVPN_RULES'\n${transaction}AGVPN_RULES")
            check(snapshot().endpoints == endpoints) { "Firewall update could not be verified" }
        }
    }

    private val CHECK_RULE =
        Regex("-d ([0-9a-f:.]+)/(32|128) -p (tcp|udp) -m \\3 --dport ([0-9]+) -j REJECT --reject-with (\\S+)")

    private fun root(command: String): String {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val output = StringBuilder()
        val reader = thread(isDaemon = true) {
            runCatching {
                process.inputStream.bufferedReader().use { stream ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        if (output.length < 1_000_000) output.append(buffer, 0, count)
                    }
                }
            }
        }
        try {
            check(process.waitFor(15, TimeUnit.SECONDS)) { "Timed out waiting for root command" }
            reader.join(1_000)
            check(!reader.isAlive && output.length < 1_000_000) { "Root command output incomplete" }
            check(process.exitValue() == 0) { output.toString().trim().take(500).ifBlank { "Root command failed: ${process.exitValue()}" } }
            return output.toString()
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }
}
