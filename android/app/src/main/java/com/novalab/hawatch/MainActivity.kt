package com.novalab.hawatch

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.novalab.hawatch.ha.AllowedEntity
import com.novalab.hawatch.ha.HaApiClient
import com.novalab.hawatch.ha.HaBridgeHandler
import com.novalab.hawatch.ha.HaConfigStore
import com.novalab.hawatch.ha.HaDiscoveredEntity
import com.novalab.hawatch.service.BridgeForegroundService
import com.novalab.hawatch.xms.XiaomiXmsClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var configStore: HaConfigStore
    private lateinit var apiClient: HaApiClient
    private lateinit var xmsClient: XiaomiXmsClient
    private lateinit var bridgeHandler: HaBridgeHandler

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val logs = mutableStateListOf<String>()
    private val xmsStateHolder = mutableStateOf(XiaomiXmsClient.XmsState())
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        appendLog("POST_NOTIFICATIONS -> $granted")
        if (granted && configStore.getForegroundServiceEnabled()) {
            val started = BridgeForegroundService.startSafely(this)
            appendLog("FGS startSafely -> $started")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        configStore = HaConfigStore(this)
        apiClient = HaApiClient(configStore)
        xmsClient = XiaomiXmsClient(this, ::appendLog)
        bridgeHandler = HaBridgeHandler(
            configStore = configStore,
            apiClient = apiClient,
            sendToWatch = { json -> xmsClient.sendMessageUtf8(json) },
            log = ::appendLog
        )

        xmsClient.onStateChanged = { st ->
            runOnUiThread { xmsStateHolder.value = st }
        }
        xmsClient.onMessageFromWatch = { _, payload ->
            scope.launch { bridgeHandler.handleIncomingJson(payload) }
        }

        val sigCheck = xmsClient.inspectOwnSignature()
        appendLog("APK sig count=${sigCheck.signatureCount} validSingle=${sigCheck.validSingleSignature}")
        appendLog("APK SHA-1=${sigCheck.sha1Hex}")
        if (configStore.getForegroundServiceEnabled()) {
            ensureFgsRunning()
        }
        // Best-effort bind on launch
        xmsClient.bind()

        val colorScheme = darkColorScheme(
            primary = Color(0xFF4CA8FF),
            secondary = Color(0xFF34D399),
            tertiary = Color(0xFFA78BFA),
            background = Color(0xFF090B10),
            surface = Color(0xFF131720),
            surfaceVariant = Color(0xFF1B212E),
            onBackground = Color(0xFFF3F6FC),
            onSurface = Color(0xFFF3F6FC)
        )

        setContent {
            MaterialTheme(colorScheme = colorScheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MainScreen(
                        configStore = configStore,
                        apiClient = apiClient,
                        xmsClient = xmsClient,
                        xmsState = xmsStateHolder.value,
                        sigCheck = sigCheck,
                        logs = logs,
                        onSyncNow = {
                            if (xmsStateHolder.value.nodeId.isBlank()) {
                                appendLog("WARN: ยังไม่พบ watch nodeId — รอ tx5 ก่อนซิงก์")
                            } else {
                                scope.launch { bridgeHandler.pushCurrentState() }
                            }
                        },
                        onToggleFgs = { enabled ->
                            configStore.setForegroundServiceEnabled(enabled)
                            if (enabled) ensureFgsRunning() else BridgeForegroundService.stopSafely(this)
                        },
                        onLog = ::appendLog
                    )
                }
            }
        }
    }

    private fun ensureFgsRunning() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val ok = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!ok) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        val started = BridgeForegroundService.startSafely(this)
        appendLog("ForegroundService started=$started")
    }

    private fun appendLog(line: String) {
        val stamped = "[${timeFmt.format(Date())}] $line"
        runOnUiThread {
            logs.add(0, stamped)
            while (logs.size > 60) {
                logs.removeAt(logs.lastIndex)
            }
        }
    }

    override fun onDestroy() {
        xmsClient.onStateChanged = null
        xmsClient.onMessageFromWatch = null
        if (!configStore.getForegroundServiceEnabled()) {
            xmsClient.unbind()
        }
        scope.cancel()
        super.onDestroy()
    }
}

@Composable
private fun MainScreen(
    configStore: HaConfigStore,
    apiClient: HaApiClient,
    xmsClient: XiaomiXmsClient,
    xmsState: XiaomiXmsClient.XmsState,
    sigCheck: XiaomiXmsClient.SignatureCheck,
    logs: List<String>,
    onSyncNow: () -> Unit,
    onToggleFgs: (Boolean) -> Unit,
    onLog: (String) -> Unit
) {
    val uiScope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    var baseUrl by remember { mutableStateOf(configStore.getBaseUrl()) }
    var tokenInput by remember { mutableStateOf("") }
    var hasStoredToken by remember { mutableStateOf(configStore.hasToken()) }
    var allowPrivateHttp by remember { mutableStateOf(configStore.getAllowPrivateHttp()) }
    var fgsEnabled by remember { mutableStateOf(configStore.getForegroundServiceEnabled()) }
    var haStatus by remember {
        mutableStateOf(
            if (configStore.lastDecryptFailed) "⚠️ ถอดรหัส Token ไม่ได้ กรุณาบันทึกใหม่"
            else if (hasStoredToken) "บันทึก Token แบบเข้ารหัสไว้แล้ว"
            else "ยังไม่ตั้งค่า Token"
        )
    }

    val discovered = remember { mutableStateListOf<HaDiscoveredEntity>() }
    var selectedFilter by remember { mutableStateOf("all") }
    var savedCount by remember { mutableStateOf(configStore.getAllowedEntities().size) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_app_logo),
                contentDescription = "HA Watch Bridge Logo",
                modifier = Modifier.size(44.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = "HA Watch Bridge",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Xiaomi Watch · HyperOS/Vela (com.novalab.hawatch) · Mi Fitness XMS",
                    fontSize = 11.sp,
                    color = Color(0xFF9AA4B8)
                )
            }
        }

        // ── 1) Home Assistant Settings ───────────────────────────────────────
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("ตั้งค่า Home Assistant", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("HA Base URL (HTTPS แนะนำ)") },
                    placeholder = { Text("https://ha.example.ts.net:8123") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    label = {
                        Text(
                            if (hasStoredToken) "Long-Lived Token (เว้นว่างเพื่อคงของเดิม)"
                            else "Long-Lived Access Token"
                        )
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("อนุญาต HTTP เฉพาะ LAN / Tailscale", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(
                            if (BuildConfig.ALLOW_PRIVATE_HTTP_BUILD)
                                "Debug build: อนุญาต RFC1918 / 100.64.0.0/10 / .ts.net / .local เท่านั้น"
                            else
                                "Release build: บังคับ HTTPS เท่านั้น (ป้องกัน credential หลุด)",
                            fontSize = 11.sp,
                            color = Color(0xFF9AA4B8)
                        )
                    }
                    Switch(
                        checked = allowPrivateHttp,
                        onCheckedChange = {
                            allowPrivateHttp = it
                            configStore.setAllowPrivateHttp(it)
                        }
                    )
                }

                Text(haStatus, fontSize = 12.sp, color = Color(0xFF93C5FD))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            configStore.setBaseUrl(baseUrl)
                            configStore.setAllowPrivateHttp(allowPrivateHttp)
                            if (tokenInput.isNotBlank()) {
                                val ok = configStore.setToken(tokenInput)
                                hasStoredToken = ok
                                tokenInput = ""
                                if (!ok) {
                                    haStatus = "เข้ารหัส Token ไม่สำเร็จ"
                                    return@Button
                                }
                            }
                            uiScope.launch {
                                haStatus = "กำลังทดสอบ /api/ ..."
                                apiClient.testConnection()
                                    .onSuccess { msg ->
                                        haStatus = "เชื่อมต่อสำเร็จ: $msg"
                                        onLog("HA /api/ OK: $msg")
                                    }
                                    .onFailure { err ->
                                        haStatus = "ล้มเหลว: ${err.message}"
                                        onLog("HA /api/ ERR: ${err.message}")
                                    }
                            }
                        }
                    ) { Text("บันทึก & ทดสอบ") }

                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            configStore.setBaseUrl(baseUrl)
                            configStore.setAllowPrivateHttp(allowPrivateHttp)
                            if (tokenInput.isNotBlank()) {
                                hasStoredToken = configStore.setToken(tokenInput)
                                tokenInput = ""
                            }
                            uiScope.launch {
                                haStatus = "กำลังดึง /api/states ..."
                                apiClient.discoverEntities()
                                    .onSuccess { list ->
                                        discovered.clear()
                                        discovered.addAll(list)
                                        haStatus = "พบ ${list.size} อุปกรณ์ (รองรับ 5 domain)"
                                        onLog("HA discovered ${list.size} entities")
                                    }
                                    .onFailure { err ->
                                        haStatus = "ดึงรายการไม่สำเร็จ: ${err.message}"
                                        onLog("HA /api/states ERR: ${err.message}")
                                    }
                            }
                        }
                    ) { Text("ดึง Entity") }
                }
            }
        }

        // ── 2) Dynamic Entity Allowlist Picker ───────────────────────────────
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "เลือกอุปกรณ์ขึ้นหน้าปัด (Allowlist: $savedCount)",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp
                )
                val filters = listOf("all" to "ทั้งหมด", "climate" to "แอร์", "fan" to "พัดลม", "vacuum" to "ดูดฝุ่น", "light" to "ไฟ", "switch" to "สวิตช์")
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    filters.forEach { (key, label) ->
                        FilterChip(
                            selected = selectedFilter == key,
                            onClick = { selectedFilter = key },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }

                if (discovered.isEmpty()) {
                    Text(
                        "กด \"ดึง Entity\" เพื่อโหลดอุปกรณ์จาก Home Assistant แล้วติ๊กเลือก + ตั้งชื่อสั้นๆ โดยไม่ต้อง build APK ใหม่",
                        fontSize = 12.sp,
                        color = Color(0xFF9AA4B8)
                    )
                } else {
                    discovered.forEachIndexed { idx, item ->
                        if (selectedFilter == "all" || item.domain == selectedFilter) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = item.selected,
                                    onCheckedChange = { checked ->
                                        discovered[idx] = item.copy(selected = checked)
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.entityId, fontSize = 11.sp, color = Color(0xFF9AA4B8))
                                    Text("${item.domain} · ${item.state}", fontSize = 10.sp, color = Color(0xFF6B7280))
                                    if (item.selected) {
                                        OutlinedTextField(
                                            value = item.customLabel,
                                            onValueChange = { v ->
                                                discovered[idx] = item.copy(customLabel = v.take(24))
                                            },
                                            label = { Text("ชื่อบนนาฬิกา") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        OutlinedTextField(
                                            value = item.room,
                                            onValueChange = { v ->
                                                discovered[idx] = item.copy(room = v.take(18))
                                            },
                                            label = { Text("ห้อง (ไม่บังคับ)") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        if (item.domain == "fan") {
                                            Row(
                                                modifier = Modifier.padding(top = 4.dp),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                FilterChip(
                                                    selected = !item.isPurifier,
                                                    onClick = { discovered[idx] = item.copy(isPurifier = false) },
                                                    label = { Text("พัดลม (fan)", fontSize = 11.sp) }
                                                )
                                                FilterChip(
                                                    selected = item.isPurifier,
                                                    onClick = { discovered[idx] = item.copy(isPurifier = true) },
                                                    label = { Text("เครื่องฟอก (purifier)", fontSize = 11.sp) }
                                                )
                                            }
                                            if (item.isPurifier) {
                                                OutlinedTextField(
                                                    value = item.pm25SensorId,
                                                    onValueChange = { v ->
                                                        discovered[idx] = item.copy(pm25SensorId = v.trim())
                                                    },
                                                    label = { Text("PM2.5 Sensor entity_id (ไม่บังคับ)") },
                                                    placeholder = { Text("sensor.air_purifier_pm25") },
                                                    singleLine = true,
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                        }
                                    } else {
                                        Text(item.friendlyName, fontSize = 13.sp)
                                    }
                                }
                            }
                            HorizontalDivider(color = Color(0xFF232A38))
                        }
                    }

                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF14968C)),
                        onClick = {
                            val selected = discovered
                                .filter { it.selected }
                                .map {
                                    AllowedEntity(
                                        entityId = it.entityId,
                                        label = it.customLabel.ifBlank { it.friendlyName },
                                        kindOverride = if (it.domain == "fan" && it.isPurifier) "purifier" else "",
                                        room = it.room,
                                        pm25SensorId = if (it.isPurifier) it.pm25SensorId else ""
                                    )
                                }
                            configStore.setAllowedEntities(selected)
                            savedCount = selected.size
                            onLog("Saved allowlist (${selected.size} entities)")
                            onSyncNow()
                        }
                    ) { Text("บันทึก Allowlist & ซิงก์ไปนาฬิกา") }
                }
            }
        }

        // ── 3) XMS Bridge Status ─────────────────────────────────────────────
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("สถานะ Mi Fitness XMS Bridge", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(
                    "APK SHA-1 (${sigCheck.signatureCount} sig): ${sigCheck.sha1Hex}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (sigCheck.validSingleSignature) Color(0xFF34D399) else Color(0xFFF87171)
                )
                Text("XMS bound: ${xmsState.bound} (ver=${xmsState.xmsVersion}) · status=${XiaomiXmsClient.statusLabel(xmsState.lastStatusCode)}", fontSize = 12.sp)
                Text("Watch node: ${xmsState.nodeId.ifEmpty { "ยังไม่พบ" }} ${xmsState.nodeName}", fontSize = 12.sp)
                Text(".rpk installed: ${xmsState.watchAppInstalled ?: "?"} · appStatus=${xmsState.watchAppStatus ?: "?"}", fontSize = 12.sp)
                Text("data_manager perm: ${xmsState.hasDeviceManagerPerm ?: "?"} · listener(d=9)=${xmsState.messageListenerRegistered}", fontSize = 12.sp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (!xmsState.bound) xmsClient.bind() else xmsClient.refreshNodesAndStatus()
                        }
                    ) { Text(if (!xmsState.bound) "Bind XMS" else "รีเฟรช Node") }
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        enabled = xmsState.bound && xmsState.nodeId.isNotBlank(),
                        onClick = { xmsClient.requestDeviceManagerPermission() }
                    ) { Text("ขอสิทธิ์") }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = xmsState.bound && xmsState.nodeId.isNotBlank(),
                        onClick = { xmsClient.registerMessageListener() }
                    ) { Text("Register d=9") }
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = xmsState.bound && xmsState.nodeId.isNotBlank(),
                        onClick = onSyncNow
                    ) { Text("Sync Now") }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Foreground Service (คงการเชื่อมต่อตอนพับแอป)", fontSize = 12.sp)
                        Text("specialUse · ดัก SecurityException ปลอดภัย", fontSize = 10.sp, color = Color(0xFF9AA4B8))
                    }
                    Switch(
                        checked = fgsEnabled,
                        onCheckedChange = {
                            fgsEnabled = it
                            onToggleFgs(it)
                        }
                    )
                }
            }
        }

        // ── 4) Debug Log Console ─────────────────────────────────────────────
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF0E121A)),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("Log Console (c=20, d=8/9)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                if (logs.isEmpty()) {
                    Text("ยังไม่มี log", fontSize = 11.sp, color = Color(0xFF6B7280))
                } else {
                    logs.take(28).forEach { line ->
                        Text(
                            text = line,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                }
            }
        }
    }
}
