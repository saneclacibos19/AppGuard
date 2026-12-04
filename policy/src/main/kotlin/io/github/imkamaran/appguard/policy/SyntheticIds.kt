package io.github.imkamaran.appguard.policy

import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.serialization.Serializable

private val buildToken = Regex("[A-Za-z0-9._,\\-]{1,64}")

private fun String.isBuildText(max: Int = 64): Boolean =
    isNotBlank() && length <= max && this == trim() && all { it.code in 0x20..0x7e }

/**
 * Deterministic synthetic identifiers. The same (package, seed) always yields the same value, so
 * an app sees a stable identity across calls and process restarts until the user rotates the seed.
 */
object SyntheticIds {
    /** Real ANDROID_ID values (API 26+) are 64-bit numbers rendered as 16 lowercase hex digits. */
    val ANDROID_ID_FORMAT = Regex("^[0-9a-f]{16}$")
    val SEED_FORMAT = Regex("^[0-9a-f]{32}$")

    fun newSeed(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.toHex()
    }

    fun isValidSeed(seed: String): Boolean = SEED_FORMAT.matches(seed)

    fun androidId(packageName: String, seed: String): String {
        require(isValidSeed(seed)) { "invalid seed" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("appguard/android_id/v1|$packageName|$seed".toByteArray(Charsets.UTF_8))
        var id = digest.copyOf(8).toHex()
        // An all-zero id is never handed out by Android; vanishingly unlikely, but keep the contract.
        if (id == "0000000000000000") id = "0000000000000001"
        return id
    }

    fun isValidAndroidId(value: String): Boolean = ANDROID_ID_FORMAT.matches(value)

    /** A router-style network name (unquoted), e.g. "TP-Link_3F2A". */
    fun wifiSsid(packageName: String, seed: String): String {
        val d = digest("wifi_ssid", packageName, seed)
        val prefix = SSID_PREFIXES[(d[0].toInt() and 0xff) % SSID_PREFIXES.size]
        return prefix + d.copyOfRange(1, 3).toHex().uppercase()
    }

    /** 32 stable bytes for MediaDrm's "deviceUniqueId", so DRM keeps working with a fixed identity. */
    fun deviceUniqueId(packageName: String, seed: String): ByteArray = digest("device_unique_id", packageName, seed)

    /** A unicast, globally administered access-point MAC in Android's "aa:bb:cc:dd:ee:ff" form. */
    fun wifiBssid(packageName: String, seed: String): String {
        val d = digest("wifi_bssid", packageName, seed).copyOf(6)
        d[0] = (d[0].toInt() and 0xfc).toByte()
        return d.toHex().chunked(2).joinToString(":")
    }

    private fun digest(kind: String, packageName: String, seed: String): ByteArray {
        require(isValidSeed(seed)) { "invalid seed" }
        return MessageDigest.getInstance("SHA-256").digest("appguard/$kind/v1|$packageName|$seed".toByteArray(Charsets.UTF_8))
    }

    private val SSID_PREFIXES = listOf("TP-Link_", "NETGEAR", "Linksys", "ASUS_", "HUAWEI-", "Vodafone-", "FRITZ!Box ", "eero-")

    private fun ByteArray.toHex(): String {
        val out = StringBuilder(size * 2)
        for (b in this) {
            val v = b.toInt() and 0xff
            out.append(HEX[v ushr 4]).append(HEX[v and 0x0f])
        }
        return out.toString()
    }

    private val HEX = "0123456789abcdef".toCharArray()
}

/**
 * The parts of android.os.Build that describe one shipped build rather than the device. They are
 * kept together with the device fields so a simulated identity cannot mix, say, a Pixel build id
 * with a Samsung fingerprint.
 */
@Serializable
data class BuildProfile(
    /** Build.ID — also what Build.DISPLAY shows for a released build. */
    val id: String,
    /** Build.VERSION.INCREMENTAL (there is no Build.INCREMENTAL). */
    val incremental: String,
    /** Build.TAGS, e.g. "release-keys". */
    val tags: String,
    /** Build.TYPE, e.g. "user". */
    val type: String,
    /** Build.HOST: the build machine name the platform reports. */
    val host: String,
    /** Build.USER: the account the build ran as. */
    val user: String,
    /** Build.SOC_MODEL (Android 12+); null when the platform has no such field. */
    val socModel: String?,
) {
    fun isWellFormed(): Boolean = listOf(id, incremental, tags, type).all(buildToken::matches) &&
        host.isBuildText() && user.isBuildText() && (socModel == null || socModel.isBuildText(32))
}

/**
 * Internally consistent device identities for android.os.Build: one table per profile, so every
 * field an app reads comes from the same build record.
 */
@Serializable
data class DeviceProfile(
    val id: String,
    val label: String,
    val manufacturer: String,
    val brand: String,
    val model: String,
    val device: String,
    val product: String,
    val build: BuildProfile,
    val board: String = device,
    val hardware: String = device,
) {
    fun isWellFormed(): Boolean = listOf(brand, device, product).all(buildToken::matches) &&
        listOf(manufacturer, model, board, hardware).all { it.isBuildText() } && build.isWellFormed()

    /**
     * The platform's own fingerprint shape, composed from this profile alone:
     * brand/product/device:release/id/incremental:type/tags.
     */
    fun fingerprint(release: String): String =
        "$brand/$product/$device:$release/${build.id}/${build.incremental}:${build.type}/${build.tags}"

    /** DISPLAY follows the modelled build, not the device's real one. */
    val display: String get() = build.id

}

object DeviceProfiles {
    const val DEFAULT_ID = "pixel_7"
    const val THIS_PHONE_ID = "this_phone"

    /** Normalize OEM values that cannot be represented in the editable build fields. */
    fun thisPhone(profile: DeviceProfile): DeviceProfile {
        fun token(value: String) = value.trim().map { if (it.toString().matches(buildToken)) it else '_' }
            .joinToString("").take(64).ifEmpty { "unknown" }
        fun text(value: String, max: Int = 64) = value.filter { it.code in 0x20..0x7e }
            .trim().take(max).trimEnd().ifEmpty { "unknown" }
        val build = profile.build
        return profile.copy(
            id = THIS_PHONE_ID, label = "",
            manufacturer = text(profile.manufacturer), brand = token(profile.brand), model = text(profile.model),
            device = token(profile.device), product = token(profile.product),
            board = text(profile.board), hardware = text(profile.hardware),
            build = build.copy(id = token(build.id), incremental = token(build.incremental),
                tags = token(build.tags), type = token(build.type), host = text(build.host), user = text(build.user),
                socModel = build.socModel?.let { text(it, 32) }),
        )
    }

    val ALL: List<DeviceProfile> = listOf(
        DeviceProfile(
            "pixel_7", "Google Pixel 7", "Google", "google", "Pixel 7", "panther", "panther",
            BuildProfile("UQ1A.240205.002", "11224170", "release-keys", "user", "abfarm-release-240205", "android-build", "Tensor G2"),
        ),
        DeviceProfile(
            "pixel_8", "Google Pixel 8", "Google", "google", "Pixel 8", "shiba", "shiba",
            BuildProfile("UQ1A.240205.004", "11224170", "release-keys", "user", "abfarm-release-240205", "android-build", "Tensor G3"),
        ),
        DeviceProfile(
            "galaxy_s23", "Samsung Galaxy S23", "samsung", "samsung", "SM-S911B", "dm1q", "dm1qxxx",
            BuildProfile("BP2A.250705.001", "S911BXXS6DXF1", "release-keys", "user", "BuildHost2", "dpi", "SM8550"),
        ),
        DeviceProfile(
            "galaxy_a54", "Samsung Galaxy A54 5G", "samsung", "samsung", "SM-A546B", "a54x", "a54xnseea",
            BuildProfile("BP2A.250705.001", "A546BXXS9DXF2", "release-keys", "user", "BuildHost3", "dpi", "s5e8835"),
        ),
        DeviceProfile(
            "moto_g54", "Motorola moto g54 5G", "motorola", "motorola", "moto g54 5G", "cancunf", "cancunf_g",
            BuildProfile("U1TCS34.54-18-2", "18-2", "release-keys", "user", "build-host", "hudsoncm", "MT6833"),
        ),
    )

    fun byId(id: String): DeviceProfile? = ALL.firstOrNull { it.id == id }
}

/** A mobile carrier as TelephonyManager reports it: MCC+MNC, display name and ISO country. */
data class CarrierProfile(val id: String, val label: String, val mccMnc: String, val name: String, val countryIso: String) {
    /** MCC, the first three digits of [mccMnc], as ServiceState and the cell identity int getters report it. */
    val mcc: Int get() = mccMnc.take(3).toInt()

    /** MNC, the digits after the MCC, as the cell identity int getters report it. */
    val mnc: Int get() = mccMnc.drop(3).toInt()

    /** MCC as the cell identity getMccString getter reports it. */
    val mccString: String get() = mccMnc.take(3)

    /** MNC as the cell identity getMncString getter reports it. */
    val mncString: String get() = mccMnc.drop(3)

    fun isWellFormed(): Boolean =
        mccMnc.length in 5..6 && mccMnc.all { it.isDigit() } && name.isNotBlank() && countryIso.length == 2 && countryIso.all { it in 'a'..'z' }
}

object CarrierProfiles {
    const val DEFAULT_ID = "tmobile_us"

    val ALL: List<CarrierProfile> = listOf(
        CarrierProfile("tmobile_us", "T-Mobile (US)", "310260", "T-Mobile", "us"),
        CarrierProfile("verizon_us", "Verizon (US)", "311480", "Verizon", "us"),
        CarrierProfile("vodafone_uk", "Vodafone (UK)", "23415", "Vodafone UK", "gb"),
        CarrierProfile("telekom_de", "Telekom (Germany)", "26201", "Telekom.de", "de"),
        CarrierProfile("orange_fr", "Orange (France)", "20801", "Orange F", "fr"),
    )

    fun byId(id: String): CarrierProfile? = ALL.firstOrNull { it.id == id }
}
