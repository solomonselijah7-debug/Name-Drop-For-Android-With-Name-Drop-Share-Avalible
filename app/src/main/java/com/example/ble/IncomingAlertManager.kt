package com.example.ble

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.NameDropApp
import com.example.R
import com.example.ai.GeminiDiagnosticWatcher
import com.example.ai.YearlyUpdateSchedule
import com.example.data.ContactBookRepository
import com.example.data.DebugLogger
import com.example.data.MediaStorageHelper
import com.example.model.ContactCard
import com.example.model.GlowPreviewMode
import com.example.model.GlowThemeStyle
import com.example.ui.overlay.InOverlaySweepStageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Handles background proximity & incoming drop triggers when NameDrop is closed or backgrounded:
 * - Plays the full 6-stage camera-cutout star/burst/perimeter-sweep animation directly inside
 *   a full-screen translucent `TYPE_APPLICATION_OVERLAY` window over the user's current app
 *   (zero "Please open NameDrop" blocking screens).
 * - Transitions in-place inside the overlay window to Contact Card actions (Receive Only, Share Back,
 *   Call, Optional Open App, Dismiss) or Incoming Photo/Video Accept/Decline -> Sharing progress ring ->
 *   MediaStore Gallery save -> Shared confirmation.
 * - Logs overlay attachment & visibility bounds to [GeminiDiagnosticWatcher] for AI Fix Prompts.
 */
object IncomingAlertManager {

    const val EXTRA_FROM_BACKGROUND_PROXIMITY = "extra_from_background_proximity"
    const val EXTRA_BACKGROUND_PEER_NAME = "extra_background_peer_name"
    const val EXTRA_BACKGROUND_RSSI = "extra_background_rssi"
    const val EXTRA_BACKGROUND_KIND = "extra_background_kind"

    private const val CHANNEL_ALERTS = "namedrop_incoming_alerts"
    private const val NOTIFICATION_ID_INCOMING = 2042
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var activeOverlayRoot: FrameLayout? = null
    private var activeSweepView: InOverlaySweepStageView? = null
    private var activeOverlayToken: Long = 0L
    private var activeObserverJob: Job? = null

    private sealed interface InOverlayPayload {
        data class ProximityContact(
            val peerName: String,
            val rssi: Int,
            val contact: ContactCard? = null,
            val savedBadgeText: String? = null
        ) : InOverlayPayload

        data class MediaOffer(
            val transferId: String,
            val peerAddress: String?,
            val senderName: String,
            val fileName: String,
            val mimeType: String,
            val isVideo: Boolean,
            val fileSizeBytes: Long,
            val isGroup: Boolean
        ) : InOverlayPayload
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            val channel = NotificationChannel(
                CHANNEL_ALERTS,
                context.getString(R.string.notification_channel_alerts),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when a nearby phone drops a Contact Card, photo, or video"
                enableVibration(true)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private suspend fun resolveOverlayGlowTheme(contactGlow: GlowThemeStyle = GlowThemeStyle.NONE): GlowThemeStyle {
        val mode = runCatching { NameDropApp.prefsRepository.glowPreviewMode.first() }
            .getOrDefault(GlowPreviewMode.FORCE_WHITE_PINK_BLUE)
        val resolved = YearlyUpdateSchedule.resolveActiveGlowTheme(mode)
        return when {
            resolved != GlowThemeStyle.NONE -> resolved
            contactGlow != GlowThemeStyle.NONE -> contactGlow
            else -> GlowThemeStyle.WHITE_PINK_BLUE
        }
    }

    fun triggerBackgroundProximityLaunch(
        context: Context,
        peerName: String,
        rssi: Int,
        kind: String = "contact"
    ) {
        val launchIntent = buildLaunchIntent(context, peerName, rssi, kind)
        GeminiDiagnosticWatcher.onOverlayLaunchAttempt()

        if (Settings.canDrawOverlays(context)) {
            scope.launch {
                val glow = resolveOverlayGlowTheme()
                val mounted = showAnimatedOverlay(
                    context = context,
                    glowTheme = glow,
                    payload = InOverlayPayload.ProximityContact(
                        peerName = peerName,
                        rssi = rssi
                    ),
                    launchIntent = launchIntent,
                    launchModeTag = "TYPE_APPLICATION_OVERLAY_PROXIMITY"
                )
                if (!mounted) {
                    val activityStarted = runCatching {
                        context.startActivity(launchIntent)
                        true
                    }.getOrDefault(false)
                    GeminiDiagnosticWatcher.onOverlayLaunchResult(
                        context = context,
                        launchMode = if (activityStarted) "BACKGROUND_ACTIVITY_FALLBACK" else "NOTIFICATION_FALLBACK",
                        success = activityStarted,
                        detail = if (activityStarted) {
                            "System overlay blocked; launched MainActivity animation fallback for $peerName"
                        } else {
                            "System overlay and background activity launch blocked on ${Build.MANUFACTURER} ${Build.MODEL}"
                        }
                    )
                    if (!activityStarted) {
                        postTapToOpenNotification(
                            context = context,
                            title = "NameDrop • $peerName Nearby",
                            body = "Tap to view nearby NameDrop ($rssi dBm)",
                            customIntent = launchIntent
                        )
                    }
                }
            }
        } else {
            DebugLogger.log("Overlay", "Display Over Other Apps disabled; posting notification fallback", "INFO")
            GeminiDiagnosticWatcher.onOverlayFailure(
                context,
                "Display Over Other Apps disabled when peer ($peerName, $rssi dBm) detected in background"
            )
            postTapToOpenNotification(
                context = context,
                title = "NameDrop • $peerName Nearby",
                body = "Grant Display Over Other Apps for full in-overlay animation ($rssi dBm)",
                customIntent = launchIntent
            )
        }
    }

    fun showBackgroundContactPopup(
        context: Context,
        contact: ContactCard,
        rssi: Int = -45,
        savedStatusText: String? = "Contact saved",
        onAcceptOpenApp: () -> Unit,
        onDismiss: () -> Unit
    ) {
        val intent = buildLaunchIntent(
            context = context,
            peerName = contact.displayName.ifBlank { "Nearby Contact" },
            rssi = rssi,
            kind = "contact"
        )
        if (Settings.canDrawOverlays(context)) {
            scope.launch {
                val glow = resolveOverlayGlowTheme(contact.glowAccent)
                val shown = showAnimatedOverlay(
                    context = context,
                    glowTheme = glow,
                    payload = InOverlayPayload.ProximityContact(
                        peerName = contact.displayName.ifBlank { "Nearby Contact" },
                        rssi = rssi,
                        contact = contact,
                        savedBadgeText = savedStatusText
                    ),
                    launchIntent = intent,
                    launchModeTag = "TYPE_APPLICATION_OVERLAY_CONTACT",
                    onOpenAppAction = onAcceptOpenApp,
                    onDismissAction = onDismiss
                )
                if (!shown) {
                    postTapToOpenNotification(
                        context = context,
                        title = "${contact.displayName.ifBlank { "Nearby Phone" }} • Contact saved",
                        body = "Tap to view ${contact.phoneNumber.ifBlank { "Contact Card" }}",
                        customIntent = intent
                    )
                }
            }
        } else {
            GeminiDiagnosticWatcher.onOverlayLaunchResult(
                context = context,
                launchMode = "NOTIFICATION_CONTACT_FALLBACK",
                success = false,
                detail = "Display Over Other Apps disabled for in-overlay Contact Card animation"
            )
            postTapToOpenNotification(
                context = context,
                title = "${contact.displayName.ifBlank { "Nearby Phone" }} • Contact saved",
                body = "Tap to open NameDrop and view ${contact.phoneNumber}",
                customIntent = intent
            )
        }
    }

    fun showBackgroundMediaOffer(
        context: Context,
        transferId: String,
        peerAddress: String?,
        senderName: String,
        fileName: String,
        mimeType: String,
        isVideo: Boolean,
        fileSizeBytes: Long,
        isGroup: Boolean
    ) {
        val kindLabel = if (isVideo) "Video" else "Photo"
        val title = if (isGroup) "Group $kindLabel from $senderName" else "$kindLabel from $senderName"
        val intent = buildLaunchIntent(context, senderName, -44, "media")
        if (Settings.canDrawOverlays(context)) {
            scope.launch {
                val glow = resolveOverlayGlowTheme()
                val shown = showAnimatedOverlay(
                    context = context,
                    glowTheme = glow,
                    payload = InOverlayPayload.MediaOffer(
                        transferId = transferId,
                        peerAddress = peerAddress,
                        senderName = senderName,
                        fileName = fileName,
                        mimeType = mimeType,
                        isVideo = isVideo,
                        fileSizeBytes = fileSizeBytes,
                        isGroup = isGroup
                    ),
                    launchIntent = intent,
                    launchModeTag = "TYPE_APPLICATION_OVERLAY_MEDIA"
                )
                if (!shown) {
                    postTapToOpenNotification(
                        context = context,
                        title = title,
                        body = "Tap to Accept and save to Gallery",
                        customIntent = intent
                    )
                }
            }
        } else {
            GeminiDiagnosticWatcher.onOverlayFailure(
                context,
                "Display Over Other Apps disabled for incoming $kindLabel from $senderName"
            )
            postTapToOpenNotification(
                context = context,
                title = title,
                body = "Tap to Accept and save directly to Gallery",
                customIntent = intent
            )
        }
    }

    fun showBackgroundMediaAlert(
        context: Context,
        senderName: String,
        isVideo: Boolean,
        isGroup: Boolean
    ) {
        showBackgroundMediaOffer(
            context = context,
            transferId = "media_${System.currentTimeMillis()}",
            peerAddress = null,
            senderName = senderName,
            fileName = if (isVideo) "NameDrop_Video.mp4" else "NameDrop_Photo.jpg",
            mimeType = if (isVideo) "video/mp4" else "image/jpeg",
            isVideo = isVideo,
            fileSizeBytes = 0L,
            isGroup = isGroup
        )
    }

    private fun buildLaunchIntent(
        context: Context,
        peerName: String,
        rssi: Int,
        kind: String
    ): Intent = Intent(context, MainActivity::class.java).apply {
        addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        )
        putExtra(EXTRA_FROM_BACKGROUND_PROXIMITY, true)
        putExtra(EXTRA_BACKGROUND_PEER_NAME, peerName)
        putExtra(EXTRA_BACKGROUND_RSSI, rssi)
        putExtra(EXTRA_BACKGROUND_KIND, kind)
    }

    private fun showAnimatedOverlay(
        context: Context,
        glowTheme: GlowThemeStyle,
        payload: InOverlayPayload,
        launchIntent: Intent,
        launchModeTag: String,
        onOpenAppAction: () -> Unit = {},
        onDismissAction: () -> Unit = {}
    ): Boolean {
        val appCtx = context.applicationContext
        val token = ++activeOverlayToken
        removeOverlayImmediateOnMain(appCtx, expectedToken = null)

        return runCatching {
            val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val dp = { v: Float ->
                TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    v,
                    appCtx.resources.displayMetrics
                ).toInt()
            }

            val root = FrameLayout(appCtx)
            val cardSlot = FrameLayout(appCtx).apply {
                visibility = View.GONE
            }

            lateinit var sweepView: InOverlaySweepStageView
            sweepView = InOverlaySweepStageView(
                context = appCtx,
                glowTheme = glowTheme,
                onAnimationFinished = {
                    if (activeOverlayToken != token) return@InOverlaySweepStageView
                    sweepView.visibility = View.GONE
                    val contentCard = buildInOverlayCard(
                        appCtx = appCtx,
                        token = token,
                        glowTheme = glowTheme,
                        payload = payload,
                        launchIntent = launchIntent,
                        dp = dp,
                        onOpenAppAction = onOpenAppAction,
                        onDismissAction = onDismissAction
                    )
                    cardSlot.removeAllViews()
                    cardSlot.addView(
                        contentCard,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                            leftMargin = dp(16f)
                            rightMargin = dp(16f)
                            bottomMargin = dp(42f)
                        }
                    )
                    cardSlot.alpha = 0f
                    cardSlot.visibility = View.VISIBLE
                    cardSlot.animate().alpha(1f).setDuration(240L).start()
                }
            )

            root.addView(
                sweepView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            root.addView(
                cardSlot,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )

            root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    sweepView.startAnimation()
                }

                override fun onViewDetachedFromWindow(v: View) {
                    sweepView.stopAnimation()
                    if (activeOverlayToken == token) {
                        activeObserverJob?.cancel()
                        GeminiDiagnosticWatcher.onOverlayAttachVerified(
                            context = appCtx,
                            launchMode = launchModeTag,
                            attached = false,
                            hasVisibleBounds = false,
                            detail = "System overlay detached on ${Build.MANUFACTURER} ${Build.MODEL}",
                            bleState = NameDropApp.bleManager.state.value
                        )
                    }
                }
            })

            val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT
            )

            if (activeOverlayToken != token) return false
            wm.addView(root, params)
            activeOverlayRoot = root
            activeSweepView = sweepView

            mainHandler.postDelayed({
                if (activeOverlayToken == token && activeOverlayRoot === root) {
                    val visible = root.isAttachedToWindow && root.width > 0 && root.height > 0
                    GeminiDiagnosticWatcher.onOverlayAttachVerified(
                        context = appCtx,
                        launchMode = launchModeTag,
                        attached = root.isAttachedToWindow,
                        hasVisibleBounds = visible,
                        detail = if (visible) {
                            "Full in-overlay animation mounted over current app ($launchModeTag)"
                        } else {
                            "Overlay attached with zero bounds on ${Build.MANUFACTURER} ${Build.MODEL}"
                        },
                        bleState = NameDropApp.bleManager.state.value
                    )
                    if (visible) {
                        GeminiDiagnosticWatcher.onOverlayLaunchResult(
                            context = appCtx,
                            launchMode = launchModeTag,
                            success = true,
                            detail = "Playing full animation directly inside overlay"
                        )
                    }
                }
            }, 250L)

            true
        }.onFailure {
            DebugLogger.log("Overlay", "In-overlay animation failed: ${it.message}", "ERROR")
            GeminiDiagnosticWatcher.onOverlayFailure(appCtx, "WindowManager overlay failed: ${it.message}")
            GeminiDiagnosticWatcher.onOverlayLaunchResult(
                context = appCtx,
                launchMode = launchModeTag,
                success = false,
                detail = "WindowManager addView error: ${it.message}"
            )
        }.getOrDefault(false)
    }

    private fun buildInOverlayCard(
        appCtx: Context,
        token: Long,
        glowTheme: GlowThemeStyle,
        payload: InOverlayPayload,
        launchIntent: Intent,
        dp: (Float) -> Int,
        onOpenAppAction: () -> Unit,
        onDismissAction: () -> Unit
    ): LinearLayout {
        val strokeColor = when {
            glowTheme == GlowThemeStyle.WHITE_PINK_BLUE -> "#FF6EC7"
            payload is InOverlayPayload.ProximityContact && glowTheme == GlowThemeStyle.GREEN_GLOW -> "#34C759"
            payload is InOverlayPayload.ProximityContact && glowTheme == GlowThemeStyle.PURPLE_SURROUNDED -> "#AF52DE"
            payload is InOverlayPayload.ProximityContact && glowTheme == GlowThemeStyle.RED_EDGE -> "#FF3B30"
            else -> "#0A84FF"
        }

        val container = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(20f), dp(22f), dp(20f))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FC111827"))
                cornerRadius = dp(28f).toFloat()
                setStroke(dp(2.5f), Color.parseColor(strokeColor))
            }
            elevation = dp(24f).toFloat()
        }

        when (payload) {
            is InOverlayPayload.ProximityContact -> {
                val cardContact = payload.contact
                var currentSavedText = payload.savedBadgeText

                val headerRow = LinearLayout(appCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val ring = OverlayDropRing(appCtx)
                val titleCol = LinearLayout(appCtx).apply { orientation = LinearLayout.VERTICAL }
                val eyebrow = TextView(appCtx).apply {
                    text = "NAMEDROP • ${payload.rssi} dBm"
                    textSize = 11f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#64B5FF"))
                }
                val titleTv = TextView(appCtx).apply {
                    text = cardContact?.displayName?.ifBlank { payload.peerName } ?: payload.peerName
                    textSize = 22f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                }
                val subtitleTv = TextView(appCtx).apply {
                    text = cardContact?.phoneNumber?.ifBlank { "Hold close to swap or tap Receive Only" }
                        ?: "Connected nearby • Choose Share or Receive Only"
                    textSize = 14f
                    setTextColor(Color.parseColor("#CBD5E1"))
                }
                titleCol.addView(eyebrow)
                titleCol.addView(titleTv)
                titleCol.addView(subtitleTv)

                headerRow.addView(ring, LinearLayout.LayoutParams(dp(44f), dp(44f)).apply { marginEnd = dp(12f) })
                headerRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                container.addView(headerRow)

                val savedBadge = TextView(appCtx).apply {
                    text = "✓ ${currentSavedText ?: "Contact saved"}"
                    textSize = 12f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#86EFAC"))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#14532D"))
                        cornerRadius = dp(14f).toFloat()
                    }
                    setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                    visibility = if (currentSavedText.isNullOrBlank()) View.GONE else View.VISIBLE
                }
                container.addView(
                    savedBadge,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10f) }
                )

                val actionRow = LinearLayout(appCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                }

                val receiveOnlyBtn = Button(appCtx).apply {
                    text = "Receive Only"
                    isAllCaps = false
                    minimumHeight = dp(48f)
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#334155"))
                        cornerRadius = dp(24f).toFloat()
                    }
                    setOnClickListener {
                        NameDropApp.bleManager.setModes(
                            nameDropEnabled = true,
                            shareEnabled = false,
                            receiveListening = true,
                            awaitingMutualShare = false
                        )
                        subtitleTv.text = "Waiting for incoming Contact Card..."
                        text = "Waiting..."
                    }
                }

                val shareBtn = Button(appCtx).apply {
                    text = if (cardContact != null) "Share Back" else "Share"
                    isAllCaps = false
                    minimumHeight = dp(48f)
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#0A84FF"))
                        cornerRadius = dp(24f).toFloat()
                    }
                    setOnClickListener {
                        val btn = this
                        btn.isEnabled = false
                        ring.updateProgress(0.35f, sharing = true, done = false)
                        subtitleTv.text = "Sharing your Contact Card..."
                        scope.launch {
                            val myCard = runCatching { NameDropApp.prefsRepository.contactCard.first() }
                                .getOrDefault(ContactCard())
                            val (ok, target) = NameDropApp.bleManager.sendContactToNearestPeerAsync(
                                card = myCard,
                                asMutualHandshake = true
                            )
                            if (ok) {
                                NameDropApp.bleManager.setModes(
                                    nameDropEnabled = true,
                                    shareEnabled = false,
                                    awaitingMutualShare = true
                                )
                                NameDropApp.soundPlayer.playCompletionPing()
                                ring.updateProgress(1f, sharing = false, done = true)
                                btn.text = "Shared ✓"
                                subtitleTv.text = "Sent your Contact Card to ${target ?: payload.peerName}"
                            } else {
                                btn.isEnabled = true
                                ring.updateProgress(0f, sharing = false, done = false)
                                subtitleTv.text = "Hold phones closer and tap Share again"
                            }
                        }
                    }
                }

                actionRow.addView(
                    receiveOnlyBtn,
                    LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(8f) }
                )
                actionRow.addView(
                    shareBtn,
                    LinearLayout.LayoutParams(0, dp(48f), 1.15f)
                )
                container.addView(
                    actionRow,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(14f) }
                )

                val bottomRow = LinearLayout(appCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                val dismissBtn = Button(appCtx).apply {
                    text = "Dismiss"
                    isAllCaps = false
                    minimumHeight = dp(48f)
                    setTextColor(Color.parseColor("#FCA5A5"))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1E293B"))
                        cornerRadius = dp(24f).toFloat()
                    }
                    setOnClickListener {
                        NameDropApp.bleManager.setProximityTriggerLocked(false, resetCooldown = true)
                        dismissOverlay(appCtx)
                        onDismissAction()
                    }
                }
                bottomRow.addView(
                    dismissBtn,
                    LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(8f) }
                )

                val phone = cardContact?.phoneNumber?.takeIf { it.isNotBlank() }
                if (phone != null) {
                    val callBtn = Button(appCtx).apply {
                        text = "Call"
                        isAllCaps = false
                        minimumHeight = dp(48f)
                        setTextColor(Color.WHITE)
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#15803D"))
                            cornerRadius = dp(24f).toFloat()
                        }
                        setOnClickListener {
                            dismissOverlay(appCtx)
                            val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}")).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { appCtx.startActivity(dial) }
                        }
                    }
                    bottomRow.addView(
                        callBtn,
                        LinearLayout.LayoutParams(0, dp(48f), 0.85f).apply { marginEnd = dp(8f) }
                    )
                }

                val openBtn = Button(appCtx).apply {
                    text = "Open App"
                    isAllCaps = false
                    minimumHeight = dp(48f)
                    setTextColor(Color.parseColor("#E2E8F0"))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1E293B"))
                        cornerRadius = dp(24f).toFloat()
                    }
                    setOnClickListener {
                        dismissOverlay(appCtx)
                        onOpenAppAction()
                        runCatching { appCtx.startActivity(launchIntent) }
                    }
                }
                bottomRow.addView(openBtn, LinearLayout.LayoutParams(0, dp(48f), 0.9f))
                container.addView(
                    bottomRow,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8f) }
                )

                // Listen for incoming Contact Card bytes while overlay stays open
                activeObserverJob?.cancel()
                activeObserverJob = scope.launch {
                    NameDropApp.bleManager.events.collect { evt ->
                        if (activeOverlayToken != token) return@collect
                        val incomingCard = when (evt) {
                            is BluetoothLeManager.BleEvent.ContactReceived -> evt.contact to evt.photoBytes
                            is BluetoothLeManager.BleEvent.MutualShareHandshakeReceived -> evt.contact to evt.photoBytes
                            else -> null
                        } ?: return@collect
                        val saved = ContactBookRepository.autoSaveContactCard(
                            context = appCtx,
                            card = incomingCard.first,
                            photoBytes = incomingCard.second,
                            sourceLabel = "Overlay"
                        )
                        titleTv.text = incomingCard.first.displayName.ifBlank { payload.peerName }
                        subtitleTv.text = incomingCard.first.phoneNumber.ifBlank { "Contact Card received" }
                        savedBadge.text = "✓ ${saved?.statusText ?: "Contact saved"}"
                        savedBadge.visibility = View.VISIBLE
                        ring.updateProgress(1f, sharing = false, done = true)
                        NameDropApp.soundPlayer.playCompletionPing()
                    }
                }
            }

            is InOverlayPayload.MediaOffer -> {
                val kindLabel = if (payload.isVideo) "Video" else "Photo"
                val headerRow = LinearLayout(appCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val ring = OverlayDropRing(appCtx)
                val titleCol = LinearLayout(appCtx).apply { orientation = LinearLayout.VERTICAL }
                val eyebrow = TextView(appCtx).apply {
                    text = if (payload.isGroup) "NAMEDROP SHARE • GROUP $kindLabel".uppercase() else "NAMEDROP SHARE • INCOMING $kindLabel".uppercase()
                    textSize = 11f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#64B5FF"))
                }
                val titleTv = TextView(appCtx).apply {
                    text = "${payload.senderName} wants to share a $kindLabel"
                    textSize = 18f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                }
                val sizeLabel = if (payload.fileSizeBytes > 0L) {
                    val kb = (payload.fileSizeBytes / 1024L).coerceAtLeast(1L)
                    if (kb >= 1024L) "${kb / 1024L} MB" else "$kb KB"
                } else {
                    "Ready"
                }
                val subtitleTv = TextView(appCtx).apply {
                    text = "${payload.fileName} • $sizeLabel"
                    textSize = 13.5f
                    setTextColor(Color.parseColor("#CBD5E1"))
                }
                titleCol.addView(eyebrow)
                titleCol.addView(titleTv)
                titleCol.addView(subtitleTv)
                headerRow.addView(ring, LinearLayout.LayoutParams(dp(44f), dp(44f)).apply { marginEnd = dp(12f) })
                headerRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                container.addView(headerRow)

                val btnRow = LinearLayout(appCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                val declineBtn = Button(appCtx).apply {
                    text = "Decline"
                    isAllCaps = false
                    minimumHeight = dp(48f)
                    setTextColor(Color.parseColor("#FCA5A5"))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1E293B"))
                        cornerRadius = dp(24f).toFloat()
                    }
                    setOnClickListener {
                        scope.launch {
                            val myName = runCatching { NameDropApp.prefsRepository.contactCard.first().displayName }
                                .getOrDefault("My Phone").ifBlank { "My Phone" }
                            NameDropApp.bleManager.respondToMediaTransferRequest(
                                transferId = payload.transferId,
                                peerAddress = payload.peerAddress,
                                accepted = false,
                                responderName = myName
                            )
                        }
                        dismissOverlay(appCtx)
                        onDismissAction()
                    }
                }
                val acceptBtn = Button(appCtx).apply {
                    text = "Accept"
                    isAllCaps = false
                    minimumHeight = dp(48f)
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#0A84FF"))
                        cornerRadius = dp(24f).toFloat()
                    }
                }
                acceptBtn.setOnClickListener {
                    acceptBtn.isEnabled = false
                    declineBtn.isEnabled = false
                    acceptBtn.text = "Receiving..."
                    subtitleTv.text = "Receiving $kindLabel from ${payload.senderName}..."
                    ring.updateProgress(0.24f, sharing = true, done = false)

                    scope.launch {
                        val myName = runCatching { NameDropApp.prefsRepository.contactCard.first().displayName }
                            .getOrDefault("My Phone").ifBlank { "My Phone" }
                        NameDropApp.bleManager.respondToMediaTransferRequest(
                            transferId = payload.transferId,
                            peerAddress = payload.peerAddress,
                            accepted = true,
                            responderName = myName
                        )
                    }
                }

                btnRow.addView(
                    declineBtn,
                    LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(10f) }
                )
                btnRow.addView(acceptBtn, LinearLayout.LayoutParams(0, dp(48f), 1.25f))
                container.addView(
                    btnRow,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(14f) }
                )

                activeObserverJob?.cancel()
                activeObserverJob = scope.launch {
                    NameDropApp.bleManager.events.collect { evt ->
                        if (activeOverlayToken != token) return@collect
                        when (evt) {
                            is BluetoothLeManager.BleEvent.PhotoOfferReceived -> {
                                if (evt.transferId == null || evt.transferId == payload.transferId) {
                                    ring.updateProgress(0.85f, sharing = true, done = false)
                                    val savedUri = evt.savedGalleryUri ?: MediaStorageHelper.saveMediaToGallery(
                                        context = appCtx,
                                        mediaBytes = evt.photoBytes,
                                        displayName = evt.fileName,
                                        mimeType = evt.mimeType,
                                        isVideo = evt.isVideo
                                    )
                                    if (savedUri != null) {
                                        NameDropApp.soundPlayer.playCompletionPing()
                                        ring.updateProgress(1f, sharing = false, done = true)
                                        titleTv.text = "Shared ✓"
                                        subtitleTv.text = "$kindLabel from ${evt.senderName} saved to Gallery"
                                        acceptBtn.text = "Saved ✓"
                                        acceptBtn.background = GradientDrawable().apply {
                                            setColor(Color.parseColor("#34C759"))
                                            cornerRadius = dp(24f).toFloat()
                                        }
                                        delay(2200L)
                                        if (activeOverlayToken == token) dismissOverlay(appCtx)
                                    } else {
                                        ring.updateProgress(0f, sharing = false, done = false)
                                        subtitleTv.text = "Could not save $kindLabel to Gallery"
                                        declineBtn.isEnabled = true
                                        declineBtn.text = "Close"
                                    }
                                }
                            }

                            is BluetoothLeManager.BleEvent.TransferCompleted -> {
                                if (evt.transferId == payload.transferId && !evt.success) {
                                    ring.updateProgress(0f, sharing = false, done = false)
                                    subtitleTv.text = evt.reason ?: "Transfer interrupted"
                                    declineBtn.isEnabled = true
                                    declineBtn.text = "Close"
                                }
                            }

                            else -> Unit
                        }
                    }
                }
            }
        }

        return container
    }

    fun dismissOverlay(context: Context) {
        val appCtx = context.applicationContext
        val targetToken = activeOverlayToken
        removeOverlayImmediateOnMain(appCtx, expectedToken = targetToken)
    }

    private fun removeOverlayImmediateOnMain(context: Context, expectedToken: Long?) {
        val doRemove = {
            if (expectedToken == null || expectedToken == activeOverlayToken) {
                activeObserverJob?.cancel()
                activeObserverJob = null
                activeSweepView?.stopAnimation()
                activeSweepView = null
                activeOverlayRoot?.let { view ->
                    runCatching {
                        val wm = context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                        wm.removeViewImmediate(view)
                    }
                    activeOverlayRoot = null
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            doRemove()
        } else {
            mainHandler.post { doRemove() }
        }
    }

    private fun postTapToOpenNotification(
        context: Context,
        title: String,
        body: String,
        customIntent: Intent? = null
    ) {
        ensureChannels(context)
        val intent = customIntent ?: Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_namedrop_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(NOTIFICATION_ID_INCOMING, notification)
    }

    private class OverlayDropRing(context: Context) : View(context) {
        private var progress = 0f
        private var sharing = false
        private var done = false

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#330A84FF")
            style = Paint.Style.STROKE
            strokeWidth = 8f
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 8f
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
        }
        private val rect = RectF()

        fun updateProgress(progress: Float, sharing: Boolean, done: Boolean) {
            this.progress = progress.coerceIn(0f, 1f)
            this.sharing = sharing
            this.done = done
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = (minOf(width, height) / 2f) - 6f
            bgPaint.color = if (done) Color.parseColor("#3334C759") else Color.parseColor("#240A84FF")
            canvas.drawCircle(cx, cy, r, bgPaint)
            rect.set(cx - r, cy - r, cx + r, cy + r)
            canvas.drawOval(rect, trackPaint)
            if (sharing || done) {
                arcPaint.color = if (done) Color.parseColor("#34C759") else Color.parseColor("#0A84FF")
                val sweep = if (done) 360f else (progress * 360f).coerceAtLeast(30f)
                canvas.drawArc(rect, -90f, sweep, false, arcPaint)
            }
            textPaint.color = if (done) Color.parseColor("#34C759") else Color.parseColor("#64B5FF")
            val symbol = if (done) "✓" else "✦"
            val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(symbol, cx, baseline, textPaint)
        }
    }
}
