package com.example.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.ParcelUuid
import com.example.ai.GeminiDiagnosticWatcher
import com.example.data.DebugLogger
import com.example.data.MediaStorageHelper
import com.example.model.BleProximityState
import com.example.model.ContactCard
import com.example.model.WatcherHealthStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class BluetoothLeManager(private val context: Context) {

    companion object {
        // Dedicated private 128-bit UUIDs so non-NameDrop BLE beacons/accessories never collide
        val SERVICE_UUID: UUID = UUID.fromString("7D2E8B40-9F3C-4A1E-B725-4E6A91D0F38A")
        val CHAR_DATA_UUID: UUID = UUID.fromString("7D2E8B41-9F3C-4A1E-B725-4E6A91D0F38A")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

        private const val TRIGGER_COOLDOWN_MS = 8_000L
        private const val RSSI_WINDOW_MS = 1_800L
        private const val CANDIDATE_STALE_MS = 4_500L
        private const val MIN_CLOSE_SAMPLES = 2
        private const val SCAN_RESTART_COOLDOWN_MS = 2_800L
        private const val ACCEPTANCE_TIMEOUT_MS = 28_000L
        private const val TRANSFER_ACK_TIMEOUT_MS = 22_000L
        private const val GATT_CONNECT_TIMEOUT_MS = 10_000L
        private const val FRAME_BUFFER_STALE_MS = 15_000L

        fun isQualifiedSharePeer(
            isNameDropPeer: Boolean,
            smoothedRssi: Int,
            threshold: Int,
            ageMs: Long,
            maxAgeMs: Long = CANDIDATE_STALE_MS,
            sampleCount: Int = MIN_CLOSE_SAMPLES,
            minSamples: Int = MIN_CLOSE_SAMPLES,
            latestRssi: Int = smoothedRssi
        ): Boolean {
            return isNameDropPeer &&
                sampleCount >= minSamples &&
                ageMs in 0..maxAgeMs &&
                smoothedRssi >= threshold &&
                latestRssi >= (threshold - 2)
        }

        fun formatTargetDisplayName(rawName: String, address: String): String {
            val clean = rawName.trim().ifBlank { "Name Drop Phone" }
            val shortId = address.takeLast(5).uppercase()
            return if (shortId.isNotBlank() && !clean.contains(shortId, ignoreCase = true)) {
                "$clean ($shortId)"
            } else {
                clean
            }
        }
    }

    data class DiscoveredTarget(
        val address: String,
        val displayName: String,
        val rawName: String,
        val rssi: Int,
        val isNameDropPeer: Boolean,
        val lastSeenMs: Long,
        val transferId: String? = null
    )

    private data class CandidateSignal(
        val address: String,
        val rawName: String,
        val displayName: String,
        val device: BluetoothDevice,
        val rssi: Int,
        val smoothedRssi: Int,
        val sampleCount: Int,
        val isNameDropPeer: Boolean,
        val isBonded: Boolean,
        val lastSeenMs: Long
    )

    private class FrameAssembler(
        val stream: ByteArrayOutputStream = ByteArrayOutputStream(),
        @Volatile var lastUpdateMs: Long = System.currentTimeMillis()
    )

    private data class TransferResponseData(
        val accepted: Boolean,
        val responderName: String,
        val declineReason: String?,
        val socketHost: String?,
        val socketPort: Int
    )

    private data class OutgoingTransferSession(
        val transferId: String,
        val targetAddress: String,
        val targetName: String,
        val responseDeferred: CompletableDeferred<TransferResponseData> = CompletableDeferred(),
        val ackDeferred: CompletableDeferred<Pair<Boolean, String?>> = CompletableDeferred()
    )

    sealed interface BleEvent {
        data class ProximityMatched(
            val deviceAddress: String,
            val deviceName: String,
            val rssi: Int,
            val isNameDropPeer: Boolean
        ) : BleEvent

        data class ContactReceived(
            val deviceAddress: String,
            val deviceName: String,
            val contact: ContactCard,
            val photoBytes: ByteArray?,
            val backgroundPhotoBytes: ByteArray?,
            val rssi: Int
        ) : BleEvent

        data class MutualShareHandshakeReceived(
            val deviceAddress: String,
            val deviceName: String,
            val contact: ContactCard,
            val photoBytes: ByteArray?,
            val backgroundPhotoBytes: ByteArray?,
            val rssi: Int
        ) : BleEvent

        data class PhotoOfferRequested(
            val transferId: String,
            val deviceAddress: String,
            val senderName: String,
            val fileName: String,
            val mimeType: String,
            val isVideo: Boolean,
            val fileSizeBytes: Long,
            val isGroupShare: Boolean
        ) : BleEvent

        data class PhotoOfferReceived(
            val transferId: String?,
            val deviceAddress: String,
            val senderName: String,
            val fileName: String,
            val mimeType: String,
            val isVideo: Boolean,
            val photoBytes: ByteArray,
            val isGroupShare: Boolean,
            val verifiedSha256: Boolean,
            val savedGalleryUri: Uri? = null
        ) : BleEvent

        data class TransferRequested(
            val transferId: String,
            val deviceAddress: String,
            val targetName: String,
            val rssi: Int
        ) : BleEvent

        data class TransferAccepted(
            val transferId: String,
            val peerName: String
        ) : BleEvent

        data class TransferRejectedOrTimedOut(
            val transferId: String,
            val peerName: String,
            val declined: Boolean,
            val reason: String
        ) : BleEvent

        data class TransferProgress(
            val transferId: String?,
            val progress: Float
        ) : BleEvent

        data class TransferCompleted(
            val transferId: String?,
            val success: Boolean,
            val peerName: String,
            val reason: String? = null
        ) : BleEvent

        data class RadioStateChanged(val bluetoothOn: Boolean, val locationOn: Boolean) : BleEvent
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val _state = MutableStateFlow(BleProximityState())
    val state: StateFlow<BleProximityState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<BleEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<BleEvent> = _events.asSharedFlow()

    private var scanner: BluetoothLeScanner? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var gattServer: BluetoothGattServer? = null
    private var gattServerChar: BluetoothGattCharacteristic? = null
    private var activeClientGatt: BluetoothGatt? = null

    private val discoveredDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val nameDropPeerAddresses = ConcurrentHashMap.newKeySet<String>()
    private val bondedAddresses = ConcurrentHashMap.newKeySet<String>()
    private val candidateSignals = ConcurrentHashMap<String, CandidateSignal>()
    private val rssiHistory = ConcurrentHashMap<String, MutableList<Pair<Long, Int>>>()
    private val incomingWriteBuffers = ConcurrentHashMap<String, FrameAssembler>()
    private val incomingNotifyBuffers = ConcurrentHashMap<String, FrameAssembler>()

    private val connectedServerDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val subscribedNotifyAddresses = ConcurrentHashMap.newKeySet<String>()
    private val serverDeviceMtus = ConcurrentHashMap<String, Int>()
    private val pendingNotificationAcks = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val serverNotifyMutexes = ConcurrentHashMap<String, Mutex>()
    private val transferPeerDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val activeOutgoingTransfers = ConcurrentHashMap<String, OutgoingTransferSession>()
    private val acceptedMediaTransfers = ConcurrentHashMap<String, Boolean>()
    private val processedIncomingMediaIds = ConcurrentHashMap.newKeySet<String>()
    private val pendingContactPullWaiters = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val contactReadInFlightAddresses = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var currentContactCard: ContactCard = ContactCard()

    @Volatile
    private var lastTriggerTimestampMs: Long = 0L

    @Volatile
    private var proximityTriggerLocked: Boolean = false

    @Volatile
    private var receiverRegistered: Boolean = false

    @Volatile
    private var lastLowPowerMode: Boolean? = null

    @Volatile
    private var activeScanMode: Int? = null

    @Volatile
    private var activeScanFiltered: Boolean? = null

    @Volatile
    private var lastScanStartMs: Long = 0L

    @Volatile
    private var isAdvertisingStarting: Boolean = false

    @Volatile
    private var activeAdvertiseLowPower: Boolean? = null

    @Volatile
    private var advertiseAttemptedWithoutName: Boolean = false

    private val systemStateReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val stateInt = intent.getIntExtra(
                        BluetoothAdapter.EXTRA_STATE,
                        BluetoothAdapter.ERROR
                    )
                    val btOn = stateInt == BluetoothAdapter.STATE_ON
                    DebugLogger.log("BLE", "Bluetooth adapter state changed -> ON=$btOn")
                    if (!btOn) {
                        stopAll()
                    } else {
                        refreshBondedDevices()
                    }
                    _events.tryEmit(
                        BleEvent.RadioStateChanged(
                            bluetoothOn = btOn,
                            locationOn = BlePermissions.isLocationServicesEnabled(context)
                        )
                    )
                }

                LocationManager.MODE_CHANGED_ACTION,
                LocationManager.PROVIDERS_CHANGED_ACTION -> {
                    val locOn = BlePermissions.isLocationServicesEnabled(context)
                    DebugLogger.log("BLE", "Location mode changed -> ON=$locOn")
                    _events.tryEmit(
                        BleEvent.RadioStateChanged(
                            bluetoothOn = bluetoothAdapter?.isEnabled == true,
                            locationOn = locOn
                        )
                    )
                }

                BluetoothDevice.ACTION_BOND_STATE_CHANGED,
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    refreshBondedDevices()
                }
            }
        }
    }

    fun setProximityTriggerLocked(locked: Boolean, resetCooldown: Boolean = false) {
        proximityTriggerLocked = locked
        if (!locked && resetCooldown) {
            lastTriggerTimestampMs = System.currentTimeMillis()
        }
        GeminiDiagnosticWatcher.onProximityLockChanged(locked)
        DebugLogger.log("BLE", "Proximity trigger lock=$locked")
    }

    fun clearCooldownForImmediateShare() {
        proximityTriggerLocked = false
        lastTriggerTimestampMs = 0L
        GeminiDiagnosticWatcher.onProximityLockChanged(false)
    }

    fun getQualifiedNameDropTargets(requireThreshold: Boolean = true): List<DiscoveredTarget> {
        val now = System.currentTimeMillis()
        val threshold = _state.value.rssiThreshold
        pruneStaleSignals(now)

        return candidateSignals.values
            .filter { sig ->
                if (requireThreshold) {
                    isQualifiedSharePeer(
                        isNameDropPeer = sig.isNameDropPeer,
                        smoothedRssi = sig.smoothedRssi,
                        threshold = threshold,
                        ageMs = now - sig.lastSeenMs,
                        maxAgeMs = CANDIDATE_STALE_MS,
                        sampleCount = sig.sampleCount,
                        latestRssi = sig.rssi
                    )
                } else {
                    sig.isNameDropPeer && (now - sig.lastSeenMs <= CANDIDATE_STALE_MS)
                }
            }
            .sortedByDescending { it.smoothedRssi }
            .map {
                DiscoveredTarget(
                    address = it.address,
                    displayName = it.displayName,
                    rawName = it.rawName,
                    rssi = it.smoothedRssi,
                    isNameDropPeer = it.isNameDropPeer,
                    lastSeenMs = it.lastSeenMs
                )
            }
    }

    fun getBestQualifiedNameDropPeer(requireThreshold: Boolean = true): DiscoveredTarget? {
        val qualified = getQualifiedNameDropTargets(requireThreshold = requireThreshold).firstOrNull()
        val bestOverall = candidateSignals.values
            .filter { it.isNameDropPeer }
            .maxByOrNull { it.smoothedRssi }
        GeminiDiagnosticWatcher.onTargetDiscoveryEvaluated(
            targetName = qualified?.displayName ?: bestOverall?.displayName,
            address = qualified?.address ?: bestOverall?.address,
            rssi = qualified?.rssi ?: bestOverall?.smoothedRssi,
            threshold = _state.value.rssiThreshold,
            isNameDropPeer = qualified?.isNameDropPeer ?: bestOverall?.isNameDropPeer ?: false,
            qualified = qualified != null
        )
        return qualified
    }

    fun hasDiscoveredTarget(): Boolean =
        getQualifiedNameDropTargets(requireThreshold = true).isNotEmpty()

    fun getBestPeerSnapshot(): Pair<String, Int>? {
        val target = getBestQualifiedNameDropPeer(requireThreshold = true) ?: return null
        return target.displayName to target.rssi
    }

    fun registerRadioReceiver() {
        if (receiverRegistered) return
        runCatching {
            val filter = IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(LocationManager.MODE_CHANGED_ACTION)
                addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(systemStateReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(systemStateReceiver, filter)
            }
            receiverRegistered = true
        }
        refreshBondedDevices()
    }

    fun unregisterRadioReceiver() {
        if (!receiverRegistered) return
        runCatching { context.unregisterReceiver(systemStateReceiver) }
        receiverRegistered = false
    }

    @SuppressLint("MissingPermission")
    fun refreshBondedDevices() {
        val adapter = bluetoothAdapter ?: return
        if (!BlePermissions.hasConnectPermission(context)) return
        runCatching {
            val bonded = adapter.bondedDevices.orEmpty()
            bondedAddresses.clear()
            val names = mutableListOf<String>()
            bonded.forEach { dev ->
                val major = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull()
                val isAudioOrWatch = major == BluetoothClass.Device.Major.AUDIO_VIDEO ||
                    major == BluetoothClass.Device.Major.WEARABLE ||
                    major == BluetoothClass.Device.Major.HEALTH
                if (!isAudioOrWatch) {
                    dev.address?.let { bondedAddresses.add(it) }
                }
                val label = runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: dev.address
                names.add(label)
            }
            _state.value = _state.value.copy(
                bondedDeviceCount = bonded.size,
                pairedDeviceNames = names.take(6)
            )
        }
    }

    fun updateContactCard(card: ContactCard) {
        currentContactCard = card
    }

    fun updateRssiThreshold(threshold: Int) {
        _state.value = _state.value.copy(rssiThreshold = threshold.coerceIn(-70, -30))
    }

    fun setModes(
        nameDropEnabled: Boolean,
        shareEnabled: Boolean,
        receiveListening: Boolean = _state.value.isReceiveListening,
        awaitingMutualShare: Boolean = _state.value.isAwaitingMutualShare
    ) {
        _state.value = _state.value.copy(
            isNameDropEnabled = nameDropEnabled,
            isShareEnabled = shareEnabled,
            isReceiveListening = receiveListening,
            isAwaitingMutualShare = awaitingMutualShare
        )
    }

    fun startProximity(lowPowerBackground: Boolean, forceRestart: Boolean = false) {
        registerRadioReceiver()
        refreshBondedDevices()

        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _state.value = _state.value.copy(
                isScanning = false,
                isAdvertising = false,
                statusMessage = "Bluetooth is turned off",
                lastScanError = "Bluetooth adapter is disabled"
            )
            DebugLogger.log("BLE", "Cannot start proximity: Bluetooth adapter disabled", "WARN")
            return
        }

        if (!BlePermissions.hasScanPermission(context) ||
            !BlePermissions.hasConnectPermission(context) ||
            !BlePermissions.hasAdvertisePermission(context)
        ) {
            _state.value = _state.value.copy(
                isScanning = false,
                isAdvertising = false,
                statusMessage = "Missing Bluetooth runtime permissions",
                lastScanError = "Grant Nearby Devices / Bluetooth permissions"
            )
            DebugLogger.log("BLE", "Cannot start proximity: Bluetooth permissions missing", "WARN")
            return
        }

        if (!BlePermissions.isLocationServicesEnabled(context)) {
            _state.value = _state.value.copy(
                isScanning = false,
                statusMessage = "Enable Location toggle for BLE scanning",
                lastScanError = "System Location Services are OFF"
            )
            DebugLogger.log("BLE", "Location Services OFF; scan results may be blocked", "WARN")
            return
        }

        cancelClassicDiscoverySafe()
        startGattServerSafe()

        val desiredScanMode = if (lowPowerBackground) {
            ScanSettings.SCAN_MODE_BALANCED
        } else {
            ScanSettings.SCAN_MODE_LOW_LATENCY
        }
        val needAdvRestart = forceRestart ||
            (!_state.value.isAdvertising && !isAdvertisingStarting) ||
            activeAdvertiseLowPower != lowPowerBackground
        val now = System.currentTimeMillis()
        val needScanRestart = !_state.value.isScanning ||
            activeScanMode != desiredScanMode ||
            activeScanFiltered != true ||
            (forceRestart && (now - lastScanStartMs) >= SCAN_RESTART_COOLDOWN_MS)

        lastLowPowerMode = lowPowerBackground

        if (needAdvRestart) {
            advertiseAttemptedWithoutName = false
            startAdvertisingSafe(lowPowerBackground, includeDeviceName = true)
        }
        if (needScanRestart) {
            startScanningSafe(lowPowerBackground)
        }
    }

    fun ensureLowLatencyScan() {
        pruneStaleSignals(System.currentTimeMillis())
        startProximity(lowPowerBackground = false, forceRestart = false)
    }

    fun restartScanNow() {
        lastTriggerTimestampMs = 0L
        candidateSignals.clear()
        discoveredDevices.clear()
        rssiHistory.clear()
        _state.value = _state.value.copy(
            nearestDeviceName = null,
            nearestDeviceAddress = null,
            nearestRssi = null,
            smoothedRssi = null,
            nearbySignalCount = 0,
            matchedPeerIsNameDropApp = false,
            isMatchedPeerReady = false,
            lastScanError = null
        )
        startProximity(lowPowerBackground = false, forceRestart = true)
    }

    fun stopAll() {
        cancelClassicDiscoverySafe()
        lastLowPowerMode = null
        activeScanMode = null
        activeScanFiltered = null
        activeAdvertiseLowPower = null
        isAdvertisingStarting = false
        stopScanningSafe()
        stopAdvertisingSafe()
        closeGattServerSafe()
        closeClientGattSafe()
        candidateSignals.clear()
        discoveredDevices.clear()
        rssiHistory.clear()
        incomingWriteBuffers.clear()
        incomingNotifyBuffers.clear()
        connectedServerDevices.clear()
        subscribedNotifyAddresses.clear()
        serverDeviceMtus.clear()
        pendingNotificationAcks.clear()
        serverNotifyMutexes.clear()
        transferPeerDevices.clear()
        activeOutgoingTransfers.clear()
        acceptedMediaTransfers.clear()
        processedIncomingMediaIds.clear()
        pendingContactPullWaiters.clear()
        contactReadInFlightAddresses.clear()
        _state.value = _state.value.copy(
            isScanning = false,
            isAdvertising = false,
            nearestDeviceName = null,
            nearestDeviceAddress = null,
            nearestRssi = null,
            smoothedRssi = null,
            nearbySignalCount = 0,
            matchedPeerIsNameDropApp = false,
            isMatchedPeerReady = false,
            statusMessage = "Standby"
        )
        DebugLogger.log("BLE", "Stopped scanning, advertising, and GATT connections cleanly")
    }

    @SuppressLint("MissingPermission")
    private fun cancelClassicDiscoverySafe() {
        if (!BlePermissions.hasScanPermission(context)) return
        runCatching {
            val adapter = bluetoothAdapter ?: return
            if (adapter.isDiscovering) adapter.cancelDiscovery()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startScanningSafe(lowPowerBackground: Boolean) {
        if (!BlePermissions.hasScanPermission(context)) return
        try {
            val adapter = bluetoothAdapter ?: return
            val leScanner = adapter.bluetoothLeScanner ?: run {
                _state.value = _state.value.copy(
                    isScanning = false,
                    lastScanError = "BluetoothLeScanner unavailable"
                )
                return
            }
            scanner = leScanner
            runCatching { leScanner.stopScan(scanCallback) }

            val scanMode = if (lowPowerBackground) {
                ScanSettings.SCAN_MODE_BALANCED
            } else {
                ScanSettings.SCAN_MODE_LOW_LATENCY
            }

            val settings = ScanSettings.Builder()
                .setScanMode(scanMode)
                .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
                .setReportDelay(0L)
                .build()

            // Hardware-filter by dedicated NameDrop UUID so unrelated BLE accessories never flood results
            val filters = listOf(
                ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(SERVICE_UUID))
                    .build()
            )

            leScanner.startScan(filters, settings, scanCallback)
            activeScanMode = scanMode
            activeScanFiltered = true
            lastScanStartMs = System.currentTimeMillis()
            GeminiDiagnosticWatcher.onScanStarted()
            _state.value = _state.value.copy(
                isScanning = true,
                lastScanError = null,
                statusMessage = if (lowPowerBackground) "Background BLE active" else "Scanning for Name Drop phones"
            )
            DebugLogger.log(
                "BLE",
                "Started BLE scan (${if (lowPowerBackground) "BALANCED filtered" else "LOW_LATENCY filtered"}, threshold=${_state.value.rssiThreshold} dBm)"
            )
        } catch (se: SecurityException) {
            _state.value = _state.value.copy(isScanning = false, lastScanError = se.message)
            DebugLogger.log("BLE", "SecurityException starting scan: ${se.message}", "ERROR")
            GeminiDiagnosticWatcher.onScanFailed(context, -1, "SecurityException: ${se.message}", _state.value)
        } catch (e: Exception) {
            _state.value = _state.value.copy(isScanning = false, lastScanError = e.message)
            DebugLogger.log("BLE", "Failed starting scan: ${e.message}", "ERROR")
            GeminiDiagnosticWatcher.onScanFailed(context, -2, e.message ?: "Scan start error", _state.value)
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScanningSafe() {
        if (!BlePermissions.hasScanPermission(context)) return
        try {
            scanner?.stopScan(scanCallback)
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertisingSafe(lowPowerBackground: Boolean, includeDeviceName: Boolean) {
        if (!BlePermissions.hasAdvertisePermission(context)) return
        try {
            val adapter = bluetoothAdapter ?: return
            val leAdvertiser = adapter.bluetoothLeAdvertiser ?: run {
                DebugLogger.log("BLE", "Device does not support BLE peripheral advertising", "WARN")
                return
            }
            advertiser = leAdvertiser
            runCatching { leAdvertiser.stopAdvertising(advertiseCallback) }
            isAdvertisingStarting = true
            activeAdvertiseLowPower = lowPowerBackground

            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(
                    if (lowPowerBackground) {
                        AdvertiseSettings.ADVERTISE_MODE_BALANCED
                    } else {
                        AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
                    }
                )
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .build()

            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceUuid(ParcelUuid(SERVICE_UUID))
                .build()

            if (includeDeviceName) {
                val scanResponse = AdvertiseData.Builder()
                    .setIncludeDeviceName(true)
                    .build()
                leAdvertiser.startAdvertising(settings, data, scanResponse, advertiseCallback)
            } else {
                leAdvertiser.startAdvertising(settings, data, advertiseCallback)
            }
        } catch (se: SecurityException) {
            isAdvertisingStarting = false
            DebugLogger.log("BLE", "SecurityException starting advertising: ${se.message}", "ERROR")
        } catch (e: Exception) {
            isAdvertisingStarting = false
            DebugLogger.log("BLE", "Failed starting advertising: ${e.message}", "ERROR")
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopAdvertisingSafe() {
        if (!BlePermissions.hasAdvertisePermission(context)) return
        try {
            advertiser?.stopAdvertising(advertiseCallback)
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGattServerSafe() {
        if (!BlePermissions.hasConnectPermission(context)) return
        if (gattServer != null) return
        try {
            val server = bluetoothManager?.openGattServer(context, gattServerCallback) ?: return
            val service = BluetoothGattService(
                SERVICE_UUID,
                BluetoothGattService.SERVICE_TYPE_PRIMARY
            )
            val charData = BluetoothGattCharacteristic(
                CHAR_DATA_UUID,
                BluetoothGattCharacteristic.PROPERTY_READ or
                    BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ or
                    BluetoothGattCharacteristic.PERMISSION_WRITE
            )
            val cccd = BluetoothGattDescriptor(
                CCCD_UUID,
                BluetoothGattDescriptor.PERMISSION_READ or
                    BluetoothGattDescriptor.PERMISSION_WRITE
            )
            charData.addDescriptor(cccd)
            service.addCharacteristic(charData)
            server.addService(service)
            gattServer = server
            gattServerChar = charData
            DebugLogger.log("GATT", "GATT Server started cleanly with CCCD notify support")
        } catch (se: SecurityException) {
            DebugLogger.log("GATT", "SecurityException starting GATT server: ${se.message}", "ERROR")
        } catch (e: Exception) {
            DebugLogger.log("GATT", "Failed starting GATT server: ${e.message}", "ERROR")
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeGattServerSafe() {
        if (!BlePermissions.hasConnectPermission(context)) {
            gattServer = null
            gattServerChar = null
            return
        }
        runCatching { gattServer?.close() }
        gattServer = null
        gattServerChar = null
    }

    @SuppressLint("MissingPermission")
    private fun closeClientGattSafe() {
        if (!BlePermissions.hasConnectPermission(context)) {
            activeClientGatt = null
            return
        }
        runCatching {
            activeClientGatt?.disconnect()
            activeClientGatt?.close()
        }
        activeClientGatt = null
    }

    private fun pruneStaleSignals(now: Long) {
        candidateSignals.entries.removeIf { now - it.value.lastSeenMs > CANDIDATE_STALE_MS }
        rssiHistory.entries.removeIf { entry ->
            synchronized(entry.value) {
                entry.value.removeAll { now - it.first > RSSI_WINDOW_MS }
                entry.value.isEmpty()
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            GeminiDiagnosticWatcher.onScanResultSeen()
            val device = result.device ?: return
            processDiscoveredSignal(
                device = device,
                scanRecord = result.scanRecord,
                rssi = result.rssi
            )
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            if (results.isNotEmpty()) GeminiDiagnosticWatcher.onScanResultSeen()
            results.forEach { res ->
                res.device?.let { dev ->
                    processDiscoveredSignal(dev, res.scanRecord, res.rssi)
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            DebugLogger.log("BLE", "BLE scan failed with code=$errorCode", "ERROR")
            activeScanMode = null
            activeScanFiltered = null
            val nextState = _state.value.copy(
                isScanning = false,
                statusMessage = "Scan error ($errorCode)",
                lastScanError = "BLE scan error code $errorCode"
            )
            _state.value = nextState
            GeminiDiagnosticWatcher.onScanFailed(
                context = context,
                errorCode = errorCode,
                reason = "ScanCallback.onScanFailed($errorCode)",
                bleState = nextState
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun processDiscoveredSignal(
        device: BluetoothDevice,
        scanRecord: ScanRecord?,
        rssi: Int
    ) {
        val address = device.address ?: return
        val hasNameDropUuid = scanRecord?.serviceUuids?.any { it.uuid == SERVICE_UUID } == true
        if (hasNameDropUuid) {
            nameDropPeerAddresses.add(address)
        }
        val isNameDropPeer = hasNameDropUuid || nameDropPeerAddresses.contains(address)
        if (!isNameDropPeer) return

        val bondState = if (BlePermissions.hasConnectPermission(context)) {
            runCatching { device.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)
        } else {
            BluetoothDevice.BOND_NONE
        }
        val isBonded = bondState == BluetoothDevice.BOND_BONDED || bondedAddresses.contains(address)
        val rawName = safeDeviceName(device, scanRecord)
        val displayName = formatTargetDisplayName(rawName, address)

        discoveredDevices[address] = device
        val now = System.currentTimeMillis()
        val samples = rssiHistory.getOrPut(address) { mutableListOf() }
        val (smoothed, sampleCount) = synchronized(samples) {
            samples.add(now to rssi)
            samples.removeAll { now - it.first > RSSI_WINDOW_MS }
            val count = samples.size
            val sorted = samples.map { it.second }.sorted()
            val agg = when {
                sorted.isEmpty() -> rssi
                sorted.size >= 3 -> sorted[sorted.size / 2] // median filters transient bounce/outliers
                else -> sorted.average().toInt()
            }
            agg to count
        }

        candidateSignals[address] = CandidateSignal(
            address = address,
            rawName = rawName,
            displayName = displayName,
            device = device,
            rssi = rssi,
            smoothedRssi = smoothed,
            sampleCount = sampleCount,
            isNameDropPeer = true,
            isBonded = isBonded,
            lastSeenMs = now
        )

        pruneStaleSignals(now)

        val threshold = _state.value.rssiThreshold
        val bestNameDrop = candidateSignals.values
            .filter { it.isNameDropPeer }
            .maxByOrNull { it.smoothedRssi }

        if (bestNameDrop != null) {
            val qualifiedReady = isQualifiedSharePeer(
                isNameDropPeer = true,
                smoothedRssi = bestNameDrop.smoothedRssi,
                threshold = threshold,
                ageMs = now - bestNameDrop.lastSeenMs,
                maxAgeMs = CANDIDATE_STALE_MS,
                sampleCount = bestNameDrop.sampleCount,
                latestRssi = bestNameDrop.rssi
            )
            _state.value = _state.value.copy(
                nearestDeviceName = bestNameDrop.displayName,
                nearestDeviceAddress = bestNameDrop.address,
                nearestRssi = bestNameDrop.rssi,
                smoothedRssi = bestNameDrop.smoothedRssi,
                nearbySignalCount = candidateSignals.values.count { it.isNameDropPeer },
                matchedPeerIsNameDropApp = true,
                isMatchedPeerReady = qualifiedReady,
                statusMessage = when {
                    _state.value.isReceiveListening ->
                        "Waiting for nearby device... (${bestNameDrop.smoothedRssi} dBm)"
                    qualifiedReady ->
                        "Ready: ${bestNameDrop.displayName} (${bestNameDrop.smoothedRssi} dBm)"
                    else ->
                        "Move closer to ${bestNameDrop.displayName} (${bestNameDrop.smoothedRssi} dBm)"
                }
            )
        } else {
            _state.value = _state.value.copy(
                nearestDeviceName = null,
                nearestDeviceAddress = null,
                nearestRssi = null,
                smoothedRssi = null,
                nearbySignalCount = 0,
                matchedPeerIsNameDropApp = false,
                isMatchedPeerReady = false,
                statusMessage = if (_state.value.isReceiveListening) {
                    "Waiting for nearby device..."
                } else {
                    "Scanning for Name Drop phones..."
                }
            )
        }

        // Strict active-card lock: do NOT re-trigger proximity animation/transfer while card is open
        if (proximityTriggerLocked) return

        // ONLY trigger proximity events when sustained close-range NameDrop samples confirm physical touch/nearness
        val triggerTarget = bestNameDrop ?: return
        val shouldTrigger = isQualifiedSharePeer(
            isNameDropPeer = triggerTarget.isNameDropPeer,
            smoothedRssi = triggerTarget.smoothedRssi,
            threshold = threshold,
            ageMs = now - triggerTarget.lastSeenMs,
            maxAgeMs = CANDIDATE_STALE_MS,
            sampleCount = triggerTarget.sampleCount,
            latestRssi = triggerTarget.rssi
        )

        if (shouldTrigger && now - lastTriggerTimestampMs >= TRIGGER_COOLDOWN_MS) {
            lastTriggerTimestampMs = now
            proximityTriggerLocked = true
            GeminiDiagnosticWatcher.onProximityLockChanged(true)
            GeminiDiagnosticWatcher.onProximityMatched()
            cancelClassicDiscoverySafe()
            DebugLogger.log(
                "BLE",
                "Verified close-range NameDrop peer matched: ${triggerTarget.displayName} " +
                    "RSSI=${triggerTarget.rssi} smoothed=${triggerTarget.smoothedRssi} " +
                    "samples=${triggerTarget.sampleCount} (>= $threshold dBm)"
            )
            _events.tryEmit(
                BleEvent.ProximityMatched(
                    deviceAddress = triggerTarget.address,
                    deviceName = triggerTarget.displayName,
                    rssi = triggerTarget.smoothedRssi,
                    isNameDropPeer = true
                )
            )
            // Keep Contact Card auto-read strictly separate from Photo/Video Share mode
            if (!_state.value.isShareEnabled || _state.value.isAwaitingMutualShare) {
                connectAndReadContact(
                    device = triggerTarget.device,
                    deviceName = triggerTarget.displayName,
                    rssi = triggerTarget.smoothedRssi
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice, scanRecord: ScanRecord?): String {
        val btName = if (BlePermissions.hasConnectPermission(context)) {
            runCatching { device.name }.getOrNull()
        } else {
            null
        }
        return btName?.takeIf { it.isNotBlank() }
            ?: scanRecord?.deviceName?.takeIf { it.isNotBlank() }
            ?: "Name Drop Phone"
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            isAdvertisingStarting = false
            _state.value = _state.value.copy(isAdvertising = true)
            DebugLogger.log("BLE", "Advertising started (TX HIGH, dedicated SERVICE_UUID)")
        }

        override fun onStartFailure(errorCode: Int) {
            isAdvertisingStarting = false
            if (errorCode == ADVERTISE_FAILED_ALREADY_STARTED) {
                _state.value = _state.value.copy(isAdvertising = true)
                DebugLogger.log("BLE", "Advertising already active (code=3)")
                return
            }
            DebugLogger.log("BLE", "Advertising failed code=$errorCode", "WARN")
            if (!advertiseAttemptedWithoutName) {
                advertiseAttemptedWithoutName = true
                startAdvertisingSafe(
                    lowPowerBackground = lastLowPowerMode ?: false,
                    includeDeviceName = false
                )
            } else {
                val nextState = _state.value.copy(isAdvertising = false)
                _state.value = nextState
                GeminiDiagnosticWatcher.onAdvertisingFailed(context, errorCode, nextState)
            }
        }
    }

    private fun chunkSizeForMtu(mtu: Int): Int = (mtu - 5).coerceIn(20, 480)

    /**
     * Pulls full Contact Card (including portrait & full-screen background photo) over a
     * serialized MTU -> discoverServices -> CCCD -> TYPE_CONTACT_PULL_REQUEST -> chunked notifications link.
     */
    @SuppressLint("MissingPermission")
    private fun connectAndReadContact(device: BluetoothDevice, deviceName: String, rssi: Int) {
        val addr = device.address ?: return
        if (!BlePermissions.hasConnectPermission(context)) return
        if (!contactReadInFlightAddresses.add(addr)) return

        scope.launch {
            var gatt: BluetoothGatt? = null
            try {
                cancelClassicDiscoverySafe()
                closeClientGattSafe()

                val contactArrived = CompletableDeferred<Boolean>()
                pendingContactPullWaiters[addr] = contactArrived

                val readyDeferred = CompletableDeferred<Triple<BluetoothGatt, BluetoothGattCharacteristic, Int>?>()
                val readFallbackDeferred = CompletableDeferred<ByteArray?>()
                var currentWriteAck: CompletableDeferred<Boolean>? = null
                val servicesStarted = AtomicBoolean(false)
                var negotiatedMtu = 23

                val callback = object : BluetoothGattCallback() {
                    override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                        if (newState == BluetoothProfile.STATE_CONNECTED) {
                            DebugLogger.log("GATT", "Contact link connected to $deviceName, negotiating MTU")
                            runCatching { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
                            val mtuReq = runCatching { g.requestMtu(512) }.getOrDefault(false)
                            if (!mtuReq) {
                                if (servicesStarted.compareAndSet(false, true)) {
                                    runCatching { g.discoverServices() }
                                }
                            } else {
                                scope.launch {
                                    delay(900L)
                                    if (servicesStarted.compareAndSet(false, true)) {
                                        runCatching { g.discoverServices() }
                                    }
                                }
                            }
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            DebugLogger.log("GATT", "Contact link disconnected from $deviceName")
                            if (!readyDeferred.isCompleted) readyDeferred.complete(null)
                            if (!readFallbackDeferred.isCompleted) readFallbackDeferred.complete(null)
                            currentWriteAck?.complete(false)
                            runCatching { g.close() }
                            if (activeClientGatt === g) activeClientGatt = null
                        }
                    }

                    override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                        if (status == BluetoothGatt.GATT_SUCCESS) {
                            negotiatedMtu = mtu.coerceIn(23, 517)
                        }
                        if (servicesStarted.compareAndSet(false, true)) {
                            runCatching { g.discoverServices() }
                        }
                    }

                    override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                        val ch = g.getService(SERVICE_UUID)?.getCharacteristic(CHAR_DATA_UUID)
                        if (status != BluetoothGatt.GATT_SUCCESS || ch == null) {
                            if (!readyDeferred.isCompleted) readyDeferred.complete(null)
                            return
                        }
                        runCatching { g.setCharacteristicNotification(ch, true) }
                        val cccd = ch.getDescriptor(CCCD_UUID)
                        if (cccd != null) {
                            val wroteDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                                    android.bluetooth.BluetoothStatusCodes.SUCCESS
                            } else {
                                @Suppress("DEPRECATION")
                                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                                @Suppress("DEPRECATION")
                                g.writeDescriptor(cccd)
                            }
                            if (!wroteDesc && !readyDeferred.isCompleted) {
                                readyDeferred.complete(Triple(g, ch, negotiatedMtu))
                            }
                        } else if (!readyDeferred.isCompleted) {
                            readyDeferred.complete(Triple(g, ch, negotiatedMtu))
                        }
                    }

                    override fun onDescriptorWrite(
                        g: BluetoothGatt,
                        descriptor: BluetoothGattDescriptor,
                        status: Int
                    ) {
                        val ch = g.getService(SERVICE_UUID)?.getCharacteristic(CHAR_DATA_UUID)
                        if (!readyDeferred.isCompleted) {
                            readyDeferred.complete(if (ch != null) Triple(g, ch, negotiatedMtu) else null)
                        }
                    }

                    override fun onCharacteristicWrite(
                        g: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        status: Int
                    ) {
                        currentWriteAck?.complete(status == BluetoothGatt.GATT_SUCCESS)
                    }

                    @Deprecated("Deprecated in API 33")
                    override fun onCharacteristicChanged(
                        g: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic
                    ) {
                        @Suppress("DEPRECATION")
                        val value = characteristic.value ?: return
                        accumulateAndDispatchFrames(incomingNotifyBuffers, addr, value, deviceName, rssi)
                    }

                    override fun onCharacteristicChanged(
                        g: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        value: ByteArray
                    ) {
                        accumulateAndDispatchFrames(incomingNotifyBuffers, addr, value, deviceName, rssi)
                    }

                    @Deprecated("Deprecated in API 33")
                    override fun onCharacteristicRead(
                        g: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        status: Int
                    ) {
                        if (status == BluetoothGatt.GATT_SUCCESS) {
                            @Suppress("DEPRECATION")
                            readFallbackDeferred.complete(characteristic.value)
                        } else {
                            readFallbackDeferred.complete(null)
                        }
                    }

                    override fun onCharacteristicRead(
                        g: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        value: ByteArray,
                        status: Int
                    ) {
                        if (status == BluetoothGatt.GATT_SUCCESS) {
                            readFallbackDeferred.complete(value)
                        } else {
                            readFallbackDeferred.complete(null)
                        }
                    }
                }

                gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                activeClientGatt = gatt

                val ready = withTimeoutOrNull(GATT_CONNECT_TIMEOUT_MS) { readyDeferred.await() }
                if (ready != null) {
                    val (g, ch, mtu) = ready
                    val pullFrame = BleChunkProtocol.encodeContactPullRequest(
                        currentContactCard.displayName.ifBlank { "Nearby Phone" }
                    )
                    val chunks = BleChunkProtocol.chunkBytes(pullFrame, chunkSizeForMtu(mtu))
                    var pullWritten = true
                    for (chunk in chunks) {
                        val ack = CompletableDeferred<Boolean>()
                        currentWriteAck = ack
                        val initiated = writeCharacteristicCompat(g, ch, chunk)
                        val ok = if (initiated) withTimeoutOrNull(3_000L) { ack.await() } == true else false
                        if (!ok) {
                            pullWritten = false
                            break
                        }
                    }

                    val gotFullCard = if (pullWritten) {
                        withTimeoutOrNull(4_500L) { contactArrived.await() } == true
                    } else {
                        false
                    }

                    if (!gotFullCard) {
                        runCatching { g.readCharacteristic(ch) }
                        val readData = withTimeoutOrNull(2_500L) { readFallbackDeferred.await() }
                        if (readData != null && readData.isNotEmpty()) {
                            handleDecodedGattBytes(addr, deviceName, readData, rssi)
                        }
                    }
                }
            } catch (e: Exception) {
                DebugLogger.log("GATT", "Contact read error ($deviceName): ${e.message}", "ERROR")
            } finally {
                pendingContactPullWaiters.remove(addr)
                incomingNotifyBuffers.remove(addr)
                contactReadInFlightAddresses.remove(addr)
                runCatching {
                    gatt?.disconnect()
                    gatt?.close()
                }
                if (activeClientGatt === gatt) activeClientGatt = null
            }
        }
    }

    private fun accumulateAndDispatchFrames(
        bufferMap: ConcurrentHashMap<String, FrameAssembler>,
        address: String,
        chunkBytes: ByteArray,
        defaultDeviceName: String,
        rssi: Int
    ) {
        if (chunkBytes.isEmpty()) return
        val now = System.currentTimeMillis()
        val assembler = bufferMap.getOrPut(address) { FrameAssembler(lastUpdateMs = now) }
        val completedFrames = mutableListOf<ByteArray>()

        synchronized(assembler) {
            if (now - assembler.lastUpdateMs > FRAME_BUFFER_STALE_MS && assembler.stream.size() > 0) {
                assembler.stream.reset()
            }
            assembler.lastUpdateMs = now
            assembler.stream.write(chunkBytes)

            var accumulated = assembler.stream.toByteArray()
            while (accumulated.size >= 8) {
                val expectedLen = BleChunkProtocol.expectedTotalFrameLength(accumulated)
                if (expectedLen == null) {
                    // Corrupted or out-of-sync frame header; reset stream cleanly so peer doesn't wedge
                    DebugLogger.log("GATT", "Invalid frame header from $address, resetting buffer", "WARN")
                    assembler.stream.reset()
                    bufferMap.remove(address)
                    return
                }
                if (accumulated.size < expectedLen) break

                val frame = accumulated.copyOfRange(0, expectedLen)
                completedFrames.add(frame)
                val remaining = if (accumulated.size > expectedLen) {
                    accumulated.copyOfRange(expectedLen, accumulated.size)
                } else {
                    ByteArray(0)
                }
                assembler.stream.reset()
                if (remaining.isNotEmpty()) {
                    assembler.stream.write(remaining)
                }
                accumulated = remaining
                if (accumulated.isEmpty()) {
                    bufferMap.remove(address)
                    break
                }
            }
        }

        for (frame in completedFrames) {
            handleDecodedGattBytes(
                address = address,
                deviceName = defaultDeviceName,
                bytes = frame,
                rssi = rssi
            )
        }
    }

    private fun handleDecodedGattBytes(
        address: String,
        deviceName: String,
        bytes: ByteArray,
        rssi: Int,
        receivedDevice: BluetoothDevice? = null
    ) {
        val decoded = BleChunkProtocol.decodePayload(bytes) ?: return
        val friendlyName = candidateSignals[address]?.displayName ?: formatTargetDisplayName(deviceName, address)
        if (!decoded.verifiedSha256) {
            DebugLogger.log("GATT", "Payload SHA-256 verification mismatch from $friendlyName", "WARN")
        }
        when (decoded.type) {
            BleChunkProtocol.TYPE_CONTACT_PULL_REQUEST -> {
                val targetDevice = receivedDevice
                    ?: connectedServerDevices[address]
                    ?: discoveredDevices[address]
                    ?: return
                scope.launch {
                    val photoBytes = MediaStorageHelper.readContactPhotoBytesForBle(currentContactCard.photoPath)
                    val bgBytes = if (currentContactCard.fullScreenBackgroundEnabled) {
                        MediaStorageHelper.readContactPhotoBytesForBle(currentContactCard.backgroundPhotoPath, maxBytes = 18_000)
                    } else {
                        null
                    }
                    val payload = BleChunkProtocol.encodeContactPayload(currentContactCard, photoBytes, bgBytes)
                    val sent = sendChunkedNotificationsToClient(targetDevice, payload)
                    if (!sent) {
                        writeOneShotPayloadToDevice(targetDevice, payload, friendlyName)
                    }
                }
            }

            BleChunkProtocol.TYPE_CONTACT_CARD -> {
                pendingContactPullWaiters[address]?.complete(true)
                decoded.contact?.let { card ->
                    _events.tryEmit(
                        BleEvent.ContactReceived(
                            deviceAddress = address,
                            deviceName = friendlyName,
                            contact = card,
                            photoBytes = decoded.photoBytes,
                            backgroundPhotoBytes = decoded.backgroundPhotoBytes,
                            rssi = rssi
                        )
                    )
                }
            }

            BleChunkProtocol.TYPE_SHARE_HANDSHAKE_READY -> {
                pendingContactPullWaiters[address]?.complete(true)
                decoded.contact?.let { card ->
                    _events.tryEmit(
                        BleEvent.MutualShareHandshakeReceived(
                            deviceAddress = address,
                            deviceName = friendlyName,
                            contact = card,
                            photoBytes = decoded.photoBytes,
                            backgroundPhotoBytes = decoded.backgroundPhotoBytes,
                            rssi = rssi
                        )
                    )
                }
            }

            BleChunkProtocol.TYPE_TRANSFER_REQUEST -> {
                val tid = decoded.transferId ?: return
                if (receivedDevice != null) {
                    transferPeerDevices[tid] = receivedDevice
                }
                GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                    context = context,
                    stage = "REQUEST_RECEIVED",
                    transferId = tid,
                    targetName = decoded.senderName ?: friendlyName,
                    detail = "Incoming ${if (decoded.isVideo) "video" else "photo"} (${decoded.byteCount} bytes) waiting for user Accept",
                    bleState = _state.value
                )
                _events.tryEmit(
                    BleEvent.PhotoOfferRequested(
                        transferId = tid,
                        deviceAddress = address,
                        senderName = decoded.senderName ?: friendlyName,
                        fileName = decoded.fileName ?: "NameDrop_Media",
                        mimeType = decoded.mimeType,
                        isVideo = decoded.isVideo,
                        fileSizeBytes = decoded.byteCount,
                        isGroupShare = decoded.isGroupShare
                    )
                )
            }

            BleChunkProtocol.TYPE_TRANSFER_RESPONSE -> {
                val tid = decoded.transferId ?: return
                val session = activeOutgoingTransfers[tid] ?: return
                val responder = decoded.senderName ?: friendlyName
                session.responseDeferred.complete(
                    TransferResponseData(
                        accepted = decoded.accepted,
                        responderName = responder,
                        declineReason = decoded.responseReason,
                        socketHost = decoded.socketHost,
                        socketPort = decoded.socketPort
                    )
                )
            }

            BleChunkProtocol.TYPE_TRANSFER_ACK -> {
                val tid = decoded.transferId ?: return
                val session = activeOutgoingTransfers[tid] ?: return
                session.ackDeferred.complete(decoded.ackSuccess to decoded.responseReason)
            }

            BleChunkProtocol.TYPE_PHOTO_SHARE,
            BleChunkProtocol.TYPE_GROUP_PHOTO_SHARE,
            BleChunkProtocol.TYPE_VIDEO_SHARE,
            BleChunkProtocol.TYPE_GROUP_VIDEO_SHARE -> {
                scope.launch {
                    val responderName = currentContactCard.displayName.ifBlank { friendlyName }
                    val (savedOk, reason) = finalizeIncomingMediaFrame(
                        address = address,
                        fallbackDeviceName = friendlyName,
                        decoded = decoded
                    )
                    val tid = decoded.transferId
                    if (!tid.isNullOrBlank()) {
                        sendTransferAck(
                            transferId = tid,
                            peerAddress = address,
                            success = savedOk,
                            responderName = responderName,
                            reason = reason
                        )
                    }
                }
            }
        }
    }

    private suspend fun finalizeIncomingMediaFrame(
        address: String,
        fallbackDeviceName: String,
        decoded: BleChunkProtocol.DecodedPayload
    ): Pair<Boolean, String?> {
        val tid = decoded.transferId
        if (!tid.isNullOrBlank()) {
            if (acceptedMediaTransfers[tid] == false) {
                return false to "Transfer declined by receiver"
            }
            if (!processedIncomingMediaIds.add(tid)) {
                return true to null
            }
        }
        val mediaBytes = decoded.photoBytes ?: return false to "Empty media payload"
        if (!decoded.verifiedSha256) {
            return false to "SHA-256 verification failed"
        }
        val fileName = decoded.fileName ?: if (decoded.isVideo) {
            "NameDrop_${System.currentTimeMillis()}.mp4"
        } else {
            "NameDrop_${System.currentTimeMillis()}.jpg"
        }
        val savedUri = MediaStorageHelper.saveMediaToGallery(
            context = context,
            mediaBytes = mediaBytes,
            displayName = fileName,
            mimeType = decoded.mimeType,
            isVideo = decoded.isVideo
        )
        if (savedUri == null) {
            return false to "Could not save media to Gallery"
        }
        _events.tryEmit(
            BleEvent.PhotoOfferReceived(
                transferId = tid,
                deviceAddress = address,
                senderName = decoded.senderName ?: fallbackDeviceName,
                fileName = fileName,
                mimeType = decoded.mimeType,
                isVideo = decoded.isVideo,
                photoBytes = mediaBytes,
                isGroupShare = decoded.isGroupShare,
                verifiedSha256 = decoded.verifiedSha256,
                savedGalleryUri = savedUri
            )
        )
        return true to null
    }

    private fun pickBestQualifiedDevice(): CandidateSignal? {
        val now = System.currentTimeMillis()
        val threshold = _state.value.rssiThreshold
        pruneStaleSignals(now)
        return candidateSignals.values
            .filter {
                isQualifiedSharePeer(
                    isNameDropPeer = it.isNameDropPeer,
                    smoothedRssi = it.smoothedRssi,
                    threshold = threshold,
                    ageMs = now - it.lastSeenMs,
                    maxAgeMs = CANDIDATE_STALE_MS,
                    sampleCount = it.sampleCount,
                    latestRssi = it.rssi
                )
            }
            .maxByOrNull { it.smoothedRssi }
    }

    suspend fun sendContactToNearestPeerAsync(
        card: ContactCard,
        asMutualHandshake: Boolean = false
    ): Pair<Boolean, String?> {
        val target = pickBestQualifiedDevice()
        if (target == null) {
            GeminiDiagnosticWatcher.onTargetDiscoveryEvaluated(
                targetName = _state.value.nearestDeviceName,
                address = _state.value.nearestDeviceAddress,
                rssi = _state.value.smoothedRssi,
                threshold = _state.value.rssiThreshold,
                isNameDropPeer = _state.value.matchedPeerIsNameDropApp,
                qualified = false
            )
            DebugLogger.log("GATT", "No qualified Name Drop peer in range for contact push", "WARN")
            return false to null
        }
        val photoBytes = MediaStorageHelper.readContactPhotoBytesForBle(card.photoPath)
        val bgBytes = if (card.fullScreenBackgroundEnabled) {
            MediaStorageHelper.readContactPhotoBytesForBle(card.backgroundPhotoPath, maxBytes = 18_000)
        } else {
            null
        }
        val payload = if (asMutualHandshake) {
            BleChunkProtocol.encodeMutualShareHandshake(card, photoBytes)
        } else {
            BleChunkProtocol.encodeContactPayload(card, photoBytes, bgBytes)
        }
        val sent = writeOneShotPayloadToDevice(target.device, payload, target.displayName)
        return sent to target.displayName
    }

    /**
     * Initiates a verified 2-way media transfer to a real discovered Name Drop target:
     * 1. Requires a live, sustained close-range Name Drop peer (`isNameDropPeer == true`, >=2 samples, `smoothedRssi >= threshold`).
     * 2. Sends TYPE_TRANSFER_REQUEST and enters "Waiting for [Device Name] to accept...".
     * 3. Streams media over fast local socket (or chunked high-MTU BLE fallback) ONLY after receiving TYPE_TRANSFER_RESPONSE(accepted = true).
     * 4. Emits TransferCompleted(success = true) ONLY after receiver saves to Gallery & sends verified ACK.
     */
    fun requestMediaTransferToTarget(
        targetAddress: String?,
        senderName: String,
        fileName: String,
        mediaBytes: ByteArray,
        mimeType: String,
        isVideo: Boolean,
        isGroupShare: Boolean
    ): DiscoveredTarget? {
        val now = System.currentTimeMillis()
        val threshold = _state.value.rssiThreshold
        pruneStaleSignals(now)
        val chosen = if (!targetAddress.isNullOrBlank()) {
            candidateSignals[targetAddress]?.takeIf {
                isQualifiedSharePeer(
                    isNameDropPeer = it.isNameDropPeer,
                    smoothedRssi = it.smoothedRssi,
                    threshold = threshold,
                    ageMs = now - it.lastSeenMs,
                    maxAgeMs = CANDIDATE_STALE_MS,
                    sampleCount = it.sampleCount,
                    latestRssi = it.rssi
                )
            }
        } else {
            null
        } ?: pickBestQualifiedDevice()

        if (chosen == null) {
            GeminiDiagnosticWatcher.onTargetDiscoveryEvaluated(
                targetName = _state.value.nearestDeviceName,
                address = _state.value.nearestDeviceAddress,
                rssi = _state.value.smoothedRssi,
                threshold = threshold,
                isNameDropPeer = _state.value.matchedPeerIsNameDropApp,
                qualified = false
            )
            return null
        }

        val transferId = UUID.randomUUID().toString().replace("-", "").take(12)
        val targetInfo = DiscoveredTarget(
            address = chosen.address,
            displayName = chosen.displayName,
            rawName = chosen.rawName,
            rssi = chosen.smoothedRssi,
            isNameDropPeer = chosen.isNameDropPeer,
            lastSeenMs = chosen.lastSeenMs,
            transferId = transferId
        )

        val session = OutgoingTransferSession(
            transferId = transferId,
            targetAddress = targetInfo.address,
            targetName = targetInfo.displayName
        )
        activeOutgoingTransfers[transferId] = session

        GeminiDiagnosticWatcher.onTransferHandshakeEvent(
            context = context,
            stage = "TARGET_LOCKED",
            transferId = transferId,
            targetName = targetInfo.displayName,
            detail = "Discovered verified NameDrop peer ${targetInfo.displayName} at ${targetInfo.rssi} dBm; requesting receiver Accept",
            bleState = _state.value
        )
        _events.tryEmit(
            BleEvent.TransferRequested(
                transferId = transferId,
                deviceAddress = targetInfo.address,
                targetName = targetInfo.displayName,
                rssi = targetInfo.rssi
            )
        )

        scope.launch {
            runTwoPhaseMediaTransfer(
                session = session,
                device = chosen.device,
                senderName = senderName,
                fileName = fileName,
                mediaBytes = mediaBytes,
                mimeType = mimeType,
                isVideo = isVideo,
                isGroupShare = isGroupShare
            )
        }

        return targetInfo
    }

    @SuppressLint("MissingPermission")
    private suspend fun runTwoPhaseMediaTransfer(
        session: OutgoingTransferSession,
        device: BluetoothDevice,
        senderName: String,
        fileName: String,
        mediaBytes: ByteArray,
        mimeType: String,
        isVideo: Boolean,
        isGroupShare: Boolean
    ) {
        val tid = session.transferId
        val addr = device.address ?: session.targetAddress
        if (!BlePermissions.hasConnectPermission(context)) {
            val reason = "Missing BLUETOOTH_CONNECT permission"
            GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                context, "PERM_ERROR", tid, session.targetName, reason, _state.value, captureSnapshot = true
            )
            activeOutgoingTransfers.remove(tid)
            _events.tryEmit(BleEvent.TransferCompleted(tid, false, session.targetName, reason))
            return
        }

        GeminiDiagnosticWatcher.onHandshakeStarted()
        cancelClassicDiscoverySafe()

        val readyChannel = CompletableDeferred<Triple<BluetoothGatt, BluetoothGattCharacteristic, Int>?>()
        var currentChunkAck: CompletableDeferred<Boolean>? = null
        var activeGatt: BluetoothGatt? = null
        val servicesStarted = AtomicBoolean(false)
        var negotiatedMtu = 23

        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    runCatching { gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
                    val mtuReq = runCatching { gatt.requestMtu(512) }.getOrDefault(false)
                    if (!mtuReq) {
                        if (servicesStarted.compareAndSet(false, true)) {
                            runCatching { gatt.discoverServices() }
                        }
                    } else {
                        scope.launch {
                            delay(900L)
                            if (servicesStarted.compareAndSet(false, true)) {
                                runCatching { gatt.discoverServices() }
                            }
                        }
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!readyChannel.isCompleted) {
                        readyChannel.complete(null)
                    }
                    currentChunkAck?.complete(false)
                    runCatching { gatt.close() }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    negotiatedMtu = mtu.coerceIn(23, 517)
                    DebugLogger.log("GATT", "Negotiated MTU=$negotiatedMtu for media transfer ($tid)")
                }
                if (servicesStarted.compareAndSet(false, true)) {
                    runCatching { gatt.discoverServices() }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                val ch = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_DATA_UUID)
                if (status != BluetoothGatt.GATT_SUCCESS || ch == null) {
                    if (!readyChannel.isCompleted) readyChannel.complete(null)
                    return
                }
                runCatching { gatt.setCharacteristicNotification(ch, true) }
                val cccd = ch.getDescriptor(CCCD_UUID)
                if (cccd != null) {
                    val wroteDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                            android.bluetooth.BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(cccd)
                    }
                    if (!wroteDesc && !readyChannel.isCompleted) {
                        readyChannel.complete(Triple(gatt, ch, negotiatedMtu))
                    }
                } else if (!readyChannel.isCompleted) {
                    readyChannel.complete(Triple(gatt, ch, negotiatedMtu))
                }
            }

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int
            ) {
                val ch = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_DATA_UUID)
                if (!readyChannel.isCompleted) {
                    readyChannel.complete(if (ch != null) Triple(gatt, ch, negotiatedMtu) else null)
                }
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                currentChunkAck?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: return
                accumulateAndDispatchFrames(
                    bufferMap = incomingNotifyBuffers,
                    address = addr,
                    chunkBytes = value,
                    defaultDeviceName = session.targetName,
                    rssi = _state.value.smoothedRssi ?: _state.value.rssiThreshold
                )
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                accumulateAndDispatchFrames(
                    bufferMap = incomingNotifyBuffers,
                    address = addr,
                    chunkBytes = value,
                    defaultDeviceName = session.targetName,
                    rssi = _state.value.smoothedRssi ?: _state.value.rssiThreshold
                )
            }
        }

        try {
            activeGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            val triple = withTimeoutOrNull(GATT_CONNECT_TIMEOUT_MS) { readyChannel.await() }
            if (triple == null) {
                val reason = "Could not connect to ${session.targetName} over Bluetooth GATT"
                GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                    context, "GATT_CONNECT_FAILED", tid, session.targetName, reason, _state.value,
                    captureSnapshot = true, status = WatcherHealthStatus.STALL_DETECTED
                )
                GeminiDiagnosticWatcher.onHandshakeCompleted(false, reason)
                activeOutgoingTransfers.remove(tid)
                runCatching { activeGatt?.close() }
                _events.tryEmit(BleEvent.TransferRejectedOrTimedOut(tid, session.targetName, false, reason))
                return
            }

            val (gatt, ch, mtu) = triple
            val effectiveChunkSize = chunkSizeForMtu(mtu)

            // Step 1: Write lightweight Transfer Request and wait for Receiver Accept/Decline
            val requestFrame = BleChunkProtocol.encodeTransferRequest(
                transferId = tid,
                senderName = senderName,
                fileName = fileName,
                mimeType = mimeType,
                isVideo = isVideo,
                byteCount = mediaBytes.size.toLong(),
                isGroupShare = isGroupShare
            )
            val reqChunks = BleChunkProtocol.chunkBytes(requestFrame, effectiveChunkSize)
            for (chunk in reqChunks) {
                val ack = CompletableDeferred<Boolean>()
                currentChunkAck = ack
                val initiated = writeCharacteristicCompat(gatt, ch, chunk)
                val ok = if (initiated) withTimeoutOrNull(5_000L) { ack.await() } == true else false
                if (!ok) {
                    val reason = "Failed delivering share request to ${session.targetName}"
                    GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                        context, "REQUEST_WRITE_FAILED", tid, session.targetName, reason, _state.value,
                        captureSnapshot = true
                    )
                    GeminiDiagnosticWatcher.onHandshakeCompleted(false, reason)
                    activeOutgoingTransfers.remove(tid)
                    runCatching { gatt.disconnect(); gatt.close() }
                    _events.tryEmit(BleEvent.TransferRejectedOrTimedOut(tid, session.targetName, false, reason))
                    return
                }
            }

            GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                context, "AWAITING_ACCEPT", tid, session.targetName,
                "Waiting for ${session.targetName} to tap Accept", _state.value
            )

            val response = withTimeoutOrNull(ACCEPTANCE_TIMEOUT_MS) { session.responseDeferred.await() }
            if (response == null) {
                val reason = "No response from ${session.targetName} (timed out)"
                GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                    context, "ACCEPT_TIMEOUT", tid, session.targetName, reason, _state.value,
                    captureSnapshot = true, status = WatcherHealthStatus.STALL_DETECTED
                )
                GeminiDiagnosticWatcher.onHandshakeCompleted(false, reason)
                activeOutgoingTransfers.remove(tid)
                runCatching { gatt.disconnect(); gatt.close() }
                _events.tryEmit(BleEvent.TransferRejectedOrTimedOut(tid, session.targetName, false, reason))
                return
            }

            val accepted = response.accepted
            val responderName = response.responderName
            val declineReason = response.declineReason
            if (!accepted) {
                val reason = declineReason ?: "$responderName declined"
                GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                    context, "DECLINED", tid, responderName, reason, _state.value, captureSnapshot = false
                )
                GeminiDiagnosticWatcher.onHandshakeCompleted(false, reason)
                activeOutgoingTransfers.remove(tid)
                runCatching { gatt.disconnect(); gatt.close() }
                _events.tryEmit(BleEvent.TransferRejectedOrTimedOut(tid, responderName, true, reason))
                return
            }

            // Step 2: Receiver Accepted -> Transition to Sharing & try fast local TCP path first, BLE fallback second
            GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                context, "ACCEPTED", tid, responderName,
                "Accepted by $responderName; streaming ${mediaBytes.size} bytes", _state.value
            )
            _events.tryEmit(BleEvent.TransferAccepted(tid, responderName))

            val payload = BleChunkProtocol.encodeMediaPayload(
                senderName = senderName,
                fileName = fileName,
                mediaBytes = mediaBytes,
                mimeType = mimeType,
                isVideo = isVideo,
                isGroupShare = isGroupShare,
                transferId = tid
            )

            val socketHost = response.socketHost
            val socketPort = response.socketPort
            if (!socketHost.isNullOrBlank() && socketPort > 0) {
                val fastOk = LocalSocketTransferHelper.sendFrameOverSocket(
                    host = socketHost,
                    port = socketPort,
                    frame = payload
                ) { progress ->
                    _events.tryEmit(BleEvent.TransferProgress(tid, progress))
                }
                if (fastOk) {
                    GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                        context, "LOCAL_SOCKET_DELIVERED", tid, responderName,
                        "Fast local transfer saved to Gallery & verified by $responderName (${mediaBytes.size} bytes)",
                        _state.value
                    )
                    GeminiDiagnosticWatcher.onHandshakeCompleted(true, null)
                    activeOutgoingTransfers.remove(tid)
                    runCatching { gatt.disconnect(); gatt.close() }
                    _events.tryEmit(BleEvent.TransferCompleted(tid, true, responderName, null))
                    return
                }
            }

            val dataChunks = BleChunkProtocol.chunkBytes(payload, effectiveChunkSize)
            for (idx in dataChunks.indices) {
                val ack = CompletableDeferred<Boolean>()
                currentChunkAck = ack
                val initiated = writeCharacteristicCompat(gatt, ch, dataChunks[idx])
                val ok = if (initiated) withTimeoutOrNull(6_000L) { ack.await() } == true else false
                if (!ok) {
                    val reason = "Transfer interrupted at chunk ${idx + 1}/${dataChunks.size} with $responderName"
                    GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                        context, "CHUNK_WRITE_FAILED", tid, responderName, reason, _state.value, captureSnapshot = true
                    )
                    GeminiDiagnosticWatcher.onHandshakeCompleted(false, reason)
                    activeOutgoingTransfers.remove(tid)
                    runCatching { gatt.disconnect(); gatt.close() }
                    _events.tryEmit(BleEvent.TransferCompleted(tid, false, responderName, reason))
                    return
                }
                val progress = ((idx + 1).toFloat() / dataChunks.size.toFloat()).coerceIn(0.08f, 0.96f)
                _events.tryEmit(BleEvent.TransferProgress(tid, progress))
            }

            // Step 3: Wait for verified Receiver Gallery Save + SHA-256 ACK before marking Shared
            val ackResult = withTimeoutOrNull(TRANSFER_ACK_TIMEOUT_MS) { session.ackDeferred.await() }
            activeOutgoingTransfers.remove(tid)
            runCatching { gatt.disconnect(); gatt.close() }

            if (ackResult == null || !ackResult.first) {
                val reason = ackResult?.second ?: "Transfer not acknowledged by $responderName"
                GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                    context, "ACK_MISSING", tid, responderName, reason, _state.value, captureSnapshot = true
                )
                GeminiDiagnosticWatcher.onHandshakeCompleted(false, reason)
                _events.tryEmit(BleEvent.TransferCompleted(tid, false, responderName, reason))
            } else {
                GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                    context, "ACK_VERIFIED", tid, responderName,
                    "Transfer saved to Gallery & verified by $responderName", _state.value
                )
                GeminiDiagnosticWatcher.onHandshakeCompleted(true, null)
                _events.tryEmit(BleEvent.TransferCompleted(tid, true, responderName, null))
            }
        } catch (e: Exception) {
            val reason = "GATT transfer exception: ${e.message}"
            GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                context, "EXCEPTION", tid, session.targetName, reason, _state.value, captureSnapshot = true
            )
            GeminiDiagnosticWatcher.onHandshakeCompleted(false, reason)
            activeOutgoingTransfers.remove(tid)
            runCatching { activeGatt?.close() }
            _events.tryEmit(BleEvent.TransferCompleted(tid, false, session.targetName, reason))
        } finally {
            incomingNotifyBuffers.remove(addr)
        }
    }

    fun respondToMediaTransferRequest(
        transferId: String,
        peerAddress: String?,
        accepted: Boolean,
        responderName: String
    ) {
        acceptedMediaTransfers[transferId] = accepted
        val endpoint = if (accepted) {
            val addr = peerAddress ?: transferPeerDevices[transferId]?.address ?: "LOCAL-SOCKET"
            LocalSocketTransferHelper.startReceiverServer(transferId) { frameBytes ->
                val decoded = BleChunkProtocol.decodePayload(frameBytes) ?: return@startReceiverServer false
                val (savedOk, _) = finalizeIncomingMediaFrame(
                    address = addr,
                    fallbackDeviceName = decoded.senderName ?: "Nearby Phone",
                    decoded = decoded
                )
                savedOk
            }
        } else {
            LocalSocketTransferHelper.stopReceiverServer(transferId)
            null
        }

        val frame = BleChunkProtocol.encodeTransferResponse(
            transferId = transferId,
            accepted = accepted,
            responderName = responderName,
            reason = if (accepted) null else "$responderName declined",
            socketHost = endpoint?.host,
            socketPort = endpoint?.port ?: 0
        )
        scope.launch {
            sendControlFrameToPeer(transferId, peerAddress, frame)
            GeminiDiagnosticWatcher.onTransferHandshakeEvent(
                context = context,
                stage = if (accepted) "RECEIVER_ACCEPTED" else "RECEIVER_DECLINED",
                transferId = transferId,
                targetName = responderName,
                detail = if (endpoint != null) {
                    "Sent TYPE_TRANSFER_RESPONSE(accepted=$accepted, fastSocket=${endpoint.host}:${endpoint.port})"
                } else {
                    "Sent TYPE_TRANSFER_RESPONSE(accepted=$accepted, bleOnly=true)"
                },
                bleState = _state.value
            )
        }
    }

    fun sendTransferAck(
        transferId: String,
        peerAddress: String?,
        success: Boolean,
        responderName: String,
        reason: String? = null
    ) {
        val frame = BleChunkProtocol.encodeTransferAck(
            transferId = transferId,
            success = success,
            responderName = responderName,
            reason = reason
        )
        scope.launch {
            sendControlFrameToPeer(transferId, peerAddress, frame)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun sendChunkedNotificationsToClient(
        device: BluetoothDevice,
        frame: ByteArray
    ): Boolean {
        if (!BlePermissions.hasConnectPermission(context)) return false
        val addr = device.address ?: return false
        val ch = gattServerChar ?: return false
        val server = gattServer ?: return false
        if (!connectedServerDevices.containsKey(addr)) return false

        val mutex = serverNotifyMutexes.getOrPut(addr) { Mutex() }
        return mutex.withLock {
            val mtu = serverDeviceMtus[addr] ?: 23
            val chunkSize = (mtu - 3).coerceIn(20, 480)
            val chunks = BleChunkProtocol.chunkBytes(frame, chunkSize)
            for (chunk in chunks) {
                val ack = CompletableDeferred<Boolean>()
                pendingNotificationAcks[addr] = ack
                val initiated = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        server.notifyCharacteristicChanged(device, ch, false, chunk) ==
                            android.bluetooth.BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        ch.value = chunk
                        @Suppress("DEPRECATION")
                        server.notifyCharacteristicChanged(device, ch, false)
                    }
                }.getOrDefault(false)
                if (!initiated) {
                    pendingNotificationAcks.remove(addr)
                    return@withLock false
                }
                val sentOk = withTimeoutOrNull(4_000L) { ack.await() } == true
                if (!sentOk) return@withLock false
            }
            true
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun sendControlFrameToPeer(
        transferId: String,
        peerAddress: String?,
        frame: ByteArray
    ) {
        if (!BlePermissions.hasConnectPermission(context)) return
        val device = transferPeerDevices[transferId]
            ?: peerAddress?.let {
                connectedServerDevices[it] ?: discoveredDevices[it]
                    ?: runCatching { bluetoothAdapter?.getRemoteDevice(it) }.getOrNull()
            }
            ?: return

        if (sendChunkedNotificationsToClient(device, frame)) {
            DebugLogger.log("GATT", "Delivered control frame ($transferId) via chunked GATT notify")
            return
        }

        // Fallback: open brief client GATT write to sender's GATT server
        writeOneShotPayloadToDevice(device, frame, device.address ?: "Sender")
    }

    @SuppressLint("MissingPermission")
    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        ch: BluetoothGattCharacteristic,
        chunk: ByteArray
    ): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(
                    ch,
                    chunk,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                ch.value = chunk
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(ch)
            }
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    private suspend fun writeOneShotPayloadToDevice(
        device: BluetoothDevice,
        payload: ByteArray,
        peerLabel: String
    ): Boolean {
        if (!BlePermissions.hasConnectPermission(context)) return false
        cancelClassicDiscoverySafe()
        val readyChannel = CompletableDeferred<Triple<BluetoothGatt, BluetoothGattCharacteristic, Int>?>()
        var currentWriteAck: CompletableDeferred<Boolean>? = null
        val servicesStarted = AtomicBoolean(false)
        var negotiatedMtu = 23
        var activeGatt: BluetoothGatt? = null

        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    runCatching { gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
                    val mtuReq = runCatching { gatt.requestMtu(512) }.getOrDefault(false)
                    if (!mtuReq) {
                        if (servicesStarted.compareAndSet(false, true)) {
                            runCatching { gatt.discoverServices() }
                        }
                    } else {
                        scope.launch {
                            delay(900L)
                            if (servicesStarted.compareAndSet(false, true)) {
                                runCatching { gatt.discoverServices() }
                            }
                        }
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!readyChannel.isCompleted) readyChannel.complete(null)
                    currentWriteAck?.complete(false)
                    runCatching { gatt.close() }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    negotiatedMtu = mtu.coerceIn(23, 517)
                }
                if (servicesStarted.compareAndSet(false, true)) {
                    runCatching { gatt.discoverServices() }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                val ch = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_DATA_UUID)
                if (!readyChannel.isCompleted) {
                    readyChannel.complete(
                        if (status == BluetoothGatt.GATT_SUCCESS && ch != null) {
                            Triple(gatt, ch, negotiatedMtu)
                        } else {
                            null
                        }
                    )
                }
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                currentWriteAck?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        return try {
            activeGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            val ready = withTimeoutOrNull(GATT_CONNECT_TIMEOUT_MS) { readyChannel.await() } ?: run {
                runCatching { activeGatt?.close() }
                return false
            }
            val (gatt, ch, mtu) = ready
            val chunks = BleChunkProtocol.chunkBytes(payload, chunkSizeForMtu(mtu))
            var allOk = chunks.isNotEmpty()
            for (chunk in chunks) {
                val ack = CompletableDeferred<Boolean>()
                currentWriteAck = ack
                val initiated = writeCharacteristicCompat(gatt, ch, chunk)
                val ok = if (initiated) withTimeoutOrNull(5_000L) { ack.await() } == true else false
                if (!ok) {
                    allOk = false
                    break
                }
            }
            runCatching {
                gatt.disconnect()
                gatt.close()
            }
            allOk
        } catch (e: Exception) {
            DebugLogger.log("GATT", "One-shot write error ($peerLabel): ${e.message}", "ERROR")
            runCatching { activeGatt?.close() }
            false
        }
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            val addr = device.address ?: return
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedServerDevices[addr] = device
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectedServerDevices.remove(addr)
                subscribedNotifyAddresses.remove(addr)
                serverDeviceMtus.remove(addr)
                pendingNotificationAcks.remove(addr)?.complete(false)
                serverNotifyMutexes.remove(addr)
                incomingWriteBuffers.remove(addr)
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            device.address?.let { serverDeviceMtus[it] = mtu.coerceIn(23, 517) }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            device.address?.let { addr ->
                pendingNotificationAcks.remove(addr)?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (!BlePermissions.hasConnectPermission(context)) return
            device.address?.let { subscribedNotifyAddresses.add(it) }
            if (responseNeeded) {
                runCatching {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (!BlePermissions.hasConnectPermission(context)) return
            val photoBytes = MediaStorageHelper.readContactPhotoBytesForBle(currentContactCard.photoPath)
            val bgBytes = if (currentContactCard.fullScreenBackgroundEnabled) {
                MediaStorageHelper.readContactPhotoBytesForBle(currentContactCard.backgroundPhotoPath, maxBytes = 18_000)
            } else {
                null
            }
            val payload = BleChunkProtocol.encodeContactPayload(currentContactCard, photoBytes, bgBytes)
            val slice = if (offset < payload.size) {
                payload.copyOfRange(offset, payload.size)
            } else {
                ByteArray(0)
            }
            runCatching {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (!BlePermissions.hasConnectPermission(context)) return
            val addr = device.address
            val peerName = runCatching { device.name }.getOrNull() ?: "Name Drop Phone"
            if (value != null && addr != null) {
                val now = System.currentTimeMillis()
                val assembler = incomingWriteBuffers.getOrPut(addr) { FrameAssembler(lastUpdateMs = now) }
                val completedFrames = mutableListOf<ByteArray>()

                synchronized(assembler) {
                    if (now - assembler.lastUpdateMs > FRAME_BUFFER_STALE_MS && assembler.stream.size() > 0) {
                        assembler.stream.reset()
                    }
                    assembler.lastUpdateMs = now
                    assembler.stream.write(value)
                    var accumulated = assembler.stream.toByteArray()
                    while (accumulated.size >= 8) {
                        val expectedLen = BleChunkProtocol.expectedTotalFrameLength(accumulated)
                        if (expectedLen == null) {
                            DebugLogger.log("GATT", "Invalid write frame header from $addr, resetting buffer", "WARN")
                            assembler.stream.reset()
                            incomingWriteBuffers.remove(addr)
                            accumulated = ByteArray(0)
                            break
                        }
                        if (accumulated.size < expectedLen) break
                        val frame = accumulated.copyOfRange(0, expectedLen)
                        completedFrames.add(frame)
                        val remaining = if (accumulated.size > expectedLen) {
                            accumulated.copyOfRange(expectedLen, accumulated.size)
                        } else {
                            ByteArray(0)
                        }
                        assembler.stream.reset()
                        if (remaining.isNotEmpty()) {
                            assembler.stream.write(remaining)
                        } else {
                            incomingWriteBuffers.remove(addr)
                        }
                        accumulated = remaining
                        if (accumulated.isEmpty()) break
                    }
                }

                for (frame in completedFrames) {
                    handleDecodedGattBytes(
                        address = addr,
                        deviceName = peerName,
                        bytes = frame,
                        rssi = _state.value.smoothedRssi ?: _state.value.rssiThreshold,
                        receivedDevice = device
                    )
                }
            }
            if (responseNeeded) {
                runCatching {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                }
            }
        }
    }
}
