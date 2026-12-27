package com.novalab.hawatch.ha

/**
 * Shared protocol constants and data models for Home Assistant <-> Xiaomi Watch bridge.
 * Transport uses Mi Fitness XMS channel c=20, d=8 (Phone -> Watch), d=9 (Watch -> Phone).
 */
object HaProtocol {
    const val CHANNEL = 20
    const val DATA_TYPE_PHONE_TO_WATCH = 8
    const val DATA_TYPE_WATCH_TO_PHONE = 9

    const val MAX_CHUNK_CHARS = 2400

    const val MSG_GET = "ha_get"
    const val MSG_CALL = "ha_call"
    const val MSG_STATE = "ha_state"
    const val MSG_STATE_CHUNK = "ha_state_chunk"
    const val MSG_ACK = "ha_ack"

    val SUPPORTED_DOMAINS = setOf("climate", "fan", "vacuum", "switch", "light")

    val ALLOWED_SERVICES: Map<String, Set<String>> = mapOf(
        "climate" to setOf("set_temperature", "set_hvac_mode", "turn_on", "turn_off"),
        "fan" to setOf("turn_on", "turn_off", "set_percentage", "set_preset_mode"),
        "purifier" to setOf("turn_on", "turn_off", "set_percentage", "set_preset_mode"),
        "vacuum" to setOf("start", "pause", "return_to_base", "stop"),
        "light" to setOf("toggle"),
        "switch" to setOf("toggle")
    )

    val ALLOWED_HVAC_MODES = setOf("cool", "dry", "fan_only", "fan", "heat", "auto", "heat_cool", "off")
    val ALLOWED_PRESET_TOKENS = setOf(
        "auto", "sleep", "favorite", "fav", "silent", "manual",
        "direct", "direct breeze", "straight", "straight wind", "normal", "nature", "natural", "natural wind"
    )
}

data class AllowedEntity(
    val entityId: String,
    val label: String,
    val kindOverride: String = "",
    val room: String = "",
    val pm25SensorId: String = ""
) {
    val domain: String
        get() = entityId.substringBefore('.', "")

    val effectiveKind: String
        get() = when {
            kindOverride.equals("purifier", ignoreCase = true) -> "purifier"
            else -> domain
        }
}

/**
 * Cached live capabilities read from Home Assistant attributes for each allowed entity.
 * Used to normalize casing, percentage_step, hvac_modes, and preset_modes before calling HA.
 */
data class EntityCapabilities(
    val state: String = "unknown",
    val hvacModes: List<String> = emptyList(),
    val presetModes: List<String> = emptyList(),
    val percentageStep: Double = 1.0,
    val minTemp: Double = 16.0,
    val maxTemp: Double = 30.0,
    val supportedFeatures: Int = 0
)

data class HaDiscoveredEntity(
    val entityId: String,
    val domain: String,
    val friendlyName: String,
    val state: String,
    val selected: Boolean,
    val customLabel: String,
    val isPurifier: Boolean = false,
    val room: String = "",
    val pm25SensorId: String = ""
)

data class WatchStateItem(
    val id: String,
    val n: String,
    val k: String,
    val st: String,
    val v: Any? = null,
    val u: String? = null,
    val rm: String? = null,
    val md: String? = null,
    val pm: Int? = null,
    val ps: Double? = null,
    val pms: List<String>? = null,
    val hms: List<String>? = null,
    val tmn: Int? = null,
    val tmx: Int? = null
)

data class BridgeCommandResult(
    val ok: Boolean,
    val err: String = "",
    val httpCode: Int = 0,
    val responseBody: String = ""
)

/**
 * Phase 2 architecture stub for CCTV / Hikvision / RTSP snapshots via HA camera_proxy.
 * Target contract: resize to <= 240x240 JPEG <= 48 KB, Base64 chunk <= 2,400 chars.
 * Intentionally not wired to UI in v1.
 */
object CameraSnapshotContract {
    const val MSG_REQ = "ha_cam_req"
    const val MSG_CHUNK = "ha_cam_chunk"
    const val MAX_DIMENSION_PX = 240
    const val MAX_JPEG_BYTES = 48 * 1024
    const val MAX_BASE64_CHUNK_CHARS = 2400
}

interface CameraSnapshotProvider {
    suspend fun fetchResizedSnapshotBase64Chunks(entityId: String): List<String>
}
