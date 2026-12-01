package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.MediaStorageHelper
import com.example.model.BleProximityState
import com.example.model.PhotoTransferState
import com.example.model.TransferPhase
import com.example.ui.components.IosCapsuleSwitch
import com.example.ui.components.IosGroupedSection
import com.example.ui.components.IosHairlineDivider
import com.example.ui.components.IosIconBadge
import com.example.ui.components.LuxuryAmbientBackground
import com.example.ui.components.LuxuryPrimaryButton
import com.example.ui.components.LuxuryScreenHeader
import com.example.ui.components.LuxurySecondaryButton
import com.example.ui.components.NameDropBrandMark
import com.example.ui.components.PhoneTapIllustration
import com.example.ui.theme.IosIndigo
import com.example.ui.theme.LocalIosColors

@Composable
fun NameDropShareScreen(
    isShareEnabled: Boolean,
    bleState: BleProximityState,
    selectedPhotoUri: Uri?,
    transferState: PhotoTransferState,
    contentPadding: PaddingValues,
    onToggleShare: (Boolean) -> Unit,
    onEnableShareQuietly: () -> Unit,
    onStartReceiveListening: () -> Unit,
    onStopReceiveListening: () -> Unit,
    onSelectPhoto: (Uri?) -> Unit,
    onStartSingleShare: () -> Unit,
    onStartGroupShare: () -> Unit,
    onResetTransfer: () -> Unit
) {
    val ios = LocalIosColors.current
    val context = LocalContext.current

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onSelectPhoto(uri)
        }
    }

    val isSelectedVideo = remember(selectedPhotoUri) {
        selectedPhotoUri != null && MediaStorageHelper.isVideoUri(context, selectedPhotoUri)
    }
    val selectedVideoThumb = remember(selectedPhotoUri, isSelectedVideo) {
        if (isSelectedVideo && selectedPhotoUri != null) {
            MediaStorageHelper.extractVideoThumbnail(context, selectedPhotoUri)?.asImageBitmap()
        } else {
            null
        }
    }

    LuxuryAmbientBackground {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(contentPadding)
                .padding(horizontal = 22.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            LuxuryScreenHeader(
                title = "Veylora Share",
                eyebrow = "Drop Engine • High-Speed Media",
                trailingBadge = if (isShareEnabled) "ARMED" else "OFF",
                leadingContent = {
                    NameDropBrandMark(size = 46.dp, showHalo = false)
                }
            )

            Text(
                text = "Veylora Share stays ready in the background for photos and videos from Gallery or apps. Requires receiver Accept before transferring.",
                style = MaterialTheme.typography.bodyMedium,
                color = ios.labelSecondary
            )

            IosGroupedSection(header = "Background Readiness") {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    PhoneTapIllustration()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IosIconBadge(
                            icon = Icons.Rounded.Share,
                            badgeColor = if (isShareEnabled) ios.green else ios.blue
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Veylora Share Ready",
                                style = MaterialTheme.typography.titleMedium,
                                color = ios.labelPrimary
                            )
                            Text(
                                text = if (isShareEnabled) {
                                    "Ready in background • Share from Gallery anytime"
                                } else {
                                    "Turn on for background Gallery & photo/video drops"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = ios.labelSecondary
                            )
                        }
                        IosCapsuleSwitch(
                            checked = isShareEnabled,
                            onCheckedChange = onToggleShare,
                            testTag = "share_enable_switch"
                        )
                    }
                }
            }

            // Always allow tapping Receive or Select Photo/Video directly
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (bleState.isReceiveListening) {
                        LuxuryPrimaryButton(
                            text = "Listening...",
                            icon = Icons.Rounded.Download,
                            onClick = onStartReceiveListening,
                            accentStart = ios.green,
                            accentEnd = Color(0xFF12B76A),
                            testTag = "receive_nearby_photo_button",
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        LuxurySecondaryButton(
                            text = "Receive",
                            icon = Icons.Rounded.Download,
                            onClick = onStartReceiveListening,
                            testTag = "receive_nearby_photo_button",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    LuxuryPrimaryButton(
                        text = "Photo / Video",
                        icon = Icons.Rounded.PhotoLibrary,
                        onClick = {
                            if (!isShareEnabled) onEnableShareQuietly()
                            mediaPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        testTag = "pick_photo_to_share_button",
                        modifier = Modifier.weight(1f)
                    )
                }

                // Active Receive Listening Card ("Waiting for nearby device...")
                AnimatedVisibility(visible = bleState.isReceiveListening) {
                    IosGroupedSection {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp)
                                .testTag("receive_waiting_card"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                color = ios.blue,
                                strokeWidth = 3.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Waiting for nearby device...",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = ios.labelPrimary
                                )
                                Text(
                                    text = bleState.nearestDeviceName?.let {
                                        "Nearby signal: $it (${bleState.smoothedRssi ?: bleState.nearestRssi ?: "--"} dBm) • Advertising active"
                                    } ?: "Bluetooth scanning & advertising active. Hold sending phone close.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ios.labelSecondary
                                )
                            }
                            TextButton(
                                onClick = onStopReceiveListening,
                                modifier = Modifier.testTag("stop_receive_listening_button")
                            ) {
                                Text("Stop", color = ios.red)
                            }
                        }
                    }
                }

                // Selected Photo / Video Preview + Share Nearby / Group Share
                if (selectedPhotoUri != null) {
                    IosGroupedSection(
                        header = if (isSelectedVideo) "Selected Video Ready" else "Selected Photo Ready",
                        footer = "Tap Share, then hold this phone against another phone. The receiver prompts Accept and saves to Gallery."
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(210.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color.Black)
                            ) {
                                if (isSelectedVideo && selectedVideoThumb != null) {
                                    Image(
                                        bitmap = selectedVideoThumb,
                                        contentDescription = "Selected video thumbnail",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    AsyncImage(
                                        model = selectedPhotoUri,
                                        contentDescription = "Selected media to share",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                if (isSelectedVideo) {
                                    Surface(
                                        shape = CircleShape,
                                        color = Color.Black.copy(alpha = 0.65f),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayCircle,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = "VIDEO",
                                                color = Color.White,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }

                            val isShareBusy = transferState.phase == TransferPhase.WAITING_ACCEPTANCE ||
                                transferState.phase == TransferPhase.SWEEPING ||
                                transferState.phase == TransferPhase.TRANSFERRING

                            LuxuryPrimaryButton(
                                text = when {
                                    transferState.phase == TransferPhase.WAITING_ACCEPTANCE -> "Waiting Accept..."
                                    transferState.phase == TransferPhase.HOLD_TO_SHARE -> "Hold Phones Together..."
                                    isShareBusy -> "Sharing..."
                                    isSelectedVideo -> "Share Video Nearby"
                                    else -> "Share Photo Nearby"
                                },
                                icon = Icons.Rounded.Send,
                                enabled = !isShareBusy,
                                onClick = onStartSingleShare,
                                testTag = "start_single_photo_share_button"
                            )

                            IosHairlineDivider()

                            LuxuryPrimaryButton(
                                text = if (isShareBusy && transferState.isGroupShare) {
                                    if (transferState.phase == TransferPhase.WAITING_ACCEPTANCE) {
                                        "Waiting for Group Accept..."
                                    } else {
                                        "Sharing with Group..."
                                    }
                                } else {
                                    "Start Step-by-Step Group Share"
                                },
                                icon = Icons.Rounded.Groups,
                                enabled = !isShareBusy,
                                accentStart = IosIndigo,
                                accentEnd = Color(0xFF4338CA),
                                onClick = onStartGroupShare,
                                testTag = "start_group_photo_share_button"
                            )
                        }
                    }
                }
            }

            // Transfer status & completion card
            AnimatedVisibility(visible = transferState.phase != TransferPhase.IDLE && !bleState.isReceiveListening) {
                IosGroupedSection {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp)
                            .testTag("transfer_status_card"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        when (transferState.phase) {
                            TransferPhase.SAVED -> Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = ios.green,
                                modifier = Modifier.size(40.dp)
                            )

                            TransferPhase.HOLD_TO_SHARE,
                            TransferPhase.WAITING_NEARBY,
                            TransferPhase.WAITING_ACCEPTANCE -> Icon(
                                imageVector = Icons.Rounded.BluetoothSearching,
                                contentDescription = null,
                                tint = ios.blue,
                                modifier = Modifier.size(38.dp)
                            )

                            TransferPhase.SWEEPING -> CircularProgressIndicator(
                                modifier = Modifier.size(34.dp),
                                color = ios.blue,
                                strokeWidth = 3.dp
                            )

                            else -> Unit
                        }

                        Text(
                            text = transferState.statusText,
                            style = MaterialTheme.typography.titleMedium,
                            color = ios.labelPrimary
                        )

                        if (transferState.phase == TransferPhase.HOLD_TO_SHARE ||
                            transferState.phase == TransferPhase.WAITING_NEARBY
                        ) {
                            val telemetryLine = when {
                                bleState.isMatchedPeerReady && bleState.nearestDeviceName != null ->
                                    "Locked onto ${bleState.nearestDeviceName} (${bleState.smoothedRssi ?: bleState.nearestRssi} dBm)..."
                                bleState.nearestDeviceName != null ->
                                    "Nearby: ${bleState.nearestDeviceName} (${bleState.smoothedRssi ?: bleState.nearestRssi ?: "--"} dBm) — bring closer (target ${bleState.rssiThreshold} dBm)"
                                else ->
                                    "BLE scanning & advertising active • Keep the other phone unlocked nearby"
                            }
                            Text(
                                text = telemetryLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = ios.labelSecondary
                            )
                        }

                        if (transferState.phase == TransferPhase.TRANSFERRING) {
                            LinearProgressIndicator(
                                progress = { transferState.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(CircleShape),
                                color = ios.blue
                            )
                        }

                        transferState.savedGalleryUri?.let { savedUri ->
                            if (!transferState.isVideo) {
                                AsyncImage(
                                    model = savedUri,
                                    contentDescription = "Saved media preview",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(180.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                )
                            }
                        }

                        if (transferState.phase == TransferPhase.SAVED ||
                            transferState.phase == TransferPhase.DECLINED ||
                            transferState.phase == TransferPhase.ERROR ||
                            transferState.phase == TransferPhase.HOLD_TO_SHARE ||
                            transferState.phase == TransferPhase.WAITING_ACCEPTANCE
                        ) {
                            Button(
                                onClick = onResetTransfer,
                                shape = CircleShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("photo_transfer_done_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (transferState.phase == TransferPhase.SAVED) ios.blue else ios.secondaryFill,
                                    contentColor = if (transferState.phase == TransferPhase.SAVED) Color.White else ios.labelPrimary
                                )
                            ) {
                                Text(
                                    text = if (transferState.phase == TransferPhase.HOLD_TO_SHARE ||
                                        transferState.phase == TransferPhase.WAITING_ACCEPTANCE
                                    ) "Cancel" else "Done",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(120.dp))
        }
    }
}
