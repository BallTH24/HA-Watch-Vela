package com.novalab.hawatch.ha

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Handles JSON messages from Xiaomi Watch (c=20, d=9) and emits responses (c=20, d=8).
 * Enforces:
 *  - strict entity allowlist (user-selected in HaConfigStore)
 *  - strict service allowlist (climate.*, fan.*, purifier->fan, vacuum.*, light.toggle, switch.toggle)
 *  - capability-aware parameter normalization:
 *      * climate: "fan" -> "fan_only" (matched against live hvac_modes), temp clamped to min_temp..max_temp
 *      * fan/purifier: percentage as Int snapped to HA percentage_step; turn_on fallback when off;
 *        preset_mode matched case-insensitively + alias-aware against live attributes.preset_modes
 *  - full HTTP 4xx/5xx error body logging for instant diagnosis
 *  - chunking <= 2,400 chars when ha_state exceeds single-message budget
 *  - automatic fresh ha_state push immediately after ha_ack ok=true
 */
class HaBridgeHandler(
    private val configStore: HaConfigStore,
    private val apiClient: HaApiClient,
    private val sendToWatch: (String) -> Unit,
    private val log: (String) -> Unit
) {
    private val gson = Gson()
    private val chunkSeq = AtomicInteger(1)

    suspend fun handleIncomingJson(rawJson: String) {
        log("RX d=9: ${rawJson.take(180)}")
        val obj = try {
            val el = JsonParser.parseString(rawJson)
            if (el.isJsonPrimitive && el.asJsonPrimitive.isString) {
                JsonParser.parseString(el.asString).asJsonObject
            } else {
                el.asJsonObject
            }
        } catch (_: Exception) {
            log("ERR: Invalid JSON from watch")
            return
        }

        when (obj.get("t")?.asString) {
            HaProtocol.MSG_GET -> pushCurrentState()
            HaProtocol.MSG_CALL -> handleCall(obj)
            CameraSnapshotContract.MSG_REQ -> {
                log("INFO: Phase 2 camera snapshot requested (not enabled in v1)")
            }
            else -> log("WARN: Unknown message type: ${obj.get("t")?.asString}")
        }
    }

    suspend fun pushCurrentState() {
        val result = apiClient.fetchAllowedWatchStates()
        result.onSuccess { items ->
            val ts = System.currentTimeMillis() / 1000L
            val stateObj = mapOf(
                "t" to HaProtocol.MSG_STATE,
                "ts" to ts,
                "items" to items
            )
            val json = gson.toJson(stateObj)
            emitPossiblyChunked(json)
            log("TX d=8: ha_state (${items.size} items, ${json.length} chars)")
        }.onFailure { err ->
            log("ERR: fetchAllowedWatchStates failed: ${err.message}")
        }
    }

    private suspend fun handleCall(obj: JsonObject) {
        val id = obj.get("id")?.asInt ?: -1
        val domain = obj.get("d")?.asString?.trim()?.lowercase().orEmpty()
        var service = obj.get("s")?.asString?.trim()?.lowercase().orEmpty()
        val entityId = obj.get("e")?.asString?.trim().orEmpty()

        // 1) Entity allowlist check
        val allowedEntry = configStore.getAllowedEntities().firstOrNull { it.entityId == entityId }
        if (entityId.isEmpty() || allowedEntry == null) {
            sendAck(id, false, "not_allowed_entity")
            log("BLOCK: entity '$entityId' not in allowlist")
            return
        }

        // 2) Domain mismatch & service allowlist check
        //    purifier maps to HA's underlying entity domain (typically "fan") when calling HA REST API.
        val entityDomain = allowedEntry.domain
        val validDomain = domain == entityDomain || (domain == "purifier" && allowedEntry.effectiveKind == "purifier")
        val allowedServices = HaProtocol.ALLOWED_SERVICES[domain]
        if (!validDomain || allowedServices == null || service !in allowedServices) {
            sendAck(id, false, "not_allowed_service")
            log("BLOCK: service '$domain.$service' for '$entityId' not allowed")
            return
        }

        // Ensure we have live entity capabilities (percentage_step, preset_modes, hvac_modes)
        val caps = apiClient.getCachedCapabilities(entityId)

        // 3) Validate, snap, and normalize parameters strictly per entity capabilities
        val rawParams = obj.getAsJsonObject("p")
        val sanitizedParams = try {
            validateAndSanitizeParams(entityDomain, service, rawParams, caps)
        } catch (e: IllegalArgumentException) {
            sendAck(id, false, e.message ?: "invalid_param")
            log("BLOCK: invalid param for $entityDomain.$service ($entityId): ${e.message}")
            return
        }

        // Smart fan.set_percentage handling:
        //  - pct == 0 -> fan.turn_off
        //  - entity currently off & pct > 0 -> try fan.turn_on with percentage (atomic!), fallback to set_percentage
        var callParams = sanitizedParams
        var res: BridgeCommandResult
        if (entityDomain == "fan" && service == "set_percentage") {
            val pct = (callParams["percentage"] as? Int) ?: 0
            if (pct <= 0) {
                service = "turn_off"
                callParams = emptyMap()
                res = apiClient.callService(entityDomain, service, entityId, callParams)
            } else if (caps?.state?.equals("off", ignoreCase = true) == true) {
                res = apiClient.callService(entityDomain, "turn_on", entityId, mapOf("percentage" to pct))
                if (!res.ok) {
                    log("WARN: fan.turn_on(pct=$pct) failed (${res.err}); retrying set_percentage")
                    res = apiClient.callService(entityDomain, "set_percentage", entityId, mapOf("percentage" to pct))
                }
            } else {
                res = apiClient.callService(entityDomain, "set_percentage", entityId, mapOf("percentage" to pct))
            }
        } else {
            res = apiClient.callService(entityDomain, service, entityId, callParams)
        }

        if (!res.ok) {
            log("HA ERR $entityDomain.$service $entityId $callParams -> ${res.err} body=${res.responseBody}")
        } else {
            log("CALL $entityDomain.$service $entityId $callParams -> ok=true")
        }

        sendAck(id, res.ok, res.err)

        // 5) Automatically push updated ha_state after ok=true
        if (res.ok) {
            pushCurrentState()
        }
    }

    private fun validateAndSanitizeParams(
        domain: String,
        service: String,
        raw: JsonObject?,
        caps: EntityCapabilities?
    ): Map<String, Any> {
        val out = linkedMapOf<String, Any>()
        when (domain to service) {
            "climate" to "set_temperature" -> {
                val t = raw?.get("temperature")?.takeIf { !it.isJsonNull }?.asDouble
                    ?: throw IllegalArgumentException("missing_temperature")
                val minT = caps?.minTemp ?: 16.0
                val maxT = caps?.maxTemp ?: 30.0
                val clamped = t.coerceIn(minT, maxT)
                out["temperature"] = if (clamped % 1.0 == 0.0) clamped.toInt() else clamped
            }
            "climate" to "set_hvac_mode" -> {
                val requested = raw?.get("hvac_mode")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase()
                    ?: throw IllegalArgumentException("missing_hvac_mode")
                val resolved = resolveHvacMode(requested, caps?.hvacModes.orEmpty())
                out["hvac_mode"] = resolved
            }
            "fan" to "set_percentage" -> {
                val rawEl = raw?.get("percentage")?.takeIf { !it.isJsonNull }
                    ?: throw IllegalArgumentException("missing_percentage")
                val rawPct = rawEl.asDouble.roundToInt().coerceIn(0, 100)
                val step = caps?.percentageStep ?: 1.0
                val snapped = snapPercentageToStep(rawPct, step)
                out["percentage"] = snapped // Always Int!
            }
            "fan" to "set_preset_mode" -> {
                val requested = raw?.get("preset_mode")?.takeIf { !it.isJsonNull }?.asString?.trim()
                    ?: throw IllegalArgumentException("missing_preset_mode")
                val resolved = resolvePresetMode(requested, caps?.presetModes.orEmpty())
                    ?: throw IllegalArgumentException("invalid_preset_mode($requested)")
                out["preset_mode"] = resolved
            }
            else -> {
                // turn_on, turn_off, toggle, start, pause, return_to_base, stop take no extra params
            }
        }
        return out
    }

    private fun snapPercentageToStep(pct: Int, step: Double): Int {
        if (pct <= 0) return 0
        if (pct >= 100) return 100
        if (!step.isFinite() || step <= 1.0) return pct
        val steps = (pct / step).roundToInt()
        val snapped = (steps * step).roundToInt().coerceIn(0, 100)
        return snapped
    }

    private fun resolveHvacMode(requestedLower: String, liveModes: List<String>): String {
        val normalized = if (requestedLower == "fan") "fan_only" else requestedLower
        if (liveModes.isNotEmpty()) {
            liveModes.firstOrNull { it.equals(normalized, ignoreCase = true) }?.let { return it }
            if (normalized == "fan_only") {
                liveModes.firstOrNull { it.equals("fan", ignoreCase = true) }?.let { return it }
            }
            throw IllegalArgumentException("unsupported_hvac_mode($normalized)")
        }
        if (normalized !in HaProtocol.ALLOWED_HVAC_MODES) {
            throw IllegalArgumentException("invalid_hvac_mode($normalized)")
        }
        return normalized
    }

    private fun resolvePresetMode(requested: String, liveModes: List<String>): String? {
        val reqLower = requested.lowercase()
        if (liveModes.isNotEmpty()) {
            // 1) Exact case-insensitive match against real HA attributes.preset_modes
            liveModes.firstOrNull { it.equals(requested, ignoreCase = true) }?.let { return it }

            // 2) Alias group match against real HA preset_modes
            val aliases = presetAliasesFor(reqLower)
            for (alias in aliases) {
                liveModes.firstOrNull { it.equals(alias, ignoreCase = true) }?.let { return it }
                liveModes.firstOrNull { it.lowercase().contains(alias) }?.let { return it }
            }
            return null
        }

        // No live capabilities cached yet — allow only safe known preset tokens
        return requested.takeIf { reqLower in HaProtocol.ALLOWED_PRESET_TOKENS }
    }

    private fun presetAliasesFor(lower: String): List<String> = when {
        lower.contains("dir") || lower.contains("straight") || lower.contains("normal") ->
            listOf("direct breeze", "direct", "straight wind", "straight", "normal", "standard")
        lower.contains("nat") ->
            listOf("natural wind", "nature", "natural", "breeze")
        lower.contains("sleep") || lower.contains("silent") ->
            listOf("sleep", "silent", "night")
        lower.contains("fav") || lower.contains("manual") ->
            listOf("favorite", "fav", "manual", "custom")
        lower.contains("auto") ->
            listOf("auto", "smart")
        else -> listOf(lower)
    }

    private fun sendAck(id: Int, ok: Boolean, err: String) {
        val ack = mapOf(
            "t" to HaProtocol.MSG_ACK,
            "id" to id,
            "ok" to ok,
            "err" to err
        )
        sendToWatch(gson.toJson(ack))
    }

    private fun emitPossiblyChunked(fullJson: String) {
        if (fullJson.length <= HaProtocol.MAX_CHUNK_CHARS) {
            sendToWatch(fullJson)
            return
        }
        val sliceSize = 2000
        val chunks = fullJson.chunked(sliceSize)
        val cid = chunkSeq.getAndIncrement().toString()
        chunks.forEachIndexed { idx, part ->
            val envelope = mapOf(
                "t" to HaProtocol.MSG_STATE_CHUNK,
                "cid" to cid,
                "i" to idx,
                "n" to chunks.size,
                "data" to part
            )
            sendToWatch(gson.toJson(envelope))
        }
    }
}
