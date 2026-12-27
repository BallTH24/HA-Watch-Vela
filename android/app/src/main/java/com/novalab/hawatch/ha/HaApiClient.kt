package com.novalab.hawatch.ha

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.novalab.hawatch.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Home Assistant REST API client with strict HTTPS default and two-layer private-HTTP guard:
 *  (a) user explicitly enabled "allow private HTTP" toggle in HaConfigStore (and debug build), AND
 *  (b) target host is strictly RFC1918, Tailscale CGNAT 100.64.0.0/10, *.ts.net, *.local, or loopback.
 */
class HaApiClient(
    private val configStore: HaConfigStore
) {
    private val gson = Gson()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val capsCache = ConcurrentHashMap<String, EntityCapabilities>()

    fun getCachedCapabilities(entityId: String): EntityCapabilities? = capsCache[entityId]

    private val client = OkHttpClient.Builder()
        .connectTimeout(3200, TimeUnit.MILLISECONDS)
        .readTimeout(3600, TimeUnit.MILLISECONDS)
        .writeTimeout(3200, TimeUnit.MILLISECONDS)
        .callTimeout(3800, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()

    sealed class ValidationResult {
        data class Ok(val normalizedBaseUrl: String) : ValidationResult()
        data class Error(val message: String) : ValidationResult()
    }

    fun validateBaseUrl(rawUrl: String, allowPrivateHttpToggle: Boolean): ValidationResult {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ValidationResult.Error("กรุณากรอก HA Base URL")

        val parsed = trimmed.toHttpUrlOrNull()
            ?: return ValidationResult.Error("URL ไม่ถูกต้อง (ตัวอย่าง https://ha.example.ts.net)")

        if (parsed.scheme.equals("https", ignoreCase = true)) {
            return ValidationResult.Ok(trimmed)
        }

        if (!parsed.scheme.equals("http", ignoreCase = true)) {
            return ValidationResult.Error("รองรับเฉพาะ https:// หรือ http:// (LAN/Tailscale) เท่านั้น")
        }

        if (!BuildConfig.ALLOW_PRIVATE_HTTP_BUILD) {
            return ValidationResult.Error(
                "Release build บังคับ HTTPS เท่านั้น — กรุณาใช้ HTTPS (เช่น Tailscale Serve) หรือติดตั้ง debug build สำหรับ HTTP ใน LAN"
            )
        }

        if (!allowPrivateHttpToggle) {
            return ValidationResult.Error("ยังไม่ได้เปิดสวิตช์อนุญาต HTTP (เฉพาะ LAN/Tailscale)")
        }

        if (!isPrivateOrTailscaleHost(parsed.host)) {
            return ValidationResult.Error(
                "ปฏิเสธ public HTTP: อนุญาตเฉพาะ RFC1918, 100.64.0.0/10 (Tailscale), *.ts.net, *.local หรือ loopback"
            )
        }

        return ValidationResult.Ok(trimmed)
    }

    private fun isPrivateOrTailscaleHost(hostRaw: String): Boolean {
        val host = hostRaw.lowercase().trimEnd('.')
        if (host.isEmpty()) return false
        if (host == "localhost" || host.endsWith(".ts.net") || host.endsWith(".local")) {
            return true
        }
        // Parse literal IPv4 without DNS lookup so we don't block the UI thread or leak queries.
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }) {
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            // 127.0.0.0/8 loopback
            if (a == 127) return true
            // 10.0.0.0/8 RFC1918
            if (a == 10) return true
            // 172.16.0.0/12 RFC1918
            if (a == 172 && b in 16..31) return true
            // 192.168.0.0/16 RFC1918
            if (a == 192 && b == 168) return true
            // 100.64.0.0/10 Tailscale / CGNAT
            if (a == 100 && b in 64..127) return true
            return false
        }
        // Check literal IPv6 loopback / unique local address
        if (host.contains(':')) {
            return try {
                val addr = InetAddress.getByName(host)
                addr.isLoopbackAddress || (addr !is Inet4Address && addr.address[0].toInt() and 0xFE == 0xFC)
            } catch (_: Exception) {
                false
            }
        }
        return false
    }

    private fun buildAuthorizedRequest(path: String, postBodyJson: String? = null): Result<Request> {
        val baseUrl = configStore.getBaseUrl()
        val token = configStore.getToken()
        if (token.isBlank()) {
            val msg = if (configStore.lastDecryptFailed) "decrypt_failed" else "no_token"
            return Result.failure(IllegalStateException(msg))
        }
        val check = validateBaseUrl(baseUrl, configStore.getAllowPrivateHttp())
        if (check is ValidationResult.Error) {
            return Result.failure(IllegalStateException(check.message))
        }
        val normalized = (check as ValidationResult.Ok).normalizedBaseUrl
        val url = "$normalized$path"
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
        if (postBodyJson != null) {
            builder.post(postBodyJson.toRequestBody(jsonMedia))
        } else {
            builder.get()
        }
        return Result.success(builder.build())
    }

    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        val req = buildAuthorizedRequest("/api/").getOrElse { return@withContext Result.failure(it) }
        try {
            client.newCall(req).execute().use { res ->
                val body = res.body.string()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${res.code}"))
                }
                val msg = try {
                    JsonParser.parseString(body).asJsonObject.get("message")?.asString ?: "API running."
                } catch (_: Exception) {
                    "HTTP ${res.code}"
                }
                Result.success(msg)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchRawStates(): Result<JsonArray> = withContext(Dispatchers.IO) {
        val req = buildAuthorizedRequest("/api/states").getOrElse { return@withContext Result.failure(it) }
        try {
            client.newCall(req).execute().use { res ->
                val body = res.body.string()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${res.code}"))
                }
                val arr = JsonParser.parseString(body).asJsonArray
                Result.success(arr)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun discoverEntities(): Result<List<HaDiscoveredEntity>> = withContext(Dispatchers.IO) {
        val arr = fetchRawStates().getOrElse { return@withContext Result.failure(it) }
        val existing = configStore.getAllowedEntities().associateBy { it.entityId }
        val out = mutableListOf<HaDiscoveredEntity>()
        for (el in arr) {
            if (!el.isJsonObject) continue
            val obj = el.asJsonObject
            val entityId = obj.get("entity_id")?.asString ?: continue
            val domain = entityId.substringBefore('.', "")
            if (domain !in HaProtocol.SUPPORTED_DOMAINS) continue
            val state = obj.get("state")?.asString ?: "unknown"
            val attrs = obj.getAsJsonObject("attributes")
            val friendly = attrs?.get("friendly_name")?.asString?.takeIf { it.isNotBlank() } ?: entityId
            val saved = existing[entityId]
            val looksLikePurifier = domain == "fan" && (
                entityId.contains("purifier", ignoreCase = true) ||
                    entityId.contains("zhimi", ignoreCase = true) ||
                    entityId.contains("airp", ignoreCase = true) ||
                    friendly.contains("purifier", ignoreCase = true) ||
                    friendly.contains("เครื่องฟอก", ignoreCase = true)
                )
            out += HaDiscoveredEntity(
                entityId = entityId,
                domain = domain,
                friendlyName = friendly,
                state = state,
                selected = saved != null,
                customLabel = saved?.label ?: friendly.take(18),
                isPurifier = saved?.effectiveKind == "purifier" || (saved == null && looksLikePurifier),
                room = saved?.room.orEmpty(),
                pm25SensorId = saved?.pm25SensorId.orEmpty()
            )
        }
        out.sortWith(compareBy({ it.domain }, { it.friendlyName.lowercase() }))
        Result.success(out)
    }

    suspend fun fetchAllowedWatchStates(): Result<List<WatchStateItem>> = withContext(Dispatchers.IO) {
        val allowed = configStore.getAllowedEntities()
        if (allowed.isEmpty()) return@withContext Result.success(emptyList())
        val neededIds = HashSet<String>()
        allowed.forEach { entry ->
            neededIds += entry.entityId
            if (entry.pm25SensorId.isNotBlank()) neededIds += entry.pm25SensorId
        }
        val arr = fetchRawStates().getOrElse { return@withContext Result.failure(it) }

        val byId = HashMap<String, JsonObject>()
        for (el in arr) {
            if (!el.isJsonObject) continue
            val obj = el.asJsonObject
            val eid = obj.get("entity_id")?.asString ?: continue
            if (eid in neededIds) {
                byId[eid] = obj
            }
        }

        val items = allowed.map { entry ->
            val obj = byId[entry.entityId]
            if (obj == null) {
                WatchStateItem(
                    id = entry.entityId,
                    n = entry.label,
                    k = entry.effectiveKind,
                    st = "unavailable",
                    rm = entry.room.ifBlank { null }
                )
            } else {
                val pmSensorObj = entry.pm25SensorId.takeIf { it.isNotBlank() }?.let { byId[it] }
                toWatchStateItem(entry, obj, pmSensorObj)
            }
        }
        Result.success(items)
    }

    private fun toWatchStateItem(
        entry: AllowedEntity,
        obj: JsonObject,
        pmSensorObj: JsonObject?
    ): WatchStateItem {
        val state = obj.get("state")?.asString ?: "unknown"
        val attrs = obj.getAsJsonObject("attributes")
        val kind = entry.effectiveKind

        val hvacModes = attrs?.getAsJsonArray("hvac_modes")
            ?.mapNotNull { el -> el.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotEmpty() } }
            ?: emptyList()
        val presetModes = attrs?.getAsJsonArray("preset_modes")
            ?.mapNotNull { el -> el.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotEmpty() } }
            ?: emptyList()
        val pctStepRaw = attrs?.get("percentage_step")?.takeIf { !it.isJsonNull }?.asDouble ?: 1.0
        val pctStep = if (pctStepRaw.isFinite() && pctStepRaw > 0.0) pctStepRaw else 1.0
        val minTemp = attrs?.get("min_temp")?.takeIf { !it.isJsonNull }?.asDouble ?: 16.0
        val maxTemp = attrs?.get("max_temp")?.takeIf { !it.isJsonNull }?.asDouble ?: 30.0
        val supportedFeatures = attrs?.get("supported_features")?.takeIf { !it.isJsonNull }?.asInt ?: 0

        capsCache[entry.entityId] = EntityCapabilities(
            state = state,
            hvacModes = hvacModes,
            presetModes = presetModes,
            percentageStep = pctStep,
            minTemp = minTemp,
            maxTemp = maxTemp,
            supportedFeatures = supportedFeatures
        )

        var v: Any? = null
        var u: String? = null
        var md: String? = null
        var pm: Int? = null
        var ps: Double? = null
        var pms: List<String>? = null
        var hms: List<String>? = null
        var tmn: Int? = null
        var tmx: Int? = null
        when (kind) {
            "climate" -> {
                val targetTemp = attrs?.get("temperature")?.takeIf { !it.isJsonNull }?.asDouble
                val currTemp = attrs?.get("current_temperature")?.takeIf { !it.isJsonNull }?.asDouble
                val t = targetTemp ?: currTemp
                if (t != null) {
                    v = if (t % 1.0 == 0.0) t.toInt() else t
                    u = "°C"
                }
                if (hvacModes.isNotEmpty()) hms = hvacModes.take(8)
                tmn = minTemp.roundToInt()
                tmx = maxTemp.roundToInt()
            }
            "fan" -> {
                val pct = attrs?.get("percentage")?.takeIf { !it.isJsonNull }?.asDouble?.roundToInt()
                if (pct != null) {
                    v = pct.coerceIn(0, 100)
                    u = "%"
                }
                md = attrs?.get("preset_mode")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
                if (pctStep > 1.0) ps = (pctStep * 10.0).roundToInt() / 10.0
                if (presetModes.isNotEmpty()) pms = presetModes.take(6)
            }
            "purifier" -> {
                md = attrs?.get("preset_mode")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
                val sensorVal = pmSensorObj?.get("state")?.takeIf { !it.isJsonNull }?.asString?.toDoubleOrNull()
                val attrVal = attrs?.get("pm25")?.takeIf { !it.isJsonNull }?.asDouble
                    ?: attrs?.get("pm2_5")?.takeIf { !it.isJsonNull }?.asDouble
                val resolved = sensorVal ?: attrVal
                if (resolved != null && resolved >= 0.0) {
                    pm = resolved.toInt().coerceIn(0, 999)
                }
                if (presetModes.isNotEmpty()) pms = presetModes.take(6)
            }
            "vacuum" -> {
                val batt = attrs?.get("battery_level")?.takeIf { !it.isJsonNull }?.asInt
                if (batt != null) {
                    v = batt.coerceIn(0, 100)
                    u = "%"
                }
            }
        }
        return WatchStateItem(
            id = entry.entityId,
            n = entry.label,
            k = kind,
            st = state,
            v = v,
            u = u,
            rm = entry.room.ifBlank { null },
            md = md,
            pm = pm,
            ps = ps,
            pms = pms,
            hms = hms,
            tmn = tmn,
            tmx = tmx
        )
    }

    suspend fun callService(
        domain: String,
        service: String,
        entityId: String,
        params: Map<String, Any>
    ): BridgeCommandResult = withContext(Dispatchers.IO) {
        val body = JsonObject()
        body.addProperty("entity_id", entityId)
        for ((k, v) in params) {
            when (v) {
                is Int -> body.addProperty(k, v)
                is Long -> body.addProperty(k, v)
                is Double -> if (v % 1.0 == 0.0) body.addProperty(k, v.toInt()) else body.addProperty(k, v)
                is Number -> body.addProperty(k, v)
                is Boolean -> body.addProperty(k, v)
                is String -> body.addProperty(k, v)
            }
        }
        val path = "/api/services/$domain/$service"
        val req = buildAuthorizedRequest(path, gson.toJson(body))
            .getOrElse { return@withContext BridgeCommandResult(false, it.message ?: "no_config") }
        try {
            client.newCall(req).execute().use { res ->
                val respText = try {
                    res.body.string()
                } catch (_: Exception) {
                    ""
                }
                if (res.isSuccessful) {
                    BridgeCommandResult(true, "", res.code, respText.take(240))
                } else {
                    val concise = extractHaErrorMessage(respText).take(90)
                    val msg = if (concise.isNotBlank()) "HTTP ${res.code}: $concise" else "HTTP ${res.code}"
                    BridgeCommandResult(false, msg, res.code, respText.take(360))
                }
            }
        } catch (e: Exception) {
            BridgeCommandResult(false, e.message ?: "network_error")
        }
    }

    private fun extractHaErrorMessage(body: String): String {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return ""
        return try {
            val obj = JsonParser.parseString(trimmed).asJsonObject
            obj.get("message")?.asString ?: trimmed
        } catch (_: Exception) {
            trimmed
        }
    }
}
