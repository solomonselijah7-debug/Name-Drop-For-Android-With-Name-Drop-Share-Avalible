package com.example.ui.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.NameDropApp
import com.example.ai.GeminiDiagnosticWatcher
import com.example.ble.BlePermissions
import com.example.ble.BleProximityService
import com.example.ble.BluetoothLeManager
import com.example.data.DebugLogger
import com.example.data.MediaStorageHelper
import com.example.model.SweepTarget
import com.example.model.TransferPhase
import com.example.model.WatcherHealthStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OverlayShareUiState(
    val isActive: Boolean = false,
    val isStaging: Boolean = false,
    val title: String = "NameDrop Share",
    val statusMessage: String = "Hold this phone against another phone to share photo",
    val peerLine: String = "Searching for nearby NameDrop device...",
    val progress: Float = 0f,
    val isArmed: Boolean = false,
    val isAwaitingAcceptance: Boolean = false,
    val isReceiveOnlyWaiting: Boolean = false,
    val isReceiveCompleted: Boolean = false,
    val isSharing: Boolean = false,
    val isSharedComplete: Boolean = false,
    val isError: Boolean = false,
    val isVideo: Boolean = false,
    val isMultiple: Boolean = false,
    val itemCount: Int = 1,
    val previewBitmap: Bitmap? = null,
    val fallbackNotice: String? = null,
    val needsBluetoothSetup: Boolean = false,
    val canOpenFullApp: Boolean = false,
    val targetDeviceName: String? = null,
    val targetDeviceAddress: String? = null,
    val targetRssi: Int? = null,
    val activeTransferId: String? = null,
    val playSweepOverlay: Boolean = false,
    val incomingOfferTransferId: String? = null,
    val incomingOfferPeerAddress: String? = null,
    val incomingOfferSenderName: String? = null,
    val incomingOfferFileName: String? = null,
    val incomingOfferIsVideo: Boolean = false,
    val incomingOfferFileSizeBytes: Long = 0L
)

/**
 * Shared coordinator for Gallery / external app "NameDrop Share" via a compact floating popup/overlay.
 *
 * Strict anti-fake transfer contract:
 * - Never transitions to "Sharing" or "Shared" on a timer or without a real discovered NameDrop BLE peer
 *   within the configured RSSI proximity range.
 * - Shows the discovered target device name + ID + RSSI, sends `TYPE_TRANSFER_REQUEST`, and displays
 *   "Waiting for [Device Name] to accept...".
 * - Plays the full in-overlay animation (`playSweepOverlay`) + circular Sharing ring ONLY after the
 *   receiver taps Accept, and marks "Shared" ONLY when verified ACK arrives from the receiver.
 */
object FloatingShareOverlayCoordinator {

    private val scope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }

    private val _uiState = MutableStateFlow(OverlayShareUiState())
    val uiState: StateFlow<OverlayShareUiState> = _uiState.asStateFlow()

    private var stagedPayload: MediaStorageHelper.ReadMediaPayload? = null
    private var senderDisplayName: String = "My Phone"
    private var sessionActive: Boolean = false
    private var transferInFlight: Boolean = false
    private var activeTransferId: String? = null
    private var activeIncomingOfferId: String? = null
    private var sessionGeneration: Long = 0L
    private var isDismissing: Boolean = false
    private var collectorJob: Job? = null
    private var autoDismissJob: Job? = null
    private var onDismissRequestCallback: (() -> Unit)? = null

    fun resolveShareActionLabel(state: OverlayShareUiState): String = when {
        state.needsBluetoothSetup -> "Enable Bluetooth"
        state.isSharedComplete -> "Shared ✓"
        state.isSharing -> "Sharing..."
        state.isAwaitingAcceptance -> "Waiting Accept..."
        state.isArmed -> "Hold Phones Close..."
        state.isError && state.itemCount == 0 -> "Open App"
        state.isError -> "Retry Share"
        else -> "Share"
    }

    fun resolveReceiveActionLabel(state: OverlayShareUiState): String = when {
        state.isReceiveCompleted -> "Received ✓"
        state.isReceiveOnlyWaiting -> "Waiting..."
        else -> "Receive Only"
    }

    fun shouldAllowBackdropDismiss(state: OverlayShareUiState): Boolean =
        !state.isActive || state.isSharedComplete || state.isReceiveCompleted

    fun armWaitingState(state: OverlayShareUiState): OverlayShareUiState {
        val kindWord = if (state.isVideo) "video" else "photo"
        val discoveredLine = state.targetDeviceName?.let { name ->
            val rssiLabel = state.targetRssi?.let { " ($it dBm)" } ?: ""
            "Ready target: $name$rssiLabel"
        } ?: "Searching for nearby NameDrop device..."
        return state.copy(
            isArmed = true,
            isAwaitingAcceptance = false,
            isReceiveOnlyWaiting = false,
            isReceiveCompleted = false,
            isError = false,
            isSharing = false,
            statusMessage = "Hold this phone against another phone to share $kindWord",
            peerLine = discoveredLine
        )
    }

    fun armReceiveOnlyWaitingState(state: OverlayShareUiState): OverlayShareUiState {
        return state.copy(
            isArmed = false,
            isAwaitingAcceptance = false,
            isReceiveOnlyWaiting = true,
            isReceiveCompleted = false,
            isError = false,
            isSharing = false,
            isSharedComplete = false,
            progress = 0f,
            statusMessage = "Waiting...",
            peerLine = "Receive Only active — hold near another phone to receive",
            incomingOfferTransferId = null
        )
    }

    fun buildUnreadableShareErrorState(
        title: String = "NameDrop Share",
        message: String,
        peerLine: String
    ): OverlayShareUiState {
        return OverlayShareUiState(
            isActive = true,
            isStaging = false,
            title = title,
            statusMessage = message,
            peerLine = peerLine,
            isError = true,
            itemCount = 0,
            canOpenFullApp = true
        )
    }

    fun beginStagingImmediate(
        context: Context,
        uris: List<Uri>,
        hintMime: String?,
        isMultiple: Boolean
    ): Long {
        val appCtx = context.applicationContext
        val myGen = ++sessionGeneration
        isDismissing = false
        transferInFlight = false
        activeTransferId = null
        activeIncomingOfferId = null
        stagedPayload = null
        autoDismissJob?.cancel()
        collectorJob?.cancel()

        val firstUri = uris.firstOrNull()
        val isVideo = hintMime?.startsWith("video/") == true ||
            (firstUri != null && MediaStorageHelper.isVideoUri(appCtx, firstUri, hintMime))
        val kindWord = if (isVideo) "video" else "photo"

        sessionActive = true
        _uiState.value = OverlayShareUiState(
            isActive = true,
            isStaging = true,
            title = if (isMultiple && uris.size > 1) "NameDrop Share (${uris.size})" else "NameDrop Share",
            statusMessage = "Hold this phone against another phone to share $kindWord",
            peerLine = "Preparing $kindWord & Bluetooth proximity...",
            isVideo = isVideo,
            isMultiple = isMultiple,
            itemCount = uris.size
        )
        return myGen
    }

    fun showShareErrorState(
        context: Context,
        title: String = "NameDrop Share",
        message: String,
        peerLine: String
    ) {
        val appCtx = context.applicationContext
        ++sessionGeneration
        isDismissing = false
        transferInFlight = false
        activeTransferId = null
        activeIncomingOfferId = null
        stagedPayload = null
        autoDismissJob?.cancel()
        collectorJob?.cancel()
        sessionActive = true

        _uiState.value = buildUnreadableShareErrorState(
            title = title,
            message = message,
            peerLine = peerLine
        )

        GeminiDiagnosticWatcher.captureFailureSnapshot(
            context = appCtx,
            triggerReason = "Floating gallery share error: $message",
            status = WatcherHealthStatus.ISSUE_DETECTED,
            bleState = NameDropApp.bleManager.state.value,
            transferPhase = TransferPhase.ERROR,
            sweepTarget = SweepTarget.EXTERNAL_SHARE_DROP,
            isTestOnlyMode = false
        )
    }

    suspend fun stageAndStartSession(
        context: Context,
        uris: List<Uri>,
        mimeTypes: List<String>,
        isMultiple: Boolean,
        expectedGeneration: Long? = null
    ): Boolean {
        if (uris.isEmpty()) {
            showShareErrorState(
                context = context,
                message = "No media selected from Gallery",
                peerLine = "Tap Open App or try sharing from Gallery again"
            )
            return false
        }
        val appCtx = context.applicationContext
        val hintMime = mimeTypes.firstOrNull()
        val myGen = expectedGeneration ?: beginStagingImmediate(
            context = appCtx,
            uris = uris,
            hintMime = hintMime,
            isMultiple = isMultiple
        )
        if (sessionGeneration != myGen) return false

        val firstUri = uris.first()
        val isVideo = hintMime?.startsWith("video/") == true ||
            MediaStorageHelper.isVideoUri(appCtx, firstUri, hintMime)
        val kindWord = if (isVideo) "video" else "photo"

        senderDisplayName = runCatching {
            NameDropApp.prefsRepository.contactCard.first().displayName.ifBlank { "My Phone" }
        }.getOrDefault("My Phone")

        val payload = withContext(Dispatchers.IO) {
            MediaStorageHelper.readMediaPayload(
                context = appCtx,
                uri = firstUri,
                hintMime = hintMime
            )
        }
        if (sessionGeneration != myGen) return false

        if (payload == null) {
            DebugLogger.log("ShareOverlay", "Could not read staged URI from external share intent", "ERROR")
            _uiState.value = OverlayShareUiState(
                isActive = true,
                isStaging = false,
                title = if (isMultiple && uris.size > 1) "NameDrop Share (${uris.size})" else "NameDrop Share",
                statusMessage = "Unable to read shared $kindWord from gallery",
                peerLine = "Grant media access or try sharing again",
                isError = true,
                isVideo = isVideo,
                isMultiple = isMultiple,
                itemCount = uris.size,
                canOpenFullApp = true
            )
            GeminiDiagnosticWatcher.captureFailureSnapshot(
                context = appCtx,
                triggerReason = "Failed to decode shared URI ($firstUri, mime=$hintMime)",
                status = WatcherHealthStatus.ISSUE_DETECTED,
                bleState = NameDropApp.bleManager.state.value,
                transferPhase = TransferPhase.ERROR,
                sweepTarget = SweepTarget.EXTERNAL_SHARE_DROP,
                isTestOnlyMode = false
            )
            return false
        }

        stagedPayload = payload

        val previewBmp = withContext(Dispatchers.Default) {
            runCatching {
                if (payload.isVideo) {
                    MediaStorageHelper.extractVideoThumbnailFromBytes(appCtx, payload.bytes)
                } else {
                    BitmapFactory.decodeByteArray(payload.bytes, 0, payload.bytes.size)
                }
            }.getOrNull()
        }

        if (sessionGeneration != myGen) return false

        val readiness = BlePermissions.evaluateReadiness(appCtx)
        val mediaKind = if (payload.isVideo) "video" else "photo"
        val needsBt = !readiness.canProceedToContactSetup
        val qualified = if (!needsBt) {
            NameDropApp.bleManager.getBestQualifiedNameDropPeer(requireThreshold = true)
        } else {
            null
        }

        _uiState.value = _uiState.value.copy(
            isActive = true,
            isStaging = false,
            title = if (isMultiple && uris.size > 1) "NameDrop Share (${uris.size})" else "NameDrop Share",
            statusMessage = if (needsBt) {
                "Turn on Bluetooth & Location to share this $mediaKind"
            } else {
                "Hold this phone against another phone to share $mediaKind"
            },
            peerLine = when {
                needsBt -> "Bluetooth or Location permission needed"
                qualified != null -> "Target Ready: ${qualified.displayName} (${qualified.rssi} dBm)"
                else -> "Searching for nearby NameDrop device..."
            },
            progress = 0f,
            isArmed = false,
            isAwaitingAcceptance = false,
            isReceiveOnlyWaiting = false,
            isReceiveCompleted = false,
            isSharing = false,
            isSharedComplete = false,
            isError = false,
            isVideo = payload.isVideo,
            isMultiple = isMultiple,
            itemCount = uris.size,
            previewBitmap = previewBmp,
            needsBluetoothSetup = needsBt,
            canOpenFullApp = needsBt,
            targetDeviceName = qualified?.displayName,
            targetDeviceAddress = qualified?.address,
            targetRssi = qualified?.rssi
        )

        if (!needsBt) {
            startBleDiscovery(appCtx, myGen, receiveListening = false)
            if (qualified != null) {
                beginRealTransferRequest(appCtx, qualified, myGen)
            }
        }
        return true
    }

    fun hasStagedPayload(): Boolean = stagedPayload != null

    fun setFallbackNotice(notice: String?) {
        _uiState.value = _uiState.value.copy(fallbackNotice = notice)
    }

    fun setDismissCallback(callback: (() -> Unit)?) {
        onDismissRequestCallback = callback
    }

    fun onSweepAnimationCompleted() {
        _uiState.value = _uiState.value.copy(playSweepOverlay = false)
    }

    fun triggerShareNow(context: Context) {
        val appCtx = context.applicationContext
        val payload = stagedPayload
        if (payload == null) {
            _uiState.value = _uiState.value.copy(
                isError = true,
                canOpenFullApp = true,
                statusMessage = "Shared media not ready",
                peerLine = "Tap Open App or re-share from Gallery"
            )
            return
        }
        val myGen = sessionGeneration
        val readiness = BlePermissions.evaluateReadiness(appCtx)
        if (!readiness.canProceedToContactSetup) {
            _uiState.value = _uiState.value.copy(
                needsBluetoothSetup = true,
                canOpenFullApp = true,
                statusMessage = "Enable Bluetooth & Location first",
                isError = true
            )
            return
        }

        val ble = NameDropApp.bleManager
        val qualified = ble.getBestQualifiedNameDropPeer(requireThreshold = true)
        if (qualified == null) {
            _uiState.value = armWaitingState(
                _uiState.value.copy(
                    targetDeviceName = null,
                    targetDeviceAddress = null,
                    targetRssi = null
                )
            )
            startBleDiscovery(appCtx, myGen, receiveListening = false)
            return
        }

        _uiState.value = armWaitingState(
            _uiState.value.copy(
                targetDeviceName = qualified.displayName,
                targetDeviceAddress = qualified.address,
                targetRssi = qualified.rssi
            )
        )
        startBleDiscovery(appCtx, myGen, receiveListening = false)
        beginRealTransferRequest(appCtx, qualified, myGen)
    }

    fun triggerReceiveOnlyWaiting(context: Context) {
        val appCtx = context.applicationContext
        val myGen = sessionGeneration
        val readiness = BlePermissions.evaluateReadiness(appCtx)
        if (!readiness.canProceedToContactSetup) {
            _uiState.value = _uiState.value.copy(
                needsBluetoothSetup = true,
                canOpenFullApp = true,
                statusMessage = "Enable Bluetooth & Location first",
                isError = true
            )
            return
        }

        transferInFlight = false
        activeTransferId = null
        activeIncomingOfferId = null
        autoDismissJob?.cancel()
        _uiState.value = armReceiveOnlyWaitingState(_uiState.value)
        startBleDiscovery(appCtx, myGen, receiveListening = true)
    }

    fun acceptIncomingOfferInOverlay() {
        val st = _uiState.value
        val tid = st.incomingOfferTransferId ?: return
        activeIncomingOfferId = tid
        val responder = senderDisplayName.ifBlank { "My Phone" }
        _uiState.value = st.copy(
            incomingOfferTransferId = null,
            isSharing = true,
            progress = 0.2f,
            statusMessage = "Receiving from ${st.incomingOfferSenderName ?: "Sender"}...",
            peerLine = "Transferring ${st.incomingOfferFileName ?: "media"}..."
        )
        NameDropApp.bleManager.respondToMediaTransferRequest(
            transferId = tid,
            peerAddress = st.incomingOfferPeerAddress,
            accepted = true,
            responderName = responder
        )
    }

    fun declineIncomingOfferInOverlay() {
        val st = _uiState.value
        val tid = st.incomingOfferTransferId ?: return
        activeIncomingOfferId = null
        val responder = senderDisplayName.ifBlank { "My Phone" }
        NameDropApp.bleManager.respondToMediaTransferRequest(
            transferId = tid,
            peerAddress = st.incomingOfferPeerAddress,
            accepted = false,
            responderName = responder
        )
        _uiState.value = armReceiveOnlyWaitingState(st)
    }

    fun dismissSession(context: Context, expectedGeneration: Long? = null) {
        if (expectedGeneration != null && expectedGeneration != sessionGeneration) return
        if (isDismissing) return
        isDismissing = true
        try {
            sessionGeneration++
            sessionActive = false
            transferInFlight = false
            activeTransferId = null
            activeIncomingOfferId = null
            stagedPayload = null
            autoDismissJob?.cancel()
            autoDismissJob = null
            collectorJob?.cancel()
            collectorJob = null
            GeminiDiagnosticWatcher.cancelHandshakeWatchdog()
            NameDropApp.bleManager.setModes(
                nameDropEnabled = NameDropApp.bleManager.state.value.isNameDropEnabled,
                shareEnabled = true,
                receiveListening = false
            )
            FloatingShareOverlayWindow.dismiss(context.applicationContext)
            _uiState.value = OverlayShareUiState(isActive = false)
            val cb = onDismissRequestCallback
            onDismissRequestCallback = null
            cb?.invoke()
        } finally {
            isDismissing = false
        }
    }

    private fun startBleDiscovery(appCtx: Context, myGen: Long, receiveListening: Boolean) {
        val ble = NameDropApp.bleManager
        ble.clearCooldownForImmediateShare()
        ble.setModes(nameDropEnabled = true, shareEnabled = true, receiveListening = receiveListening)
        ble.ensureLowLatencyScan()
        BleProximityService.startService(appCtx, lowPower = false)

        collectorJob?.cancel()
        collectorJob = scope.launch {
            launch {
                ble.state.collect { st ->
                    val current = _uiState.value
                    if (!sessionActive || sessionGeneration != myGen || transferInFlight ||
                        current.isAwaitingAcceptance || current.isSharedComplete ||
                        current.isReceiveCompleted || current.incomingOfferTransferId != null
                    ) {
                        return@collect
                    }
                    val qualifiedName = if (st.isMatchedPeerReady) st.nearestDeviceName else null
                    val peerLine = when {
                        qualifiedName != null -> {
                            val rssi = st.smoothedRssi ?: st.nearestRssi ?: st.rssiThreshold
                            if (current.isReceiveOnlyWaiting) {
                                "Nearby: $qualifiedName ($rssi dBm) • Waiting for incoming drop..."
                            } else {
                                "Target Ready: $qualifiedName ($rssi dBm)"
                            }
                        }
                        st.nearestDeviceName != null -> {
                            val rssi = st.smoothedRssi ?: st.nearestRssi ?: st.rssiThreshold
                            "Hold closer to ${st.nearestDeviceName} ($rssi dBm)"
                        }
                        current.isReceiveOnlyWaiting -> "Receive Only active — hold near another phone to receive"
                        current.isArmed -> "Hold this phone against another phone..."
                        else -> "Searching for nearby NameDrop device..."
                    }
                    _uiState.value = current.copy(
                        peerLine = peerLine,
                        targetDeviceName = qualifiedName ?: current.targetDeviceName,
                        targetDeviceAddress = if (qualifiedName != null) st.nearestDeviceAddress else null,
                        targetRssi = if (qualifiedName != null) (st.smoothedRssi ?: st.nearestRssi) else null
                    )
                }
            }
            launch {
                ble.events.collect { event ->
                    if (!sessionActive || sessionGeneration != myGen) return@collect
                    when (event) {
                        is BluetoothLeManager.BleEvent.ProximityMatched -> {
                            val current = _uiState.value
                            if (!transferInFlight && !current.isAwaitingAcceptance &&
                                !current.isSharedComplete && !current.isReceiveOnlyWaiting && !current.isReceiveCompleted
                            ) {
                                val target = ble.getBestQualifiedNameDropPeer(requireThreshold = true)
                                if (target != null) {
                                    beginRealTransferRequest(appCtx, target, myGen)
                                }
                            }
                        }

                        is BluetoothLeManager.BleEvent.PhotoOfferRequested -> {
                            if (_uiState.value.isReceiveOnlyWaiting) {
                                NameDropApp.soundPlayer.playSweepSyncedChime()
                                val kind = if (event.isVideo) "video" else "photo"
                                _uiState.value = _uiState.value.copy(
                                    statusMessage = "Incoming $kind from ${event.senderName}",
                                    peerLine = "Tap Accept to save to Gallery",
                                    incomingOfferTransferId = event.transferId,
                                    incomingOfferPeerAddress = event.deviceAddress,
                                    incomingOfferSenderName = event.senderName,
                                    incomingOfferFileName = event.fileName,
                                    incomingOfferIsVideo = event.isVideo,
                                    incomingOfferFileSizeBytes = event.fileSizeBytes
                                )
                            }
                        }

                        is BluetoothLeManager.BleEvent.PhotoOfferReceived -> {
                            if (_uiState.value.isReceiveOnlyWaiting || activeIncomingOfferId == event.transferId) {
                                activeIncomingOfferId = null
                                val savedUri = MediaStorageHelper.saveMediaToGallery(
                                    context = appCtx,
                                    mediaBytes = event.photoBytes,
                                    displayName = event.fileName,
                                    mimeType = event.mimeType,
                                    isVideo = event.isVideo
                                )
                                val kind = if (event.isVideo) "Video" else "Photo"
                                if (savedUri != null) {
                                    NameDropApp.soundPlayer.playCompletionPing()
                                    _uiState.value = _uiState.value.copy(
                                        isReceiveOnlyWaiting = false,
                                        isSharing = false,
                                        isReceiveCompleted = true,
                                        canOpenFullApp = true,
                                        progress = 1f,
                                        statusMessage = "Received $kind ✓",
                                        peerLine = "Saved to Gallery from ${event.senderName}",
                                        incomingOfferTransferId = null
                                    )
                                } else {
                                    _uiState.value = _uiState.value.copy(
                                        isReceiveOnlyWaiting = false,
                                        isSharing = false,
                                        isError = true,
                                        canOpenFullApp = true,
                                        statusMessage = "Could not save $kind to Gallery",
                                        peerLine = "Tap Open App to retry",
                                        incomingOfferTransferId = null
                                    )
                                }
                            }
                        }

                        is BluetoothLeManager.BleEvent.TransferRequested -> {
                            if (event.transferId == activeTransferId) {
                                _uiState.value = _uiState.value.copy(
                                    isArmed = true,
                                    isAwaitingAcceptance = true,
                                    isSharing = false,
                                    isError = false,
                                    targetDeviceName = event.targetName,
                                    targetDeviceAddress = event.deviceAddress,
                                    targetRssi = event.rssi,
                                    statusMessage = "Waiting for ${event.targetName} to accept...",
                                    peerLine = "Target: ${event.targetName} (${event.rssi} dBm) • Accept prompt sent"
                                )
                            }
                        }

                        is BluetoothLeManager.BleEvent.TransferAccepted -> {
                            if (event.transferId == activeTransferId) {
                                _uiState.value = _uiState.value.copy(
                                    isAwaitingAcceptance = false,
                                    isSharing = true,
                                    isArmed = true,
                                    playSweepOverlay = true,
                                    progress = 0.08f,
                                    statusMessage = "Sharing",
                                    peerLine = "Accepted by ${event.peerName} • Sending..."
                                )
                            }
                        }

                        is BluetoothLeManager.BleEvent.TransferProgress -> {
                            if (transferInFlight && (event.transferId == null || event.transferId == activeTransferId)) {
                                _uiState.value = _uiState.value.copy(
                                    isAwaitingAcceptance = false,
                                    isSharing = true,
                                    isArmed = true,
                                    progress = event.progress.coerceIn(0.08f, 0.96f),
                                    statusMessage = "Sharing"
                                )
                            }
                        }

                        is BluetoothLeManager.BleEvent.TransferRejectedOrTimedOut -> {
                            if (event.transferId == activeTransferId) {
                                transferInFlight = false
                                activeTransferId = null
                                GeminiDiagnosticWatcher.cancelHandshakeWatchdog()
                                _uiState.value = _uiState.value.copy(
                                    isArmed = false,
                                    isAwaitingAcceptance = false,
                                    isSharing = false,
                                    isSharedComplete = false,
                                    isError = true,
                                    playSweepOverlay = false,
                                    progress = 0f,
                                    statusMessage = if (event.declined) {
                                        "${event.peerName} declined"
                                    } else {
                                        "No response from ${event.peerName}"
                                    },
                                    peerLine = "${event.reason} • Hold phones together and tap Share to retry"
                                )
                            }
                        }

                        is BluetoothLeManager.BleEvent.TransferCompleted -> {
                            if (transferInFlight && (event.transferId == null || event.transferId == activeTransferId)) {
                                transferInFlight = false
                                activeTransferId = null
                                finishTransfer(appCtx, event.peerName, event.success, event.reason, myGen)
                            }
                        }

                        else -> Unit
                    }
                }
            }
        }
    }

    private fun beginRealTransferRequest(
        appCtx: Context,
        target: BluetoothLeManager.DiscoveredTarget,
        myGen: Long
    ) {
        val payload = stagedPayload ?: return
        if (!sessionActive || sessionGeneration != myGen || transferInFlight) return

        val reqTarget = NameDropApp.bleManager.requestMediaTransferToTarget(
            targetAddress = target.address,
            senderName = senderDisplayName,
            fileName = payload.fileName,
            mediaBytes = payload.bytes,
            mimeType = payload.mimeType,
            isVideo = payload.isVideo,
            isGroupShare = _uiState.value.isMultiple
        )

        if (reqTarget == null) {
            val kindWord = if (payload.isVideo) "video" else "photo"
            _uiState.value = _uiState.value.copy(
                isArmed = true,
                isAwaitingAcceptance = false,
                isSharing = false,
                progress = 0f,
                statusMessage = "Hold this phone against another phone to share $kindWord",
                peerLine = "Searching for nearby NameDrop device..."
            )
            NameDropApp.bleManager.ensureLowLatencyScan()
            return
        }

        transferInFlight = true
        // Track exact transferId emitted via TransferRequested / active state
        scope.launch {
            NameDropApp.bleManager.events.first { evt ->
                if (evt is BluetoothLeManager.BleEvent.TransferRequested && evt.deviceAddress == reqTarget.address) {
                    activeTransferId = evt.transferId
                    true
                } else {
                    false
                }
            }
        }

        _uiState.value = _uiState.value.copy(
            isArmed = true,
            isAwaitingAcceptance = true,
            isReceiveOnlyWaiting = false,
            isSharing = false,
            isSharedComplete = false,
            isError = false,
            progress = 0f,
            targetDeviceName = reqTarget.displayName,
            targetDeviceAddress = reqTarget.address,
            targetRssi = reqTarget.rssi,
            statusMessage = "Waiting for ${reqTarget.displayName} to accept...",
            peerLine = "Target: ${reqTarget.displayName} (${reqTarget.rssi} dBm) • Accept prompt sent"
        )

        GeminiDiagnosticWatcher.startHandshakeWatchdog(
            context = appCtx,
            label = "${payload.fileName} -> ${reqTarget.displayName}",
            bleStateProvider = { NameDropApp.bleManager.state.value },
            transferPhaseProvider = {
                if (_uiState.value.isAwaitingAcceptance) TransferPhase.WAITING_ACCEPTANCE else TransferPhase.TRANSFERRING
            },
            sweepTargetProvider = { SweepTarget.EXTERNAL_SHARE_DROP },
            isTestOnlyProvider = { false }
        )
    }

    private fun finishTransfer(
        appCtx: Context,
        peerName: String,
        success: Boolean,
        reason: String?,
        myGen: Long
    ) {
        if (sessionGeneration != myGen) return
        GeminiDiagnosticWatcher.cancelHandshakeWatchdog()
        if (success) {
            GeminiDiagnosticWatcher.onHandshakeCompleted(true, null)
            NameDropApp.soundPlayer.playCompletionPing()
            _uiState.value = _uiState.value.copy(
                isArmed = false,
                isAwaitingAcceptance = false,
                isSharing = false,
                isSharedComplete = true,
                isError = false,
                playSweepOverlay = false,
                progress = 1f,
                statusMessage = "Shared",
                peerLine = "Confirmed & saved by $peerName"
            )
            autoDismissJob?.cancel()
            autoDismissJob = scope.launch {
                delay(2400L)
                dismissSession(appCtx, expectedGeneration = myGen)
            }
        } else {
            GeminiDiagnosticWatcher.captureFailureSnapshot(
                context = appCtx,
                triggerReason = reason ?: "Floating gallery share interrupted with $peerName",
                status = WatcherHealthStatus.ISSUE_DETECTED,
                bleState = NameDropApp.bleManager.state.value,
                transferPhase = TransferPhase.ERROR,
                sweepTarget = SweepTarget.EXTERNAL_SHARE_DROP,
                isTestOnlyMode = false
            )
            _uiState.value = _uiState.value.copy(
                isArmed = false,
                isAwaitingAcceptance = false,
                isSharing = false,
                isSharedComplete = false,
                isError = true,
                canOpenFullApp = true,
                playSweepOverlay = false,
                progress = 0f,
                statusMessage = "Share interrupted",
                peerLine = reason ?: "Hold phones closer and tap Share to retry"
            )
        }
    }
}
