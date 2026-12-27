package com.novalab.hawatch.xms

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Raw IBinder wrapper verified line-by-line against:
 *   1) Mi Fitness Global 3.60.0i jadx (fpe.java, f4u.java, bje/ake/zje/uhe/vhe/kme/cje/woe/voe/uoe/toe/xoe.java)
 *   2) xms-wearable-lib_1.4_release.aar (javap -c com.xiaomi.xms.wearable.b$a$a & Parcelables)
 *
 * Key verified wire facts:
 *  - NO packageName is sent on ANY tx! Mi Fitness reads caller via Binder.getCallingUid().
 *    The first String on tx 2,3,4,6,7,8,9,10,11,12,13,15,16,17,18 is watch `did` (nodeId).
 *  - tx 5 (getConnectedNodes) takes ONLY INodeCallback (bje) -> callback tx=1 returns List<Node>.
 *  - tx 2 (checkPermission) takes (did, Parcelable Permission, IPermissionCheckCallback ake).
 *    Permission.DEVICE_MANAGER wire string is "data_manager". Callback tx=1(bool), tx=2(Status).
 *  - tx 4 (requestPermissions) takes (did, Permission[] via writeTypedArray, IPermissionCallback zje).
 *    Callback tx=1(Permission[]), tx=2(Status).
 *  - tx 6 (isWearAppInstalled) takes (did, IWearAppInstalledCallback woe). tx=1(bool), tx=2(Status).
 *  - tx 11 (sendMessage) takes (did, byte[], IMessageCallback uhe). Callback tx=1(Status).
 *  - tx 12 (registerMessageListener) takes (did, IMessageListener vhe, IMessageCallback uhe).
 *    IMessageListener tx=1(did, byte[]); IMessageCallback tx=1(Status).
 *  - tx 13 (unregisterMessageListener) takes (did, IMessageCallback uhe).
 *  - tx 14 (registerServiceConnected) takes ONLY kme (IServiceConnectedListener).
 *    Server calls writeNoException() synchronously; kme.c1() callback arrives as ONEWAY tx=1.
 *  - tx 15 (sendNotification) takes (did, NotificationData, INotifyCallback cje). Callback tx=2(Status)!
 *  - tx 16 (getWatchAppStatus) takes (did, IWatchAppStatusResult voe). tx=1(int), tx=2(Status).
 *  - tx 17 (registerWatchAppStatusListener) takes (did, IWatchAppStatusListener uoe, IWatchAppStatusCallback toe).
 *    uoe tx=1(did, int); toe tx=2(Status)!
 *  - tx 18 (unregisterWatchAppStatusListener) takes (did, IWatchAppStatusCallback toe). toe tx=2(Status)!
 */
class XiaomiXmsClient(
    private val context: Context,
    private val onLog: (String) -> Unit
) {
    companion object {
        const val MI_FITNESS_PKG = "com.xiaomi.wearable"
        const val XMS_ACTION = "com.xiaomi.wearable.XMS_WEARABLE_SERVICE"
        const val DESCRIPTOR = "com.xiaomi.xms.wearable.IWearableInterface"

        const val PERM_DEVICE_MANAGER = "data_manager"
        const val PERM_NOTIFY = "notify"

        // Transaction codes verified in fpe.java
        const val TX_GET_VERSION = 1
        const val TX_CHECK_PERMISSION = 2
        const val TX_CHECK_PERMISSIONS = 3
        const val TX_REQUEST_PERMISSIONS = 4
        const val TX_GET_CONNECTED_NODES = 5
        const val TX_IS_WEAR_APP_INSTALLED = 6
        const val TX_LAUNCH_WEAR_APP = 7
        const val TX_QUERY = 8
        const val TX_SUBSCRIBE = 9
        const val TX_UNSUBSCRIBE = 10
        const val TX_SEND_MESSAGE = 11
        const val TX_REGISTER_MESSAGE_LISTENER = 12
        const val TX_UNREGISTER_MESSAGE_LISTENER = 13
        const val TX_REGISTER_SERVICE_CONNECTED = 14
        const val TX_SEND_NOTIFICATION = 15
        const val TX_GET_WATCH_APP_STATUS = 16
        const val TX_REGISTER_WATCH_APP_STATUS_LISTENER = 17
        const val TX_UNREGISTER_WATCH_APP_STATUS_LISTENER = 18

        // Exact callback descriptors verified from jadx
        private const val CB_NODE_DESC = "com.xiaomi.xms.wearable.node.INodeCallback" // bje
        private const val CB_PERM_CHECK_DESC = "com.xiaomi.xms.wearable.auth.IPermissionCheckCallback" // ake
        private const val CB_PERM_REQ_DESC = "com.xiaomi.xms.wearable.auth.IPermissionCallback" // zje
        private const val CB_APP_INSTALLED_DESC = "com.xiaomi.xms.wearable.node.IWearAppInstalledCallback" // woe
        private const val CB_APP_LAUNCHED_DESC = "com.xiaomi.xms.wearable.node.IWearAppLaunchedCallback" // xoe
        private const val CB_MESSAGE_CB_DESC = "com.xiaomi.xms.wearable.message.IMessageCallback" // uhe
        private const val CB_MESSAGE_LISTENER_DESC = "com.xiaomi.xms.wearable.message.IMessageListener" // vhe
        private const val CB_SERVICE_CONNECTED_DESC = "com.xiaomi.xms.wearable.IServiceConnectedListener" // kme
        private const val CB_NOTIFY_DESC = "com.xiaomi.xms.wearable.notify.INotifyCallback" // cje
        private const val CB_APP_STATUS_RESULT_DESC = "com.xiaomi.xms.wearable.appstatus.IWatchAppStatusResult" // voe
        private const val CB_APP_STATUS_LISTENER_DESC = "com.xiaomi.xms.wearable.appstatus.IWatchAppStatusListener" // uoe
        private const val CB_APP_STATUS_CB_DESC = "com.xiaomi.xms.wearable.appstatus.IWatchAppStatusCallback" // toe

        // Confirmed XMS status codes (from Status.class)
        const val STATUS_SUCCESS = 0
        const val STATUS_CANCELLED = -1
        const val STATUS_TIMEOUT = -2
        const val STATUS_INTERRUPTED = -3
        const val STATUS_DISCONNECTED = -4
        const val STATUS_PACKAGE_NOT_INSTALLED = -5
        const val STATUS_SIGNATURE_VERIFY_FAILED = -6
        const val STATUS_PERMISSION_DENIED = -7
        const val STATUS_APP_NOT_INSTALLED = -8

        fun statusLabel(code: Int): String = when (code) {
            STATUS_SUCCESS -> "SUCCESS(0)"
            STATUS_CANCELLED -> "CANCELLED(-1)"
            STATUS_TIMEOUT -> "TIMEOUT(-2)"
            STATUS_INTERRUPTED -> "INTERRUPTED(-3)"
            STATUS_DISCONNECTED -> "DISCONNECTED(-4)"
            STATUS_PACKAGE_NOT_INSTALLED -> "PACKAGE_NOT_INSTALLED(-5)"
            STATUS_SIGNATURE_VERIFY_FAILED -> "SIGNATURE_VERIFY_FAILED(-6)"
            STATUS_PERMISSION_DENIED -> "PERMISSION_DENIED(-7)"
            STATUS_APP_NOT_INSTALLED -> "APP_NOT_INSTALLED(-8)"
            else -> "CODE($code)"
        }
    }

    data class SignatureCheck(
        val validSingleSignature: Boolean,
        val signatureCount: Int,
        val sha1Hex: String,
        val sha1Bytes: ByteArray?
    )

    data class XmsState(
        val bound: Boolean = false,
        val xmsVersion: Int = -1,
        val nodeId: String = "",
        val nodeName: String = "",
        val watchAppInstalled: Boolean? = null,
        val watchAppStatus: Int? = null,
        val hasDeviceManagerPerm: Boolean? = null,
        val lastStatusCode: Int = STATUS_DISCONNECTED,
        val messageListenerRegistered: Boolean = false
    )

    @Volatile
    private var remote: IBinder? = null

    @Volatile
    var state: XmsState = XmsState()
        private set

    var onStateChanged: ((XmsState) -> Unit)? = null
    var onMessageFromWatch: ((nodeId: String, payloadUtf8: String) -> Unit)? = null

    // Strong references so ART GC never collects live Binder callbacks
    private var serviceConnectedStub: Binder? = null
    private var messageListenerStub: Binder? = null
    private var watchAppStatusListenerStub: Binder? = null
    private val inFlightCallbacks = CopyOnWriteArraySet<Binder>()

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remote = service
            onLog("XMS bound: ${name?.flattenToShortString()}")
            updateState { it.copy(bound = service != null, lastStatusCode = STATUS_SUCCESS) }
            if (service != null) {
                val ver = getVersion()
                updateState { it.copy(xmsVersion = ver) }
                onLog("XMS version=$ver")
                registerServiceConnected()
                // Strictly query connected nodes FIRST; only call tx2/tx6/tx16/tx17 after non-empty nodeId arrives!
                refreshNodesAndStatus()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
            onLog("XMS disconnected")
            updateState {
                it.copy(
                    bound = false,
                    nodeId = "",
                    nodeName = "",
                    messageListenerRegistered = false,
                    lastStatusCode = STATUS_DISCONNECTED
                )
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            remote = null
            onLog("XMS binding died")
            updateState {
                it.copy(
                    bound = false,
                    nodeId = "",
                    nodeName = "",
                    messageListenerRegistered = false,
                    lastStatusCode = STATUS_DISCONNECTED
                )
            }
        }
    }

    private fun updateState(transform: (XmsState) -> XmsState) {
        val next = transform(state)
        state = next
        onStateChanged?.invoke(next)
    }

    /**
     * Creates a Binder stub with proper descriptor attachment so queryLocalInterface(),
     * getInterfaceDescriptor(), and INTERFACE_TRANSACTION all match Mi Fitness asInterface().
     */
    private fun makeCallbackStub(
        descriptor: String,
        oneway: Boolean = false,
        handle: (code: Int, data: Parcel, reply: Parcel?) -> Boolean
    ): Binder {
        return object : Binder() {
            init {
                val self = this
                attachInterface(IInterface { self }, descriptor)
            }

            override fun getInterfaceDescriptor(): String = descriptor

            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code == INTERFACE_TRANSACTION) {
                    reply?.writeString(descriptor)
                    return true
                }
                return try {
                    val handled = handle(code, data, reply)
                    if (!handled) {
                        super.onTransact(code, data, reply, flags)
                    } else {
                        if (!oneway) {
                            // Caller may have already written reply; guard in handler
                        }
                        true
                    }
                } catch (e: Exception) {
                    onLog("CB err ($descriptor tx=$code): ${e.message}")
                    if (!oneway) reply?.writeException(e)
                    true
                }
            }
        }
    }

    private fun readStatus(data: Parcel): Int {
        return if (data.readInt() != 0) data.readInt() else STATUS_CANCELLED
    }

    private fun writePermission(data: Parcel, permWireName: String) {
        // Parcelable Permission: writeInt(1) + Permission.writeToParcel (single writeString)
        data.writeInt(1)
        data.writeString(permWireName)
    }

    private fun writePermissionArray(data: Parcel, perms: Array<String>) {
        // Matches Parcel.writeTypedArray(Permission[], 0) read by createTypedArray(Permission.CREATOR)
        data.writeInt(perms.size)
        for (p in perms) {
            data.writeInt(1)
            data.writeString(p)
        }
    }

    /**
     * Computes raw 20-byte SHA-1 of signatures[0].toByteArray() exactly the way Mi Fitness checks it,
     * and enforces signatures.size == 1.
     */
    fun inspectOwnSignature(): SignatureCheck {
        return try {
            val pm = context.packageManager
            val pkg = context.packageName
            val sigArray = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                val si = info.signingInfo
                when {
                    si == null -> emptyArray()
                    si.hasMultipleSigners() -> si.apkContentsSigners
                    else -> si.signingCertificateHistory
                }
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures ?: emptyArray()
            }

            if (sigArray.isEmpty()) {
                SignatureCheck(false, 0, "NO_SIGNATURE", null)
            } else {
                val digest = MessageDigest.getInstance("SHA-1").digest(sigArray[0].toByteArray())
                val hex = digest.joinToString("") { "%02x".format(it) }
                SignatureCheck(
                    validSingleSignature = sigArray.size == 1,
                    signatureCount = sigArray.size,
                    sha1Hex = hex,
                    sha1Bytes = digest
                )
            }
        } catch (e: Exception) {
            SignatureCheck(false, -1, "ERR:${e.message}", null)
        }
    }

    fun isMiFitnessInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(MI_FITNESS_PKG, 0)
        true
    } catch (_: Exception) {
        false
    }

    fun bind(): Boolean {
        if (!isMiFitnessInstalled()) {
            onLog("ERR: $MI_FITNESS_PKG not installed")
            updateState { it.copy(lastStatusCode = STATUS_PACKAGE_NOT_INSTALLED) }
            return false
        }
        val sig = inspectOwnSignature()
        if (!sig.validSingleSignature) {
            onLog("WARN: APK signature count=${sig.signatureCount} (must be 1!)")
            updateState { it.copy(lastStatusCode = STATUS_SIGNATURE_VERIFY_FAILED) }
        }
        val intent = Intent(XMS_ACTION).apply {
            setPackage(MI_FITNESS_PKG)
        }
        return try {
            val ok = context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            onLog("bindService($XMS_ACTION) -> $ok")
            ok
        } catch (e: Exception) {
            onLog("ERR: bindService failed: ${e.message}")
            false
        }
    }

    fun unbind() {
        unregisterMessageListener()
        unregisterWatchAppStatusListener()
        try {
            context.unbindService(serviceConnection)
        } catch (_: Exception) {
            // ignore
        }
        remote = null
        serviceConnectedStub = null
        updateState {
            it.copy(
                bound = false,
                nodeId = "",
                nodeName = "",
                messageListenerRegistered = false
            )
        }
    }

    // tx = 1: int getVersion()
    fun getVersion(): Int {
        val b = remote ?: return -1
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            b.transact(TX_GET_VERSION, data, reply, 0)
            reply.readException()
            reply.readInt()
        } catch (e: Exception) {
            onLog("tx1 getVersion err: ${e.message}")
            -1
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    // tx = 14: void registerServiceConnected(kme)
    // fpe.java reads ONLY kme (no packageName) and writes noException; kme.c1() arrives oneway tx=1.
    fun registerServiceConnected() {
        val b = remote ?: return
        val stub = makeCallbackStub(CB_SERVICE_CONNECTED_DESC, oneway = true) { code, data, _ ->
            if (code == 1) {
                data.enforceInterface(CB_SERVICE_CONNECTED_DESC)
                onLog("tx14 kme.c1() serviceConnected confirmed")
                true
            } else {
                false
            }
        }
        serviceConnectedStub = stub

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeStrongBinder(stub)
            b.transact(TX_REGISTER_SERVICE_CONNECTED, data, reply, 0)
            reply.readException()
            onLog("tx14 registerServiceConnected OK")
        } catch (e: Exception) {
            onLog("tx14 err: ${e.message}")
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    // tx = 5: void getConnectedNodes(INodeCallback bje)
    // Takes NO arguments except bje binder! Callback tx=1 delivers List<Node>.
    fun refreshNodesAndStatus() {
        val b = remote ?: run {
            onLog("WARN: tx5 skipped (XMS not bound)")
            return
        }
        lateinit var cb: Binder
        cb = makeCallbackStub(CB_NODE_DESC) { code, data, reply ->
            if (code == 1) {
                data.enforceInterface(CB_NODE_DESC)
                val count = data.readInt()
                var firstId = ""
                var firstName = ""
                if (count > 0) {
                    for (i in 0 until count) {
                        val nonNull = data.readInt()
                        if (nonNull != 0) {
                            val id = data.readString().orEmpty()
                            val name = data.readString().orEmpty()
                            if (firstId.isEmpty() && id.isNotEmpty()) {
                                firstId = id
                                firstName = name
                            }
                        }
                    }
                }
                reply?.writeNoException()
                inFlightCallbacks.remove(cb)
                onLog("tx5 bje.f2 count=$count id='$firstId' name='$firstName'")
                updateState {
                    it.copy(
                        nodeId = firstId,
                        nodeName = firstName,
                        lastStatusCode = if (firstId.isNotEmpty()) STATUS_SUCCESS else STATUS_DISCONNECTED
                    )
                }
                // STRICT GATE: only query tx2 / tx6 / tx16 / tx17 once tx5 returns a non-empty nodeId!
                if (firstId.isNotEmpty()) {
                    checkDeviceManagerPermission(firstId)
                    checkWearAppInstalled(firstId)
                    getWatchAppStatus(firstId)
                    registerWatchAppStatusListener(firstId)
                } else {
                    onLog("INFO: no connected watch node yet (skipping tx2/tx6/tx16/tx17)")
                }
                true
            } else {
                false
            }
        }
        inFlightCallbacks.add(cb)

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeStrongBinder(cb)
            b.transact(TX_GET_CONNECTED_NODES, data, reply, 0)
            reply.readException()
            onLog("tx5 getConnectedNodes dispatched")
        } catch (e: Exception) {
            inFlightCallbacks.remove(cb)
            onLog("tx5 err: ${e.message}")
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    // tx = 2: void checkPermission(String did, Permission perm, IPermissionCheckCallback ake)
    fun checkDeviceManagerPermission(nodeId: String = state.nodeId) {
        checkPermission(PERM_DEVICE_MANAGER, nodeId)
    }

    fun checkPermission(permWireName: String, nodeId: String = state.nodeId) {
        val b = remote ?: return
        if (nodeId.isBlank()) {
            onLog("WARN: tx2 skipped (no watch nodeId)")
            return
        }
        lateinit var cb: Binder
        cb = makeCallbackStub(CB_PERM_CHECK_DESC) { code, data, reply ->
            when (code) {
                1 -> { // ake.p6(boolean granted)
                    data.enforceInterface(CB_PERM_CHECK_DESC)
                    val granted = data.readInt() != 0
                    reply?.writeNoException()
                    inFlightCallbacks.remove(cb)
                    onLog("tx2 ake.p6($permWireName) -> granted=$granted")
                    if (permWireName == PERM_DEVICE_MANAGER) {
                        updateState { it.copy(hasDeviceManagerPerm = granted) }
                    }
                    true
                }
                2 -> { // ake.a(Status)
                    data.enforceInterface(CB_PERM_CHECK_DESC)
                    val status = readStatus(data)
                    reply?.writeNoException()
                    inFlightCallbacks.remove(cb)
                    onLog("tx2 ake.a($permWireName) -> ${statusLabel(status)}")
                    updateState {
                        it.copy(
                            hasDeviceManagerPerm = if (permWireName == PERM_DEVICE_MANAGER) false else it.hasDeviceManagerPerm,
                            lastStatusCode = status
                        )
                    }
                    true
                }
                else -> false
            }
        }
        inFlightCallbacks.add(cb)

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(nodeId)
            writePermission(data, permWireName)
            data.writeStrongBinder(cb)
            b.transact(TX_CHECK_PERMISSION, data, reply, 0)
            reply.readException()
            onLog("tx2 checkPermission($nodeId, $permWireName) dispatched")
        } catch (e: Exception) {
            inFlightCallbacks.remove(cb)
            onLog("tx2 err: ${e.message}")
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    // tx = 4: void requestPermissions(String did, Permission[] perms, IPermissionCallback zje)
    fun requestDeviceManagerPermission(nodeId: String = state.nodeId, onResult: (Int) -> Unit = {}) {
        val b = remote ?: run {
            onLog("WARN: tx4 skipped (XMS not bound)")
            onResult(STATUS_DISCONNECTED)
            return
        }
        if (nodeId.isBlank()) {
            onLog("WARN: tx4 skipped (no watch nodeId — wait for tx5)")
            onResult(STATUS_DISCONNECTED)
            return
        }
        lateinit var cb: Binder
        cb = makeCallbackStub(CB_PERM_REQ_DESC) { code, data, reply ->
            when (code) {
                1 -> { // zje.D(Permission[] granted)
                    data.enforceInterface(CB_PERM_REQ_DESC)
                    val len = data.readInt()
                    val grantedNames = mutableListOf<String>()
                    if (len > 0) {
                        for (i in 0 until len) {
                            if (data.readInt() != 0) {
                                grantedNames += data.readString().orEmpty()
                            }
                        }
                    }
                    reply?.writeNoException()
                    inFlightCallbacks.remove(cb)
                    val ok = grantedNames.contains(PERM_DEVICE_MANAGER)
                    onLog("tx4 zje.D granted=$grantedNames")
                    updateState {
                        it.copy(
                            hasDeviceManagerPerm = ok,
                            lastStatusCode = if (ok) STATUS_SUCCESS else STATUS_PERMISSION_DENIED
                        )
                    }
                    onResult(if (ok) STATUS_SUCCESS else STATUS_PERMISSION_DENIED)
                    true
                }
                2 -> { // zje.a(Status)
                    data.enforceInterface(CB_PERM_REQ_DESC)
                    val status = readStatus(data)
                    reply?.writeNoException()
                    inFlightCallbacks.remove(cb)
                    onLog("tx4 zje.a -> ${statusLabel(status)}")
                    updateState {
                        it.copy(
                            hasDeviceManagerPerm = false,
                            lastStatusCode = status
                        )
                    }
                    onResult(status)
                    true
                }
                else -> false
            }
        }
        inFlightCallbacks.add(cb)

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(nodeId)
            writePermissionArray(data, arrayOf(PERM_DEVICE_MANAGER))
            data.writeStrongBinder(cb)
            b.transact(TX_REQUEST_PERMISSIONS, data, reply, 0)
            reply.readException()
            onLog("tx4 requestPermissions($nodeId, [$PERM_DEVICE_MANAGER]) dispatched")
        } catch (e: Exception) {
            inFlightCallbacks.remove(cb)
            onLog("tx4 err: ${e.message}")
            onResult(STATUS_INTERRUPTED)
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    // tx = 6: void isWearAppInstalled(String did, IWearAppInstalledCallback woe)
    fun checkWearAppInstalled(nodeId: String = state.nodeId) {
        val b = remote ?: return
        if (nodeId.isBlank()) {
            onLog("WARN: tx6 skipped (no watch nodeId)")
            return
        }
        lateinit var cb: Binder
        cb = makeCallbackStub(CB_APP_INSTALLED_DESC) { code, data, reply ->
            when (code) {
                1 -> { // woe.K3(boolean installed)
                    data.enforceInterface(CB_APP_INSTALLED_DESC)
                    val installed = data.readInt() != 0
                    reply?.writeNoException()
                    inFlightCallbacks.remove(cb)
                    onLog("tx6 woe.K3 installed=$installed")
                    updateState { it.copy(watchAppInstalled = installed) }
                    true
                }
                2 -> { // woe.a(Status)
                    data.enforceInterface(CB_APP_INSTALLED_DESC)
                    val status = readStatus(data)
                    reply?.writeNoException()
                    inFlightCallbacks.remove(cb)
                    onLog("tx6 woe.a -> ${statusLabel(status)}")
                    updateState { it.copy(lastStatusCode = status) }
                    true
                }
                else -> false
            }
        }
        inFlightCallbacks.add(cb)

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(nodeId)
            data.writeStrongBinder(cb)
            b.transact(TX_IS_WEAR_APP_INSTALLED, data, reply, 0)
            reply.readException()
        } catch (e: Exception) {
            inFlightCallbacks.remove(cb)
            onLog("tx6 err: ${e.message}")
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    // tx = 16: void getWatchAppStatus(String did, IWatchAppStatusResult voe)
    fun getWatchAppStatus(nodeId: String = state.nodeId) {
        val b = remote ?: return
        if (nodeId.isBlank()) return
        lateinit var cb: Binder
        cb = makeCallbackStub(CB_APP_STATUS_RESULT_DESC) { code, data, reply ->
            when (code) {
                1 -> { // voe.onResult(int status)
                    data.enforceInterface(CB_APP_STATUS_RESULT_DESC)
                    val appStatus = data.readInt()
                    reply?.writeNoException()
                    inFlightCallbacks.remove(cb)
                    onLog("tx16 voe.onResult appStatus=$appStatus")
                    updateState { it.copy(watchAppStatus = appStatus) }
                    true
                }
                2 -> { // voe.a(Status)
                    data.enforceInterface(CB_APP_STATUS_RESULT_DESC)
                    val status = readStatus(data)
                    reply?.writeNoException()
                    inFlightCallbacks.remove(cb)
                    onLog("tx16 voe.a -> ${statusLabel(status)}")
                    updateState { it.copy(lastStatusCode = status) }
                    true
                }
                else -> false
            }
        }
        inFlightCallbacks.add(cb)

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(nodeId)
            data.writeStrongBinder(cb)
            b.transact(TX_GET_WATCH_APP_STATUS, data, reply, 0)
            reply.readException()
        } catch (e: Exception) {
            inFlightCallbacks.remove(cb)
            onLog("tx16 err: ${e.message}")
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    // tx = 17: void registerWatchAppStatusListener(String did, uoe listener, toe cb)
    // Trap confirmed: toe.X2(Status) arrives on tx = 2!
    fun registerWatchAppStatusListener(nodeId: String = state.nodeId) {
        val b = remote ?: return
        if (nodeId.isBlank()) return
        val listener = makeCallbackStub(CB_APP_STATUS_LISTENER_DESC) { code, data, reply ->
            if (code == 1) { // uoe.l4(String did, int status)
                data.enforceInterface(CB_APP_STATUS_LISTENER_DESC)
                val did = data.readString().orEmpty()
                val appStatus = data.readInt()
                reply?.writeNoException()
                onLog("tx17 uoe.l4($did) appStatus=$appStatus")
                updateState { it.copy(watchAppStatus = appStatus) }
                true
            } else {
                false
            }
        }
        watchAppStatusListenerStub = listener

        lateinit var cb: Binder
        cb = makeCallbackStub(CB_APP_STATUS_CB_DESC) { code, data, reply ->
            if (code == 2) { // TRAP: toe.X2 arrives on tx=2!
                data.enforceInterface(CB_APP_STATUS_CB_DESC)
                val status = readStatus(data)
                reply?.writeNoException()
                inFlightCallbacks.remove(cb)
                onLog("tx17 toe.X2(tx=2) -> ${statusLabel(status)}")
                true
            } else {
                false
            }
        }
        inFlightCallbacks.add(cb)

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(nodeId)
            data.writeStrongBinder(listener)
            data.writeStrongBinder(cb)
            b.transact(TX_REGISTER_WATCH_APP_STATUS_LISTENER, data, reply, 0)
            reply.readException()
        } catch (e: Exception) {
            inFlightCallbacks.remove(cb)
            onLog("tx17 err: ${e.message}")
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    // tx = 18: void unregisterWatchAppStatusListener(String did, toe cb)
    private fun unregisterWatchAppStatusListener() {
        val b = remote ?: return
        val nodeId = state.nodeId
        if (nodeId.isBlank()) {
            watchAppStatusListenerStub = null
            return
        }
        lateinit var cb: Binder
        cb = makeCallbackStub(CB_APP_STATUS_CB_DESC) { code, data, reply ->
            if (code == 2) {
                data.enforceInterface(CB_APP_STATUS_CB_DESC)
                readStatus(data)
                reply?.writeNoException()
                inFlightCallbacks.remove(cb)
                true
            } else {
                false
            }
        }
        inFlightCallbacks.add(cb)

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(nodeId)
            data.writeStrongBinder(cb)
            b.transact(TX_UNREGISTER_WATCH_APP_STATUS_LISTENER, data, reply, 0)
            reply.readException()
        } catch (_: Exception) {
            inFlightCallbacks.remove(cb)
        } finally {
            reply.recycle()
            data.recycle()
            watchAppStatusListenerStub = null
        }
    }

    // tx = 12: void registerMessageListener(String did, IMessageListener vhe, IMessageCallback uhe)
    fun registerMessageListener(nodeId: String = state.nodeId): Boolean {
        val b = remote ?: run {
            onLog("WARN: tx12 skipped (XMS not bound)")
            return false
        }
        if (nodeId.isBlank()) {
            onLog("WARN: tx12 skipped (no watch nodeId — wait for tx5)")
            return false
        }
        val listener = makeCallbackStub(CB_MESSAGE_LISTENER_DESC) { code, data, reply ->
            if (code == 1) { // vhe.P(String did, byte[] msg)
                data.enforceInterface(CB_MESSAGE_LISTENER_DESC)
                val srcNode = data.readString().orEmpty()
                val bytes = data.createByteArray()
                reply?.writeNoException()
                if (bytes != null && bytes.isNotEmpty()) {
                    val payload = String(bytes, Charsets.UTF_8)
                    onMessageFromWatch?.invoke(srcNode, payload)
                }
                true
            } else {
                false
            }
        }
        messageListenerStub = listener

        lateinit var cb: Binder
        cb = makeCallbackStub(CB_MESSAGE_CB_DESC) { code, data, reply ->
            if (code == 1) { // uhe.x4(Status)
                data.enforceInterface(CB_MESSAGE_CB_DESC)
                val status = readStatus(data)
                reply?.writeNoException()
                inFlightCallbacks.remove(cb)
                val ok = status == STATUS_SUCCESS
                onLog("tx12 uhe.x4 -> ${statusLabel(status)}")
                updateState {
                    it.copy(
                        messageListenerRegistered = ok,
                        lastStatusCode = status
                    )
                }
                true
            } else {
                false
            }
        }
        inFlightCallbacks.add(cb)

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(nodeId)
            data.writeStrongBinder(listener)
            data.writeStrongBinder(cb)
            b.transact(TX_REGISTER_MESSAGE_LISTENER, data, reply, 0)
            reply.readException()
            onLog("tx12 registerMessageListener($nodeId) dispatched")
            true
        } catch (e: Exception) {
            inFlightCallbacks.remove(cb)
            onLog("tx12 err: ${e.message}")
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    // tx = 13: void unregisterMessageListener(String did, IMessageCallback uhe)
    fun unregisterMessageListener() {
        val b = remote ?: return
        val nodeId = state.nodeId
        if (nodeId.isBlank() || messageListenerStub == null) {
            messageListenerStub = null
            return
        }
        lateinit var cb: Binder
        cb = makeCallbackStub(CB_MESSAGE_CB_DESC) { code, data, reply ->
            if (code == 1) {
                data.enforceInterface(CB_MESSAGE_CB_DESC)
                readStatus(data)
                reply?.writeNoException()
                inFlightCallbacks.remove(cb)
                true
            } else {
                false
            }
        }
        inFlightCallbacks.add(cb)

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(nodeId)
            data.writeStrongBinder(cb)
            b.transact(TX_UNREGISTER_MESSAGE_LISTENER, data, reply, 0)
            reply.readException()
        } catch (_: Exception) {
            inFlightCallbacks.remove(cb)
        } finally {
            reply.recycle()
            data.recycle()
            messageListenerStub = null
            updateState { it.copy(messageListenerRegistered = false) }
        }
    }

    // tx = 11: void sendMessage(String did, byte[] payload, IMessageCallback uhe)
    fun sendMessageUtf8(payloadUtf8: String, nodeId: String = state.nodeId, onResult: (Int) -> Unit = {}) {
        val b = remote ?: run {
            onLog("TX skipped: XMS not bound")
            onResult(STATUS_DISCONNECTED)
            return
        }
        if (nodeId.isBlank()) {
            onLog("TX skipped: no watch nodeId (wait for tx5)")
            onResult(STATUS_DISCONNECTED)
            return
        }
        lateinit var cb: Binder
        cb = makeCallbackStub(CB_MESSAGE_CB_DESC) { code, data, reply ->
            if (code == 1) { // uhe.x4(Status)
                data.enforceInterface(CB_MESSAGE_CB_DESC)
                val status = readStatus(data)
                reply?.writeNoException()
                inFlightCallbacks.remove(cb)
                if (status != STATUS_SUCCESS) {
                    onLog("tx11 uhe.x4 -> ${statusLabel(status)}")
                }
                updateState { it.copy(lastStatusCode = status) }
                onResult(status)
                true
            } else {
                false
            }
        }
        inFlightCallbacks.add(cb)

        val bytes = payloadUtf8.toByteArray(Charsets.UTF_8)
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(nodeId)
            data.writeByteArray(bytes)
            data.writeStrongBinder(cb)
            b.transact(TX_SEND_MESSAGE, data, reply, 0)
            reply.readException()
        } catch (e: Exception) {
            inFlightCallbacks.remove(cb)
            onLog("tx11 err: ${e.message}")
            onResult(STATUS_INTERRUPTED)
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    // tx = 15: void sendNotification(String did, NotificationData data, INotifyCallback cje)
    // Trap confirmed: cje.s6(Status) arrives on tx = 2!
    fun sendNotification(title: String, content: String, nodeId: String = state.nodeId, onResult: (Int) -> Unit = {}) {
        val b = remote ?: run {
            onResult(STATUS_DISCONNECTED)
            return
        }
        if (nodeId.isBlank()) {
            onLog("WARN: tx15 skipped (no watch nodeId)")
            onResult(STATUS_DISCONNECTED)
            return
        }
        lateinit var cb: Binder
        cb = makeCallbackStub(CB_NOTIFY_DESC) { code, data, reply ->
            if (code == 2) { // TRAP: cje.s6 arrives on tx=2!
                data.enforceInterface(CB_NOTIFY_DESC)
                val status = readStatus(data)
                reply?.writeNoException()
                inFlightCallbacks.remove(cb)
                onLog("tx15 cje.s6(tx=2) -> ${statusLabel(status)}")
                onResult(status)
                true
            } else {
                false
            }
        }
        inFlightCallbacks.add(cb)

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(nodeId)
            // NotificationData Parcelable: writeInt(1) + title + message
            data.writeInt(1)
            data.writeString(title)
            data.writeString(content)
            data.writeStrongBinder(cb)
            b.transact(TX_SEND_NOTIFICATION, data, reply, 0)
            reply.readException()
        } catch (e: Exception) {
            inFlightCallbacks.remove(cb)
            onLog("tx15 err: ${e.message}")
            onResult(STATUS_INTERRUPTED)
        } finally {
            reply.recycle()
            data.recycle()
        }
    }
}
