package com.example.ui.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.util.TypedValue
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.View
import com.example.NameDropApp
import com.example.audio.ShareSoundPlayer
import com.example.model.GlowThemeStyle
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hardware-accelerated native Android Canvas view rendering the full 6-stage audio-locked
 * NameDrop animation directly inside a floating overlay window (outside the main app):
 *
 * 1. Two Dolphins Swim Around the Star & Disappear (0.00 -> 0.28).
 * 2. Star Goes Up & Bursts into 40 sparkles + mini stars (0.28 -> 0.42).
 * 3. Star Comes Back to Life & Goes Up into the camera cutout (0.42 -> 0.56).
 * 4. Soft full-screen radial flash (0.54 -> 0.66).
 * 5. Thick perimeter trails sweep down both edges from the camera cutout (0.64 -> 0.94).
 * 6. Bottom-center convergence bloom, then calls [onAnimationFinished] (0.94 -> 1.00).
 */
class InOverlaySweepStageView(
    context: Context,
    private val glowTheme: GlowThemeStyle = GlowThemeStyle.NONE,
    private val onAnimationFinished: () -> Unit
) : View(context) {

    private data class Sparkle(
        val angleRad: Float,
        val distFactor: Float,
        val radiusDp: Float,
        val isMiniStar: Boolean
    )

    private data class DolphinPose(
        val x: Float,
        val y: Float,
        val tangentDeg: Float,
        val facingScaleY: Float,
        val depthSin: Float,
        val depthScale: Float,
        val wakeXs: FloatArray,
        val wakeYs: FloatArray,
        val index: Int
    )

    private val sparkles = List(40) { idx ->
        Sparkle(
            angleRad = idx * 2.399963f,
            distFactor = 0.28f + ((idx % 7) / 6f) * 0.72f,
            radiusDp = 1.6f + (idx % 4) * 1.0f,
            isMiniStar = idx % 5 == 0
        )
    }

    private val totalDurationMs = ShareSoundPlayer.SWEEP_ANIMATION_DURATION_MS.toFloat()
    private var normalizedTime = 0f
    private var maxSeenMs = 0L
    private var startWallMs = 0L
    private var running = false
    private var completed = false
    private var cutoutRect: Rect? = null
    private var burstHapticFired = false
    private var flashHapticFired = false

    private val isWhitePinkBlue =
        glowTheme == GlowThemeStyle.WHITE_PINK_BLUE || glowTheme == GlowThemeStyle.NONE
    private val auroraWhite = Color.WHITE
    private val auroraPink = Color.parseColor("#FF6EC7")
    private val auroraPinkDeep = Color.parseColor("#FF3B9A")
    private val auroraBlue = Color.parseColor("#2E90FA")
    private val auroraBlueBright = Color.parseColor("#60C5FF")

    private val primaryColor: Int
    private val deepColor: Int
    private val brightColor: Int

    init {
        val (p, d, b) = when (glowTheme) {
            GlowThemeStyle.RED_EDGE -> Triple("#FF3B30", "#D92D20", "#FF8A80")
            GlowThemeStyle.GREEN_GLOW -> Triple("#34C759", "#1B8E3E", "#86EFAC")
            GlowThemeStyle.PURPLE_SURROUNDED -> Triple("#AF52DE", "#7B2CBF", "#D8B4FE")
            GlowThemeStyle.WHITE_PINK_BLUE, GlowThemeStyle.NONE -> Triple("#FF6EC7", "#2E90FA", "#FFFFFF")
        }
        primaryColor = Color.parseColor(p)
        deepColor = Color.parseColor(d)
        brightColor = Color.parseColor(b)
    }

    private val starDeepColor = if (isWhitePinkBlue) auroraBlue else deepColor
    private val starPrimaryColor = if (isWhitePinkBlue) auroraPink else primaryColor
    private val starBrightColor = if (isWhitePinkBlue) auroraWhite else brightColor

    private val dolphin1Highlight = auroraWhite
    private val dolphin1Mid = if (isWhitePinkBlue) auroraBlueBright else brightColor
    private val dolphin1Deep = if (isWhitePinkBlue) auroraBlue else deepColor

    private val dolphin2Highlight = auroraWhite
    private val dolphin2Mid = if (isWhitePinkBlue) Color.parseColor("#FFA6DF") else Color.parseColor("#7DD3FC")
    private val dolphin2Deep = if (isWhitePinkBlue) auroraPink else primaryColor

    private val backdropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(196, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val diffusionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tempPath = Path()
    private val dolphinBodyPath = Path()
    private val dolphinFlipperPath = Path()
    private val leftPath = Path()
    private val rightPath = Path()
    private val leftSeg = Path()
    private val rightSeg = Path()
    private val leftMeasure = PathMeasure()
    private val rightMeasure = PathMeasure()
    private val ovalRect = RectF()
    private val windowLoc = IntArray(2)

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running || completed) return
            val elapsedWall = (System.currentTimeMillis() - startWallMs).coerceAtLeast(0L)
            val playerPos = NameDropApp.soundPlayer.getCurrentPositionMs()
            val currentMs = maxOf(maxSeenMs, maxOf(playerPos, elapsedWall))
            maxSeenMs = currentMs
            normalizedTime = (currentMs / totalDurationMs).coerceIn(0f, 1f)

            if (!burstHapticFired && currentMs >= 1650L) {
                burstHapticFired = true
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            if (!flashHapticFired && currentMs >= 2700L) {
                flashHapticFired = true
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }

            invalidate()

            if (currentMs >= totalDurationMs.toLong()) {
                completed = true
                running = false
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onAnimationFinished()
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    fun startAnimation() {
        if (running || completed) return
        running = true
        completed = false
        maxSeenMs = 0L
        normalizedTime = 0f
        startWallMs = System.currentTimeMillis()
        burstHapticFired = false
        flashHapticFired = false
        NameDropApp.soundPlayer.playSweepSyncedChime()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun stopAnimation() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            cutoutRect = rootWindowInsets?.displayCutout?.boundingRects?.minByOrNull { it.top }
        }
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Semi-translucent cinema wash keeping user context visible underneath
        canvas.drawRect(0f, 0f, w, h, backdropPaint)

        getLocationOnScreen(windowLoc)
        val offsetX = windowLoc[0].toFloat()
        val offsetY = windowLoc[1].toFloat()

        val cameraX: Float
        val cameraY: Float
        val cameraRadius: Float
        val rect = cutoutRect
        if (rect != null && !rect.isEmpty) {
            cameraX = (rect.exactCenterX() - offsetX).coerceIn(dp(24f), w - dp(24f))
            cameraY = (rect.exactCenterY() - offsetY).coerceAtLeast(dp(16f))
            cameraRadius = (minOf(rect.width(), rect.height()) / 2f).coerceIn(dp(9f), dp(24f))
        } else {
            cameraX = w * 0.5f
            cameraY = dp(24f)
            cameraRadius = dp(14f)
        }

        val centerStageX = w * 0.5f
        val centerStageY = h * 0.44f
        val burstApexX = w * 0.5f
        val burstApexY = (cameraY + (centerStageY - cameraY) * 0.44f).coerceAtLeast(cameraY + dp(84f))
        val t = normalizedTime

        // Luxury ambient obsidian aurora mist behind the animation
        val stageFocalY = if (t < 0.28f) centerStageY else burstApexY
        val mistRadius = maxOf(w, h) * 0.58f
        fillPaint.shader = RadialGradient(
            w * 0.5f,
            stageFocalY,
            mistRadius.coerceAtLeast(1f),
            intArrayOf(
                withAlpha(if (isWhitePinkBlue) auroraPink else primaryColor, 0.16f),
                withAlpha(if (isWhitePinkBlue) auroraBlue else deepColor, 0.12f),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(w * 0.5f, stageFocalY, mistRadius, fillPaint)
        fillPaint.shader = null

        // Stage 1: Two Dolphins Swim Around the Star & Disappear (0.00 -> 0.28)
        if (t < 0.28f) {
            val s1 = (t / 0.28f).coerceIn(0f, 1f)
            val starEntry = (s1 / 0.14f).coerceIn(0f, 1f)
            val starRadius = (dp(26f) + dp(4f) * sin(s1 * PI.toFloat() * 3f)) *
                (0.45f + 0.55f * easeOutCubic(starEntry))

            val dolphinFadeIn = (s1 / 0.12f).coerceIn(0f, 1f)
            val dissolveProg = if (s1 > 0.74f) ((s1 - 0.74f) / 0.26f).coerceIn(0f, 1f) else 0f
            val dolphinAlpha = dolphinFadeIn * (1f - easeInOutCubic(dissolveProg))

            val orbitRx = dp(92f) * (1f + 0.16f * dissolveProg)
            val orbitRy = dp(44f) * (1f + 0.16f * dissolveProg)
            val tiltRad = -0.22f
            val cosTilt = cos(tiltRad)
            val sinTilt = sin(tiltRad)
            val baseTheta = s1 * (2f * PI.toFloat()) * 1.38f - 0.35f
            val swimPhase = s1 * 26f

            fun computePose(angleOffset: Float, index: Int): DolphinPose {
                val theta = baseTheta + angleOffset
                val ex = cos(theta) * orbitRx
                val ey = sin(theta) * orbitRy
                val px = centerStageX + ex * cosTilt - ey * sinTilt
                val py = centerStageY + ex * sinTilt + ey * cosTilt

                val dex = -sin(theta) * orbitRx
                val dey = cos(theta) * orbitRy
                val vx = dex * cosTilt - dey * sinTilt
                val vy = dex * sinTilt + dey * cosTilt
                val deg = (atan2(vy, vx) * 180f / PI.toFloat())
                val facing = if (vx < 0f) -1f else 1f
                val dSin = sin(theta)
                val dScale = (0.94f + 0.18f * dSin) * (1f - 0.42f * dissolveProg)

                val wakeXs = FloatArray(8)
                val wakeYs = FloatArray(8)
                for (step in 0 until 8) {
                    val wt = theta - (step + 1) * 0.085f
                    val wex = cos(wt) * orbitRx
                    val wey = sin(wt) * orbitRy
                    wakeXs[step] = centerStageX + wex * cosTilt - wey * sinTilt
                    wakeYs[step] = centerStageY + wex * sinTilt + wey * cosTilt
                }

                return DolphinPose(px, py, deg, facing, dSin, dScale, wakeXs, wakeYs, index)
            }

            val d1 = computePose(0f, 0)
            val d2 = computePose(PI.toFloat(), 1)
            val dolphinsSorted = listOf(d1, d2).sortedBy { it.depthSin }

            dolphinsSorted.filter { it.depthSin < 0f }.forEach { pose ->
                val hi = if (pose.index == 0) dolphin1Highlight else dolphin2Highlight
                val mid = if (pose.index == 0) dolphin1Mid else dolphin2Mid
                val deep = if (pose.index == 0) dolphin1Deep else dolphin2Deep
                drawDolphinWake(canvas, pose.wakeXs, pose.wakeYs, mid, hi, dolphinAlpha * 0.72f)
                drawDolphin(
                    canvas, pose.x, pose.y, dp(50f),
                    pose.tangentDeg, pose.facingScaleY, pose.depthScale,
                    sin(swimPhase + pose.index * 1.4f),
                    hi, mid, deep, dolphinAlpha * 0.85f
                )
            }

            drawBlueStar(canvas, centerStageX, centerStageY, starRadius, starEntry)

            dolphinsSorted.filter { it.depthSin >= 0f }.forEach { pose ->
                val hi = if (pose.index == 0) dolphin1Highlight else dolphin2Highlight
                val mid = if (pose.index == 0) dolphin1Mid else dolphin2Mid
                val deep = if (pose.index == 0) dolphin1Deep else dolphin2Deep
                drawDolphinWake(canvas, pose.wakeXs, pose.wakeYs, mid, hi, dolphinAlpha * 0.88f)
                drawDolphin(
                    canvas, pose.x, pose.y, dp(50f),
                    pose.tangentDeg, pose.facingScaleY, pose.depthScale,
                    sin(swimPhase + pose.index * 1.4f),
                    hi, mid, deep, dolphinAlpha
                )
            }

            if (dissolveProg > 0.02f) {
                val mistFade = sin(dissolveProg * PI.toFloat()).coerceIn(0f, 1f)
                listOf(d1 to 0, d2 to 1).forEach { (pose, idx) ->
                    val mid = if (idx == 0) dolphin1Mid else dolphin2Mid
                    for (k in 0 until 7) {
                        val ang = k * 0.9f + idx * 1.2f
                        val spread = (dp(8f) + dp(26f) * dissolveProg) * (0.5f + 0.5f * ((k % 3) / 2f))
                        val mx = pose.x + cos(ang) * spread
                        val my = pose.y + sin(ang) * spread
                        fillPaint.shader = null
                        fillPaint.color = withAlpha(if (k % 2 == 0) auroraWhite else mid, 0.85f * mistFade)
                        canvas.drawCircle(mx, my, (dp(2.6f) * (1f - 0.5f * dissolveProg)).coerceAtLeast(1f), fillPaint)
                    }
                }
            }
        }

        // Stage 2: Star Goes Up Like It Bursts (0.28 -> 0.42)
        if (t in 0.28f..0.42f) {
            val s2 = ((t - 0.28f) / 0.14f).coerceIn(0f, 1f)
            if (s2 < 0.44f) {
                val riseProg = easeInOutCubic(s2 / 0.44f)
                val tremorAmp = if (riseProg > 0.55f) {
                    dp(7.5f) * ((riseProg - 0.55f) / 0.45f)
                } else 0f
                val sx = centerStageX + (burstApexX - centerStageX) * riseProg + sin(riseProg * 40f) * tremorAmp
                val sy = centerStageY + (burstApexY - centerStageY) * riseProg + cos(riseProg * 30f) * (tremorAmp * 0.5f)

                strokePaint.strokeWidth = dp(7f)
                strokePaint.shader = LinearGradient(
                    sx, sy, centerStageX, centerStageY,
                    if (isWhitePinkBlue) {
                        intArrayOf(
                            withAlpha(auroraWhite, 0.82f),
                            withAlpha(auroraPink, 0.52f),
                            withAlpha(auroraBlue, 0.30f),
                            Color.TRANSPARENT
                        )
                    } else {
                        intArrayOf(
                            withAlpha(starBrightColor, 0.72f),
                            withAlpha(starPrimaryColor, 0.34f),
                            Color.TRANSPARENT
                        )
                    },
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawLine(sx, sy, centerStageX, centerStageY, strokePaint)
                strokePaint.shader = null

                sparkles.take(14).forEachIndexed { idx, pt ->
                    val orbitR = (dp(28f) + dp(18f) * riseProg) * pt.distFactor
                    val px = sx + cos(pt.angleRad + riseProg * 4.5f) * orbitR
                    val py = sy + sin(pt.angleRad + riseProg * 4.5f) * orbitR
                    fillPaint.shader = null
                    val ptColor = if (isWhitePinkBlue) {
                        when (idx % 3) {
                            0 -> auroraWhite
                            1 -> auroraPink
                            else -> auroraBlueBright
                        }
                    } else {
                        starBrightColor
                    }
                    fillPaint.color = withAlpha(ptColor, (0.85f * riseProg).coerceIn(0f, 1f))
                    canvas.drawCircle(px, py, dp(pt.radiusDp) * 0.65f, fillPaint)
                }

                drawBlueStar(canvas, sx, sy, dp(28f) + dp(10f) * riseProg, 1f)
            } else {
                val burstProg = easeOutCubic((s2 - 0.44f) / 0.56f)
                val shockAlpha = (1f - burstProg).coerceIn(0f, 1f) * 0.78f
                if (shockAlpha > 0.02f) {
                    strokePaint.shader = null
                    strokePaint.strokeWidth = (dp(5f) * (1f - 0.65f * burstProg)).coerceAtLeast(dp(1f))
                    strokePaint.color = withAlpha(starBrightColor, shockAlpha)
                    canvas.drawCircle(burstApexX, burstApexY, dp(18f) + dp(104f) * burstProg, strokePaint)
                }

                val coreFade = (1f - burstProg * 1.55f).coerceIn(0f, 1f)
                if (coreFade > 0.02f) {
                    drawBlueStar(canvas, burstApexX, burstApexY, dp(38f) * (1f + 0.4f * burstProg), coreFade)
                }

                val maxBlast = dp(148f)
                sparkles.forEachIndexed { idx, pt ->
                    val dist = maxBlast * pt.distFactor * burstProg
                    val px = burstApexX + cos(pt.angleRad) * dist
                    val py = burstApexY + sin(pt.angleRad) * dist
                    val pAlpha = (1f - burstProg * 0.25f).coerceIn(0f, 1f)
                    if (pt.isMiniStar) {
                        drawBlueStar(canvas, px, py, dp(7.5f) * (1f - 0.3f * burstProg), pAlpha)
                    } else {
                        fillPaint.shader = null
                        val ptColor = if (isWhitePinkBlue) {
                            when (idx % 3) {
                                0 -> auroraWhite
                                1 -> auroraPink
                                else -> auroraBlueBright
                            }
                        } else {
                            starBrightColor
                        }
                        fillPaint.color = withAlpha(ptColor, pAlpha * 0.92f)
                        canvas.drawCircle(px, py, dp(pt.radiusDp), fillPaint)
                    }
                }
            }
        }

        // Stage 3: Star Comes Back to Life & Goes Up Into Camera Cutout (0.42 -> 0.56)
        if (t in 0.42f..0.56f) {
            val s3 = ((t - 0.42f) / 0.14f).coerceIn(0f, 1f)
            if (s3 < 0.42f) {
                val reformProg = easeInOutCubic(s3 / 0.42f)
                val coalesce = 1f - reformProg
                val maxBlast = dp(148f)
                sparkles.forEachIndexed { idx, pt ->
                    val dist = maxBlast * pt.distFactor * coalesce
                    val spiralAng = pt.angleRad + reformProg * 0.85f
                    val px = burstApexX + cos(spiralAng) * dist
                    val py = burstApexY + sin(spiralAng) * dist
                    fillPaint.shader = null
                    val ptColor = if (isWhitePinkBlue) {
                        when (idx % 3) {
                            0 -> auroraWhite
                            1 -> auroraPink
                            else -> auroraBlueBright
                        }
                    } else {
                        starBrightColor
                    }
                    fillPaint.color = withAlpha(ptColor, 0.85f * coalesce + 0.15f)
                    canvas.drawCircle(px, py, dp(pt.radiusDp), fillPaint)
                }

                val haloRadius = dp(58f) * (0.4f + 0.6f * reformProg)
                fillPaint.shader = RadialGradient(
                    burstApexX, burstApexY, haloRadius.coerceAtLeast(1f),
                    intArrayOf(
                        withAlpha(starBrightColor, 0.55f * reformProg),
                        withAlpha(starPrimaryColor, 0.28f * reformProg),
                        Color.TRANSPARENT
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(burstApexX, burstApexY, haloRadius, fillPaint)
                fillPaint.shader = null

                drawBlueStar(
                    canvas, burstApexX, burstApexY,
                    dp(36f) * (0.3f + 0.7f * reformProg),
                    reformProg
                )
            } else {
                val rise = easeInOutCubic((s3 - 0.42f) / 0.58f)
                val sx = burstApexX + (cameraX - burstApexX) * rise
                val sy = burstApexY + (cameraY - burstApexY) * rise

                strokePaint.strokeWidth = dp(8f)
                strokePaint.shader = LinearGradient(
                    cameraX, cameraY, sx, (sy + dp(84f)).coerceAtMost(h * 0.55f),
                    if (isWhitePinkBlue) {
                        intArrayOf(
                            withAlpha(auroraWhite, 0.86f),
                            withAlpha(auroraPink, 0.58f),
                            withAlpha(auroraBlue, 0.36f),
                            Color.TRANSPARENT
                        )
                    } else {
                        intArrayOf(
                            withAlpha(starBrightColor, 0.78f),
                            withAlpha(starPrimaryColor, 0.38f),
                            Color.TRANSPARENT
                        )
                    },
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawLine(cameraX, cameraY, sx, sy, strokePaint)
                strokePaint.shader = null

                val shrinkFade = if (rise > 0.85f) 1f - ((rise - 0.85f) / 0.15f) else 1f
                drawBlueStar(
                    canvas, sx, sy,
                    (dp(34f) * (1f - 0.72f * rise)).coerceAtLeast(dp(8f)),
                    shrinkFade
                )

                if (rise > 0.68f) {
                    strokePaint.strokeWidth = dp(4f)
                    strokePaint.shader = null
                    strokePaint.color = withAlpha(
                        if (isWhitePinkBlue) auroraPink else starBrightColor,
                        0.85f * ((rise - 0.68f) / 0.32f)
                    )
                    canvas.drawCircle(cameraX, cameraY, cameraRadius + dp(6f), strokePaint)
                }
            }
        }

        // Stage 4: Soft full-screen radial flash (0.54 -> 0.66)
        if (t in 0.54f..0.66f) {
            val f = ((t - 0.54f) / 0.12f).coerceIn(0f, 1f)
            val flashAlpha = sin(f * PI.toFloat()).coerceIn(0f, 1f) * 0.58f
            fillPaint.shader = RadialGradient(
                w * 0.5f, h * 0.36f, maxOf(w, h) * 0.88f,
                if (isWhitePinkBlue) {
                    intArrayOf(
                        withAlpha(auroraWhite, flashAlpha * 0.92f),
                        withAlpha(auroraPink, flashAlpha * 0.82f),
                        withAlpha(auroraBlue, flashAlpha * 0.62f),
                        Color.TRANSPARENT
                    )
                } else {
                    intArrayOf(
                        withAlpha(brightColor, flashAlpha * 0.9f),
                        withAlpha(primaryColor, flashAlpha * 0.75f),
                        withAlpha(deepColor, flashAlpha * 0.4f)
                    )
                },
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, fillPaint)
            fillPaint.shader = null
        }

        // Stage 5 & 6: Thick perimeter sweep from camera bar + bottom bloom (0.64 -> 1.00)
        if (t >= 0.64f) {
            val sweepRaw = ((t - 0.64f) / 0.30f).coerceIn(0f, 1f)
            val sweepProgress = easeInOutCubic(sweepRaw)

            val strokeCore = dp(7.5f)
            val strokeDiffusion = dp(18f)
            val edgeInset = strokeCore / 2f + dp(2f)
            val cornerRadius = dp(34f).coerceAtMost(w / 4f)
            val topEdgeY = edgeInset
            val startX = cameraX.coerceIn(edgeInset + cornerRadius, w - edgeInset - cornerRadius)
            val bottomCenterX = w * 0.5f
            val bottomCenterY = h - edgeInset

            leftPath.reset()
            leftPath.moveTo(startX, topEdgeY)
            leftPath.lineTo(edgeInset + cornerRadius, topEdgeY)
            leftPath.quadTo(edgeInset, topEdgeY, edgeInset, topEdgeY + cornerRadius)
            leftPath.lineTo(edgeInset, h - edgeInset - cornerRadius)
            leftPath.quadTo(edgeInset, h - edgeInset, edgeInset + cornerRadius, h - edgeInset)
            leftPath.lineTo(bottomCenterX, bottomCenterY)

            rightPath.reset()
            rightPath.moveTo(startX, topEdgeY)
            rightPath.lineTo(w - edgeInset - cornerRadius, topEdgeY)
            rightPath.quadTo(w - edgeInset, topEdgeY, w - edgeInset, topEdgeY + cornerRadius)
            rightPath.lineTo(w - edgeInset, h - edgeInset - cornerRadius)
            rightPath.quadTo(w - edgeInset, h - edgeInset, w - edgeInset - cornerRadius, h - edgeInset)
            rightPath.lineTo(bottomCenterX, bottomCenterY)

            leftMeasure.setPath(leftPath, false)
            rightMeasure.setPath(rightPath, false)
            leftSeg.reset()
            rightSeg.reset()
            leftMeasure.getSegment(0f, leftMeasure.length * sweepProgress, leftSeg, true)
            rightMeasure.getSegment(0f, rightMeasure.length * sweepProgress, rightSeg, true)

            diffusionPaint.strokeWidth = strokeDiffusion
            if (isWhitePinkBlue) {
                diffusionPaint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(
                        withAlpha(auroraWhite, 0.34f),
                        withAlpha(auroraPink, 0.34f),
                        withAlpha(auroraBlue, 0.34f),
                        withAlpha(auroraPinkDeep, 0.28f),
                        withAlpha(auroraWhite, 0.30f)
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
            } else {
                diffusionPaint.shader = null
                diffusionPaint.color = withAlpha(primaryColor, 0.28f)
            }
            canvas.drawPath(leftSeg, diffusionPaint)
            canvas.drawPath(rightSeg, diffusionPaint)
            diffusionPaint.shader = null

            strokePaint.strokeWidth = strokeCore
            strokePaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                if (isWhitePinkBlue) {
                    intArrayOf(auroraWhite, auroraPink, auroraBlue, auroraPink, auroraWhite)
                } else {
                    intArrayOf(brightColor, primaryColor, deepColor)
                },
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(leftSeg, strokePaint)
            canvas.drawPath(rightSeg, strokePaint)
            strokePaint.shader = null

            // Razor pearl-white inner luxury filament + leading comet sparks
            strokePaint.strokeWidth = dp(2f)
            strokePaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    withAlpha(Color.WHITE, 0.92f),
                    withAlpha(Color.WHITE, 0.55f),
                    withAlpha(Color.WHITE, 0.85f)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(leftSeg, strokePaint)
            canvas.drawPath(rightSeg, strokePaint)
            strokePaint.shader = null

            if (sweepProgress in 0.02f..0.98f) {
                val posArr = FloatArray(2)
                val sparkR = dp(16f)
                leftMeasure.getPosTan(leftMeasure.length * sweepProgress, posArr, null)
                drawCometHead(canvas, posArr[0], posArr[1], sparkR)
                rightMeasure.getPosTan(rightMeasure.length * sweepProgress, posArr, null)
                drawCometHead(canvas, posArr[0], posArr[1], sparkR)
            }

            if (t >= 0.94f) {
                val s6 = ((t - 0.94f) / 0.06f).coerceIn(0f, 1f)
                val meetAlpha = easeInOutCubic(s6)
                val rx = dp(86f)
                val ry = dp(30f)
                fillPaint.shader = RadialGradient(
                    bottomCenterX, bottomCenterY, rx,
                    if (isWhitePinkBlue) {
                        intArrayOf(
                            withAlpha(auroraWhite, 0.90f * meetAlpha),
                            withAlpha(auroraPink, 0.56f * meetAlpha),
                            withAlpha(auroraBlue, 0.40f * meetAlpha),
                            Color.TRANSPARENT
                        )
                    } else {
                        intArrayOf(
                            withAlpha(brightColor, 0.82f * meetAlpha),
                            withAlpha(primaryColor, 0.36f * meetAlpha),
                            Color.TRANSPARENT
                        )
                    },
                    null,
                    Shader.TileMode.CLAMP
                )
                ovalRect.set(bottomCenterX - rx, bottomCenterY - ry, bottomCenterX + rx, bottomCenterY + ry)
                canvas.drawOval(ovalRect, fillPaint)
                fillPaint.shader = null
            }
        }
    }

    private fun drawDolphinWake(
        canvas: Canvas,
        wakeXs: FloatArray,
        wakeYs: FloatArray,
        colorMid: Int,
        colorBright: Int,
        alpha: Float
    ) {
        if (alpha <= 0.01f) return
        fillPaint.shader = null
        for (idx in wakeXs.indices) {
            val falloff = 1f - (idx.toFloat() / wakeXs.size.toFloat())
            val tone = if (idx % 2 == 0) colorBright else colorMid
            fillPaint.color = withAlpha(tone, alpha * 0.55f * falloff)
            canvas.drawCircle(wakeXs[idx], wakeYs[idx], (dp(2.8f) * falloff).coerceAtLeast(0.8f), fillPaint)
        }
    }

    private fun drawDolphin(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        lengthPx: Float,
        tangentDeg: Float,
        facingScaleY: Float,
        scale: Float,
        tailWave: Float,
        highlight: Int,
        midColor: Int,
        deepColor: Int,
        alpha: Float
    ) {
        if (alpha <= 0.01f) return
        val l = lengthPx
        val tailDy = tailWave * 0.085f * l

        dolphinBodyPath.reset()
        dolphinBodyPath.moveTo(0.56f * l, 0.02f * l)
        dolphinBodyPath.cubicTo(0.52f * l, -0.06f * l, 0.42f * l, -0.14f * l, 0.24f * l, -0.17f * l)
        dolphinBodyPath.cubicTo(0.12f * l, -0.19f * l, 0.03f * l, -0.18f * l, -0.02f * l, -0.17f * l)
        dolphinBodyPath.cubicTo(-0.07f * l, -0.26f * l, -0.11f * l, -0.35f * l, -0.16f * l, -0.34f * l)
        dolphinBodyPath.cubicTo(-0.14f * l, -0.25f * l, -0.12f * l, -0.17f * l, -0.16f * l, -0.14f * l)
        dolphinBodyPath.cubicTo(-0.28f * l, -0.11f * l, -0.39f * l, -0.06f * l + tailDy * 0.4f, -0.47f * l, -0.02f * l + tailDy)
        dolphinBodyPath.cubicTo(-0.53f * l, -0.10f * l + tailDy * 1.2f, -0.60f * l, -0.18f * l + tailDy * 1.35f, -0.64f * l, -0.16f * l + tailDy * 1.35f)
        dolphinBodyPath.cubicTo(-0.57f * l, -0.06f * l + tailDy * 1.1f, -0.54f * l, -0.01f * l + tailDy, -0.53f * l, 0.0f * l + tailDy)
        dolphinBodyPath.cubicTo(-0.54f * l, 0.03f * l + tailDy, -0.58f * l, 0.09f * l + tailDy * 1.15f, -0.63f * l, 0.16f * l + tailDy * 1.35f)
        dolphinBodyPath.cubicTo(-0.58f * l, 0.17f * l + tailDy * 1.35f, -0.51f * l, 0.10f * l + tailDy * 1.15f, -0.46f * l, 0.04f * l + tailDy * 0.7f)
        dolphinBodyPath.cubicTo(-0.34f * l, 0.09f * l + tailDy * 0.3f, -0.12f * l, 0.15f * l, 0.12f * l, 0.14f * l)
        dolphinBodyPath.cubicTo(0.32f * l, 0.13f * l, 0.47f * l, 0.09f * l, 0.56f * l, 0.02f * l)
        dolphinBodyPath.close()

        dolphinFlipperPath.reset()
        dolphinFlipperPath.moveTo(0.18f * l, 0.09f * l)
        dolphinFlipperPath.cubicTo(0.12f * l, 0.18f * l, 0.04f * l, 0.25f * l, -0.01f * l, 0.24f * l)
        dolphinFlipperPath.cubicTo(0.03f * l, 0.16f * l, 0.07f * l, 0.11f * l, 0.11f * l, 0.08f * l)
        dolphinFlipperPath.close()

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(tangentDeg)
        canvas.scale(scale, scale * facingScaleY)

        fillPaint.shader = RadialGradient(
            0f, 0f, 0.72f * l,
            intArrayOf(withAlpha(midColor, 0.28f * alpha), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(0f, 0f, 0.72f * l, fillPaint)

        fillPaint.shader = LinearGradient(
            0.45f * l, -0.25f * l, -0.55f * l, 0.20f * l,
            intArrayOf(
                withAlpha(highlight, alpha),
                withAlpha(midColor, alpha),
                withAlpha(deepColor, alpha)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(dolphinBodyPath, fillPaint)

        fillPaint.shader = LinearGradient(
            0.18f * l, 0.08f * l, -0.01f * l, 0.24f * l,
            intArrayOf(withAlpha(midColor, alpha * 0.92f), withAlpha(deepColor, alpha * 0.92f)),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(dolphinFlipperPath, fillPaint)

        // Luminous dorsal crystal highlight ridge
        tempPath.reset()
        tempPath.moveTo(0.46f * l, -0.05f * l)
        tempPath.cubicTo(0.34f * l, -0.14f * l, 0.16f * l, -0.17f * l, 0.01f * l, -0.15f * l)
        strokePaint.shader = null
        strokePaint.strokeWidth = (0.028f * l).coerceAtLeast(1.4f)
        strokePaint.color = withAlpha(highlight, alpha * 0.72f)
        canvas.drawPath(tempPath, strokePaint)

        fillPaint.shader = null
        fillPaint.color = withAlpha(highlight, alpha * 0.95f)
        canvas.drawCircle(0.39f * l, -0.02f * l, (0.025f * l).coerceAtLeast(1.4f), fillPaint)

        canvas.restore()
    }

    private fun drawCometHead(canvas: Canvas, x: Float, y: Float, radius: Float) {
        fillPaint.shader = RadialGradient(
            x, y, radius.coerceAtLeast(1f),
            intArrayOf(
                withAlpha(Color.WHITE, 0.95f),
                withAlpha(if (isWhitePinkBlue) auroraPink else primaryColor, 0.55f),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(x, y, radius, fillPaint)
        fillPaint.shader = null
    }

    private fun drawBlueStar(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        outerRadius: Float,
        alpha: Float
    ) {
        if (alpha <= 0.01f) return
        val inner = outerRadius * 0.24f
        tempPath.reset()
        tempPath.moveTo(cx, cy - outerRadius)
        tempPath.quadTo(cx + inner, cy - inner, cx + outerRadius, cy)
        tempPath.quadTo(cx + inner, cy + inner, cx, cy + outerRadius)
        tempPath.quadTo(cx - inner, cy + inner, cx - outerRadius, cy)
        tempPath.quadTo(cx - inner, cy - inner, cx, cy - outerRadius)
        tempPath.close()

        fillPaint.shader = RadialGradient(
            cx, cy, (outerRadius * 1.45f).coerceAtLeast(1f),
            intArrayOf(withAlpha(starPrimaryColor, 0.35f * alpha), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, outerRadius * 1.45f, fillPaint)

        fillPaint.shader = LinearGradient(
            cx - outerRadius, cy - outerRadius, cx + outerRadius, cy + outerRadius,
            intArrayOf(
                withAlpha(starBrightColor, alpha),
                withAlpha(starPrimaryColor, alpha),
                withAlpha(starDeepColor, alpha)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(tempPath, fillPaint)
        fillPaint.shader = null

        if (outerRadius >= 12f) {
            val innerR = outerRadius * 0.44f
            val innerOff = innerR * 0.24f
            tempPath.reset()
            tempPath.moveTo(cx, cy - innerR)
            tempPath.quadTo(cx + innerOff, cy - innerOff, cx + innerR, cy)
            tempPath.quadTo(cx + innerOff, cy + innerOff, cx, cy + innerR)
            tempPath.quadTo(cx - innerOff, cy + innerOff, cx - innerR, cy)
            tempPath.quadTo(cx - innerOff, cy - innerOff, cx, cy - innerR)
            tempPath.close()
            fillPaint.color = withAlpha(Color.WHITE, alpha * 0.88f)
            canvas.drawPath(tempPath, fillPaint)

            val flareLen = outerRadius * 1.25f
            strokePaint.strokeWidth = dp(1.4f)
            strokePaint.shader = LinearGradient(
                cx - flareLen, cy, cx + flareLen, cy,
                intArrayOf(Color.TRANSPARENT, withAlpha(Color.WHITE, alpha * 0.72f), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawLine(cx - flareLen, cy, cx + flareLen, cy, strokePaint)
            strokePaint.shader = LinearGradient(
                cx, cy - flareLen, cx, cy + flareLen,
                intArrayOf(Color.TRANSPARENT, withAlpha(Color.WHITE, alpha * 0.72f), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawLine(cx, cy - flareLen, cx, cy + flareLen, strokePaint)
            strokePaint.shader = null
        }
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun withAlpha(color: Int, factor: Float): Int {
        val a = (Color.alpha(color) * factor.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun easeInOutCubic(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return if (t < 0.5f) 4f * t * t * t else 1f - ((-2f * t + 2f).let { it * it * it }) / 2f
    }

    private fun easeOutCubic(x: Float): Float {
        val inv = 1f - x.coerceIn(0f, 1f)
        return 1f - inv * inv * inv
    }
}
