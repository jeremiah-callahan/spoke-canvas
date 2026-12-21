package io.github.jeremiahcallahan.spokecanvas.protocol

import java.security.MessageDigest

sealed interface ProtocolResult<out T> {
    data class Success<T>(val value: T) : ProtocolResult<T>
    data class Failure(val error: ProtocolError) : ProtocolResult<Nothing>
}

sealed interface ProtocolError {
    data class TooShort(val actualBytes: Int) : ProtocolError
    data object InvalidHeader : ProtocolError
    data class InvalidTrailer(val actualByte: Int) : ProtocolError
    data class LengthMismatch(val expected: Int, val actual: Int) : ProtocolError
    data class BadChecksum(val expected: Int, val actual: Int) : ProtocolError
    data class FrameTooLarge(val claimedBytes: Int, val maxAllowedBytes: Int) : ProtocolError
    data class UnexpectedOpcode(val expected: Int, val actual: Int) : ProtocolError
    data class MalformedPayload(val reason: String) : ProtocolError
}

/**
 * Firmware status/error codes from `com.lemaker.swaglight.utils.Constants` (docs/protocol.md §4).
 */
enum class FirmwareStatus(val code: Int) {
    OK(0x00),
    PHOTO_ID_EXISTS(0x05),
    FLASH_FULL(0x06),
    CHECK_ERROR(0x08),
    OPEN_RES_ERROR(0x09),
    OPEN_NOT_MATCH_CLOSE(0x0A),
    DEVICE_IN_SLEEP(0x0B),
    DEVICE_LOCKED(0x0C),
    UNKNOWN(-1),
    ;

    companion object {
        fun fromCode(code: Int): FirmwareStatus =
            entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

enum class ResourceType(val wireValue: Int) {
    STILL(0),
    GIF(1),
}

enum class TransResChecksumMode {
    /** Standard sum over full payload `buf[4 .. 4 + payloadLen - 1]`. */
    STANDARD,

    /** Legacy APK `Utils.buildTransResForBle` quirk omitting the last 4 chunk bytes. */
    LEGACY_OMIT_LAST_4,
}

object EncryptionPolicy {
    /**
     * Plaintext for `(1, 1)` and `(3, 1)`; AES-128-ECB otherwise (docs/protocol.md §3.2).
     */
    fun requiresEncryption(mainVersion: Int, minVersion: Int): Boolean =
        !((mainVersion == 1 && minVersion == 1) || (mainVersion == 3 && minVersion == 1))
}

@JvmInline
value class ResourceId(val hex: String) {
    init {
        require(hex.length == HEX_LENGTH && hex.all { it in '0'..'9' || it in 'A'..'F' }) {
            "ResourceId must be $HEX_LENGTH uppercase hex characters (32 bytes), got length ${hex.length}"
        }
    }

    fun toBytes(): ByteArray = hexToBytes(hex)

    companion object {
        const val BYTE_LENGTH: Int = 32
        const val HEX_LENGTH: Int = BYTE_LENGTH * 2

        fun fromBytes(bytes: ByteArray): ResourceId {
            require(bytes.size == BYTE_LENGTH) { "Expected $BYTE_LENGTH bytes, got ${bytes.size}" }
            return ResourceId(bytes.toHex())
        }

        fun fromSha256(data: ByteArray): ResourceId {
            val digest = MessageDigest.getInstance("SHA-256").digest(data)
            return fromBytes(digest)
        }
    }
}

data class InitResponse(
    val status: FirmwareStatus,
    val mainVersion: Int,
    val minVersion: Int,
    val maxPdu: Int,
) {
    val requiresEncryption: Boolean
        get() = EncryptionPolicy.requiresEncryption(mainVersion, minVersion)

    val modelLabel: String
        get() = when (mainVersion) {
            1 -> "Swaglight Quad"
            2 -> "Swaglight Duo"
            3 -> "Swaglight Ranger"
            else -> "Unknown (v$mainVersion.$minVersion)"
        }
}

data class DeviceInfo(
    val firstLedOffsetCenter: Int,
    val ledNumPerLightBar: Int,
    val regCovNum: Int,
    val maxFrameCount: Int,
    val batteryMv: Int,
    val isSleeping: Boolean,
    val isLocked: Boolean,
    val remainingCapacity: Int,
    val storedResourceIds: List<ResourceId>,
) {
    val batteryVolts: Float
        get() = batteryMv / 1000f

    /**
     * Maps Quad 2S Li-ion voltage (`6.4V`–`8.2V`, docs/protocol.md §4.1) to 0..100%.
     */
    val batteryPercent: Int
        get() = (((batteryVolts - 6.4f) / (8.2f - 6.4f)) * 100f).toInt().coerceIn(0, 100)

    companion object {
        const val MAX_STORED_SLOTS: Int = 18
    }
}

sealed interface UnsolicitedEvent {
    data object AntiTheftAlarm : UnsolicitedEvent
    data class SpeedTelemetry(val rawSpeedText: String) : UnsolicitedEvent
    data object HallSensorFault : UnsolicitedEvent
}

/**
 * 3-color pairing indicator mapping decoded from `CirclePaint` (docs/protocol.md §2.2):
 * Red=1, Green=2, Blue=3, Black=0.
 */
enum class PairingRingColor(val digit: Char) {
    BLACK('0'),
    RED('1'),
    GREEN('2'),
    BLUE('3'),
    ;

    companion object {
        fun fromDeviceName(name: String?): List<PairingRingColor>? {
            if (name == null) return null
            val suffix = when {
                name.startsWith("Swaglight", ignoreCase = true) -> name.substring(9)
                name.startsWith("Balight", ignoreCase = true) -> name.substring(7)
                else -> return null
            }
            if (suffix.length < 3) return null
            val digits = suffix.take(3)
            val mapped = digits.map { ch -> entries.firstOrNull { it.digit == ch } ?: return null }
            return mapped
        }
    }
}

fun hexToBytes(hex: String): ByteArray {
    val clean = hex.replace(" ", "")
    require(clean.length % 2 == 0) { "Hex string must have even length" }
    return ByteArray(clean.length / 2) { i ->
        clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}

fun ByteArray.toHex(): String = buildString(size * 2) {
    for (b in this@toHex) {
        val v = b.toInt() and 0xFF
        append(HEX_CHARS[v ushr 4])
        append(HEX_CHARS[v and 0x0F])
    }
}

private val HEX_CHARS = charArrayOf(
    '0', '1', '2', '3', '4', '5', '6', '7',
    '8', '9', 'A', 'B', 'C', 'D', 'E', 'F',
)
