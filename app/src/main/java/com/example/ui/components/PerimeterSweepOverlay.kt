package com.example.ui.components

import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import com.example.audio.ShareSoundPlayer
import com.example.model.GlowThemeStyle
import com.example.ui.theme.IosBlue
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private data class CutoutAnchor(
    val centerX: Float,
    val centerY: Float,
    val radius: Float
)

private data class SparkleParticle(
    val angleRad: Float,
    val distanceFactor: Float,
    val radiusDp: Float,
    val isMiniStar: Boolean
)

/**
 * Audio-clock-locked NameDrop entry animation (~4.85s total),
 * anchored dynamically to the device's detected front camera cutout / bar:
 *
 * 1. Two Dolphins Swim Around Star & Disappear (0.00 - 0.28):
 *    Two sculpted luminous dolphins swim in opposing 3D orbital arcs around the glowing star,
 *    leaving shimmering wake droplets before dissolving cleanly away.
 * 2. Star Goes Up & Bursts (0.28 - 0.42):
 *    The star surges upward toward the upper stage, trembles, and bursts into 40 sparkles
 *    and mini stars with an expanding light ring.
 * 3. Star Comes Back to Life & Goes Up (0.42 - 0.56):
 *    Sparkles swirl back together as the star reignites, then shoots upward into the camera cutout.
 * 4. Full-Screen Radial Glow Flash (0.54 - 0.66):
 *    Soft radial illumination blooms from the upper screen.
 * 5. Thick Perimeter Sweep (0.64 - 0.94):
 *    Thick 7.5dp trails split from the camera bar down both screen edges.
 * 6. Bottom Convergence & Card Pop-Up (0.94 - 1.00):
 *    Trails meet at bottom center and invoke [onSweepComplete].
 */
@Composable
fun PerimeterSweepOverlay(
    isVisible: Boolean,
    audioPositionProviderMs: () -> Long,
    glowTheme: GlowThemeStyle = GlowThemeStyle.NONE,
    onSweepComplete: () -> Unit
) {
    if (!isVisible) return

    val totalDurationMs = ShareSoundPlayer.SWEEP_ANIMATION_DURATION_MS.toFloat()
    var normalizedTime by remember { mutableFloatStateOf(0f) }
    val haptics = LocalHapticFeedback.current
    val view = LocalView.current
    val density = LocalDensity.current

    var overlayOffsetInWindow by remember { mutableStateOf(Offset.Zero) }
    var detectedCutoutRect by remember { mutableStateOf<Rect?>(null) }

    val particles = remember {
        List(40) { idx ->
            val goldenAngle = idx * 2.399963f
            SparkleParticle(
                angleRad = goldenAngle,
                distanceFactor = 0.28f + ((idx % 7) / 6f) * 0.72f,
                radiusDp = 1.6f + (idx % 4) * 1.0f,
                isMiniStar = idx % 5 == 0
            )
        }
    }

    LaunchedEffect(view, isVisible) {
        val insetsCompat = ViewCompat.getRootWindowInsets(view)
        val cutout = insetsCompat?.displayCutout
        detectedCutoutRect = cutout?.boundingRects?.minByOrNull { it.top }
    }

    LaunchedEffect(isVisible) {
        normalizedTime = 0f
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        var maxSeenMs = 0L
        var burstHapticFired = false
        var flashHapticFired = false

        while (true) {
            withFrameNanos {
                val audioMs = audioPositionProviderMs().coerceAtLeast(maxSeenMs)
                maxSeenMs = audioMs
                normalizedTime = (audioMs / totalDurationMs).coerceIn(0f, 1f)

                if (!burstHapticFired && audioMs >= 1650L) {
                    burstHapticFired = true
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                if (!flashHapticFired && audioMs >= 2700L) {
                    flashHapticFired = true
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
            if (maxSeenMs >= totalDurationMs.toLong()) break
        }
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onSweepComplete()
    }

    val t = normalizedTime
    val isWhitePinkBlue = glowTheme == GlowThemeStyle.WHITE_PINK_BLUE || glowTheme == GlowThemeStyle.NONE
    val auroraWhite = Color(0xFFFFFFFF)
    val auroraPink = Color(0xFFFF6EC7)
    val auroraPinkDeep = Color(0xFFFF3B9A)
    val auroraBlue = Color(0xFF2E90FA)
    val auroraBlueBright = Color(0xFF60C5FF)

    val (primaryTone, deepTone, brightTone) = when (glowTheme) {
        GlowThemeStyle.RED_EDGE -> Triple(Color(0xFFFF3B30), Color(0xFFD92D20), Color(0xFFFF8A80))
        GlowThemeStyle.GREEN_GLOW -> Triple(Color(0xFF34C759), Color(0xFF1B8E3E), Color(0xFF86EFAC))
        GlowThemeStyle.PURPLE_SURROUNDED -> Triple(Color(0xFFAF52DE), Color(0xFF7B2CBF), Color(0xFFD8B4FE))
        GlowThemeStyle.WHITE_PINK_BLUE, GlowThemeStyle.NONE -> Triple(auroraPink, auroraBlue, auroraWhite)
    }

    val starPrimary = if (isWhitePinkBlue) auroraPink else primaryTone
    val starDeep = if (isWhitePinkBlue) auroraBlue else deepTone
    val starBright = if (isWhitePinkBlue) auroraWhite else brightTone

    val dolphin1Highlight = auroraWhite
    val dolphin1Mid = if (isWhitePinkBlue) auroraBlueBright else brightTone
    val dolphin1Deep = if (isWhitePinkBlue) auroraBlue else deepTone

    val dolphin2Highlight = auroraWhite
    val dolphin2Mid = if (isWhitePinkBlue) Color(0xFFFFA6DF) else Color(0xFF7DD3FC)
    val dolphin2Deep = if (isWhitePinkBlue) auroraPink else primaryTone

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                overlayOffsetInWindow = coords.positionInWindow()
            }
            .background(Color.Black.copy(alpha = 0.84f))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val strokeCore = 7.5.dp.toPx()
            val strokeDiffusion = 18.dp.toPx()
            val edgeInset = strokeCore / 2f + 2.dp.toPx()
            val cornerRadius = 34.dp.toPx().coerceAtMost(w / 4f)

            val cutoutAnchor = resolveCameraCutoutAnchor(
                rect = detectedCutoutRect,
                overlayWindowOffset = overlayOffsetInWindow,
                canvasWidth = w,
                fallbackTopY = with(density) { 22.dp.toPx() },
                defaultRadius = with(density) { 14.dp.toPx() }
            )
            val cameraPos = Offset(cutoutAnchor.centerX, cutoutAnchor.centerY)
            val centerStagePos = Offset(w * 0.5f, h * 0.44f)
            val burstApexPos = Offset(
                x = w * 0.5f,
                y = (cameraPos.y + (centerStagePos.y - cameraPos.y) * 0.44f).coerceAtLeast(cameraPos.y + 84.dp.toPx())
            )

            // Luxury ambient obsidian aurora mist behind the animation
            val stageFocalY = if (t < 0.28f) centerStagePos.y else burstApexPos.y
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        (if (isWhitePinkBlue) auroraPink else primaryTone).copy(alpha = 0.16f),
                        (if (isWhitePinkBlue) auroraBlue else deepTone).copy(alpha = 0.12f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.5f, stageFocalY),
                    radius = maxOf(w, h) * 0.58f
                ),
                radius = maxOf(w, h) * 0.58f,
                center = Offset(w * 0.5f, stageFocalY)
            )

            // ── PART 1: Two Dolphins Swim Around the Star, Then Disappear (0.00 -> 0.28) ──
            if (t < 0.28f) {
                val s1 = (t / 0.28f).coerceIn(0f, 1f)
                val starEntry = (s1 / 0.14f).coerceIn(0f, 1f)
                val starRadius = (26.dp.toPx() + 4.dp.toPx() * sin(s1 * PI.toFloat() * 3f)) *
                    (0.45f + 0.55f * easeOutCubic(starEntry))

                val dolphinFadeIn = (s1 / 0.12f).coerceIn(0f, 1f)
                val dissolveProg = if (s1 > 0.74f) ((s1 - 0.74f) / 0.26f).coerceIn(0f, 1f) else 0f
                val dolphinAlpha = dolphinFadeIn * (1f - easeInOutCubic(dissolveProg))

                val orbitRx = 92.dp.toPx() * (1f + 0.16f * dissolveProg)
                val orbitRy = 44.dp.toPx() * (1f + 0.16f * dissolveProg)
                val tiltRad = -0.22f
                val cosTilt = cos(tiltRad)
                val sinTilt = sin(tiltRad)
                val baseTheta = s1 * (2f * PI.toFloat()) * 1.38f - 0.35f
                val swimPhase = s1 * 26f

                data class DolphinPose(
                    val pos: Offset,
                    val tangentDeg: Float,
                    val facingScaleY: Float,
                    val depthSin: Float,
                    val depthScale: Float,
                    val wakePoints: List<Offset>,
                    val index: Int
                )

                fun computePose(angleOffset: Float, index: Int): DolphinPose {
                    val theta = baseTheta + angleOffset
                    val ex = cos(theta) * orbitRx
                    val ey = sin(theta) * orbitRy
                    val px = centerStagePos.x + ex * cosTilt - ey * sinTilt
                    val py = centerStagePos.y + ex * sinTilt + ey * cosTilt

                    val dex = -sin(theta) * orbitRx
                    val dey = cos(theta) * orbitRy
                    val vx = dex * cosTilt - dey * sinTilt
                    val vy = dex * sinTilt + dey * cosTilt
                    val deg = (atan2(vy, vx) * 180f / PI.toFloat())
                    val facing = if (vx < 0f) -1f else 1f
                    val dSin = sin(theta)
                    val dScale = (0.94f + 0.18f * dSin) * (1f - 0.42f * dissolveProg)

                    val wake = (1..8).map { step ->
                        val wt = theta - step * 0.085f
                        val wex = cos(wt) * orbitRx
                        val wey = sin(wt) * orbitRy
                        Offset(
                            x = centerStagePos.x + wex * cosTilt - wey * sinTilt,
                            y = centerStagePos.y + wex * sinTilt + wey * cosTilt
                        )
                    }

                    return DolphinPose(
                        pos = Offset(px, py),
                        tangentDeg = deg,
                        facingScaleY = facing,
                        depthSin = dSin,
                        depthScale = dScale,
                        wakePoints = wake,
                        index = index
                    )
                }

                val d1 = computePose(0f, 0)
                val d2 = computePose(PI.toFloat(), 1)
                val dolphinsSorted = listOf(d1, d2).sortedBy { it.depthSin }

                // Draw dolphins passing behind the star
                dolphinsSorted.filter { it.depthSin < 0f }.forEach { pose ->
                    val hi = if (pose.index == 0) dolphin1Highlight else dolphin2Highlight
                    val mid = if (pose.index == 0) dolphin1Mid else dolphin2Mid
                    val deep = if (pose.index == 0) dolphin1Deep else dolphin2Deep
                    drawDolphinWake(
                        wakePoints = pose.wakePoints,
                        colorMid = mid,
                        colorBright = hi,
                        alpha = dolphinAlpha * 0.72f
                    )
                    drawDolphin(
                        center = pose.pos,
                        lengthPx = 50.dp.toPx(),
                        tangentDeg = pose.tangentDeg,
                        facingScaleY = pose.facingScaleY,
                        scale = pose.depthScale,
                        tailWave = sin(swimPhase + pose.index * 1.4f),
                        highlight = hi,
                        midColor = mid,
                        deepColor = deep,
                        alpha = dolphinAlpha * 0.85f
                    )
                }

                // Draw central star
                drawBlueGeminiSparkle(
                    center = centerStagePos,
                    outerRadius = starRadius,
                    deepBlue = starDeep,
                    primaryBlue = starPrimary,
                    brightBlue = starBright,
                    alpha = starEntry
                )

                // Draw dolphins sweeping in front of the star
                dolphinsSorted.filter { it.depthSin >= 0f }.forEach { pose ->
                    val hi = if (pose.index == 0) dolphin1Highlight else dolphin2Highlight
                    val mid = if (pose.index == 0) dolphin1Mid else dolphin2Mid
                    val deep = if (pose.index == 0) dolphin1Deep else dolphin2Deep
                    drawDolphinWake(
                        wakePoints = pose.wakePoints,
                        colorMid = mid,
                        colorBright = hi,
                        alpha = dolphinAlpha * 0.88f
                    )
                    drawDolphin(
                        center = pose.pos,
                        lengthPx = 50.dp.toPx(),
                        tangentDeg = pose.tangentDeg,
                        facingScaleY = pose.facingScaleY,
                        scale = pose.depthScale,
                        tailWave = sin(swimPhase + pose.index * 1.4f),
                        highlight = hi,
                        midColor = mid,
                        deepColor = deep,
                        alpha = dolphinAlpha
                    )
                }

                // Vanishing dissolve mist & sparkles as dolphins disappear
                if (dissolveProg > 0.02f) {
                    val mistFade = sin(dissolveProg * PI.toFloat()).coerceIn(0f, 1f)
                    listOf(d1 to 0, d2 to 1).forEach { (pose, idx) ->
                        val mid = if (idx == 0) dolphin1Mid else dolphin2Mid
                        for (k in 0 until 7) {
                            val ang = k * 0.9f + idx * 1.2f
                            val spread = (8.dp.toPx() + 26.dp.toPx() * dissolveProg) * (0.5f + 0.5f * ((k % 3) / 2f))
                            val pt = Offset(
                                x = pose.pos.x + cos(ang) * spread,
                                y = pose.pos.y + sin(ang) * spread
                            )
                            drawCircle(
                                color = (if (k % 2 == 0) auroraWhite else mid).copy(alpha = 0.85f * mistFade),
                                radius = (2.6.dp.toPx() * (1f - 0.5f * dissolveProg)).coerceAtLeast(1f),
                                center = pt
                            )
                        }
                    }
                }
            }

            // ── PART 2: Star Goes Up Like It Bursts (0.28 -> 0.42) ──────────────────
            if (t in 0.28f..0.42f) {
                val s2 = ((t - 0.28f) / 0.14f).coerceIn(0f, 1f)
                if (s2 < 0.44f) {
                    // Upward surge from centerStagePos to burstApexPos with building shake
                    val riseProg = easeInOutCubic(s2 / 0.44f)
                    val tremorAmp = if (riseProg > 0.55f) {
                        7.5.dp.toPx() * ((riseProg - 0.55f) / 0.45f)
                    } else 0f
                    val shakeX = sin(riseProg * 40f) * tremorAmp
                    val shakeY = cos(riseProg * 30f) * (tremorAmp * 0.5f)
                    val starPos = Offset(
                        x = centerStagePos.x + (burstApexPos.x - centerStagePos.x) * riseProg + shakeX,
                        y = centerStagePos.y + (burstApexPos.y - centerStagePos.y) * riseProg + shakeY
                    )

                    drawLine(
                        brush = Brush.verticalGradient(
                            colors = if (isWhitePinkBlue) {
                                listOf(
                                    auroraWhite.copy(alpha = 0.82f),
                                    auroraPink.copy(alpha = 0.52f),
                                    auroraBlue.copy(alpha = 0.30f),
                                    Color.Transparent
                                )
                            } else {
                                listOf(
                                    starBright.copy(alpha = 0.72f),
                                    starPrimary.copy(alpha = 0.34f),
                                    Color.Transparent
                                )
                            },
                            startY = starPos.y,
                            endY = centerStagePos.y
                        ),
                        start = starPos,
                        end = centerStagePos,
                        strokeWidth = 7.dp.toPx(),
                        cap = StrokeCap.Round
                    )

                    particles.take(14).forEachIndexed { idx, pt ->
                        val orbitR = (28.dp.toPx() + 18.dp.toPx() * riseProg) * pt.distanceFactor
                        val px = starPos.x + cos(pt.angleRad + riseProg * 4.5f) * orbitR
                        val py = starPos.y + sin(pt.angleRad + riseProg * 4.5f) * orbitR
                        val ptColor = if (isWhitePinkBlue) {
                            when (idx % 3) {
                                0 -> auroraWhite
                                1 -> auroraPink
                                else -> auroraBlueBright
                            }
                        } else {
                            starBright
                        }
                        drawCircle(
                            color = ptColor.copy(alpha = (0.85f * riseProg).coerceIn(0f, 1f)),
                            radius = pt.radiusDp.dp.toPx() * 0.65f,
                            center = Offset(px, py)
                        )
                    }

                    drawBlueGeminiSparkle(
                        center = starPos,
                        outerRadius = 28.dp.toPx() + 10.dp.toPx() * riseProg,
                        deepBlue = starDeep,
                        primaryBlue = starPrimary,
                        brightBlue = starBright
                    )
                } else {
                    // Star bursts at burstApexPos!
                    val burstProg = easeOutCubic((s2 - 0.44f) / 0.56f)
                    val shockAlpha = (1f - burstProg).coerceIn(0f, 1f) * 0.78f
                    if (shockAlpha > 0.02f) {
                        drawCircle(
                            color = starBright.copy(alpha = shockAlpha),
                            radius = 18.dp.toPx() + 104.dp.toPx() * burstProg,
                            center = burstApexPos,
                            style = Stroke(width = (5.dp.toPx() * (1f - 0.65f * burstProg)).coerceAtLeast(1.dp.toPx()))
                        )
                    }

                    val coreFade = (1f - burstProg * 1.55f).coerceIn(0f, 1f)
                    if (coreFade > 0.02f) {
                        drawBlueGeminiSparkle(
                            center = burstApexPos,
                            outerRadius = 38.dp.toPx() * (1f + 0.4f * burstProg),
                            deepBlue = starDeep.copy(alpha = coreFade),
                            primaryBlue = starPrimary.copy(alpha = coreFade),
                            brightBlue = starBright.copy(alpha = coreFade),
                            alpha = coreFade
                        )
                    }

                    val maxBlast = 148.dp.toPx()
                    particles.forEachIndexed { idx, pt ->
                        val dist = maxBlast * pt.distanceFactor * burstProg
                        val pos = Offset(
                            x = burstApexPos.x + cos(pt.angleRad) * dist,
                            y = burstApexPos.y + sin(pt.angleRad) * dist
                        )
                        val pAlpha = (1f - burstProg * 0.25f).coerceIn(0f, 1f)
                        val ptTone = if (isWhitePinkBlue) {
                            when (idx % 3) {
                                0 -> auroraWhite
                                1 -> auroraPink
                                else -> auroraBlueBright
                            }
                        } else {
                            starBright
                        }
                        if (pt.isMiniStar) {
                            drawBlueGeminiSparkle(
                                center = pos,
                                outerRadius = 7.5.dp.toPx() * (1f - 0.3f * burstProg),
                                deepBlue = (if (isWhitePinkBlue) auroraBlue else starDeep).copy(alpha = pAlpha),
                                primaryBlue = (if (isWhitePinkBlue) auroraPink else starPrimary).copy(alpha = pAlpha),
                                brightBlue = (if (isWhitePinkBlue) auroraWhite else starBright).copy(alpha = pAlpha),
                                alpha = pAlpha
                            )
                        } else {
                            drawCircle(
                                color = ptTone.copy(alpha = pAlpha * 0.92f),
                                radius = pt.radiusDp.dp.toPx(),
                                center = pos
                            )
                        }
                    }
                }
            }

            // ── PART 3: Star Comes Back to Life & Goes Up Into Camera Bar (0.42 -> 0.56) ─
            if (t in 0.42f..0.56f) {
                val s3 = ((t - 0.42f) / 0.14f).coerceIn(0f, 1f)
                if (s3 < 0.42f) {
                    val reformProg = easeInOutCubic(s3 / 0.42f)
                    val coalesce = 1f - reformProg
                    val maxBlast = 148.dp.toPx()
                    particles.forEachIndexed { idx, pt ->
                        val dist = maxBlast * pt.distanceFactor * coalesce
                        val spiralAng = pt.angleRad + reformProg * 0.85f
                        val pos = Offset(
                            x = burstApexPos.x + cos(spiralAng) * dist,
                            y = burstApexPos.y + sin(spiralAng) * dist
                        )
                        val ptTone = if (isWhitePinkBlue) {
                            when (idx % 3) {
                                0 -> auroraWhite
                                1 -> auroraPink
                                else -> auroraBlueBright
                            }
                        } else {
                            starBright
                        }
                        drawCircle(
                            color = ptTone.copy(alpha = 0.85f * coalesce + 0.15f),
                            radius = pt.radiusDp.dp.toPx(),
                            center = pos
                        )
                    }

                    // Rebirth halo pulse as the star comes back to life
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                starBright.copy(alpha = 0.55f * reformProg),
                                starPrimary.copy(alpha = 0.28f * reformProg),
                                Color.Transparent
                            ),
                            center = burstApexPos,
                            radius = 58.dp.toPx() * (0.4f + 0.6f * reformProg)
                        ),
                        radius = 58.dp.toPx() * (0.4f + 0.6f * reformProg),
                        center = burstApexPos
                    )
                    drawBlueGeminiSparkle(
                        center = burstApexPos,
                        outerRadius = 36.dp.toPx() * (0.3f + 0.7f * reformProg),
                        deepBlue = starDeep.copy(alpha = reformProg),
                        primaryBlue = starPrimary.copy(alpha = reformProg),
                        brightBlue = starBright.copy(alpha = reformProg),
                        alpha = reformProg
                    )
                } else {
                    val rise = easeInOutCubic((s3 - 0.42f) / 0.58f)
                    val starPos = Offset(
                        x = burstApexPos.x + (cameraPos.x - burstApexPos.x) * rise,
                        y = burstApexPos.y + (cameraPos.y - burstApexPos.y) * rise
                    )
                    drawLine(
                        brush = Brush.verticalGradient(
                            colors = if (isWhitePinkBlue) {
                                listOf(
                                    auroraWhite.copy(alpha = 0.86f),
                                    auroraPink.copy(alpha = 0.58f),
                                    auroraBlue.copy(alpha = 0.36f),
                                    Color.Transparent
                                )
                            } else {
                                listOf(
                                    starBright.copy(alpha = 0.78f),
                                    starPrimary.copy(alpha = 0.38f),
                                    Color.Transparent
                                )
                            },
                            startY = cameraPos.y,
                            endY = (starPos.y + 84.dp.toPx()).coerceAtMost(h * 0.55f)
                        ),
                        start = cameraPos,
                        end = starPos,
                        strokeWidth = 8.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    val shrinkFade = if (rise > 0.85f) 1f - ((rise - 0.85f) / 0.15f) else 1f
                    drawBlueGeminiSparkle(
                        center = starPos,
                        outerRadius = (34.dp.toPx() * (1f - 0.72f * rise)).coerceAtLeast(8.dp.toPx()),
                        deepBlue = starDeep.copy(alpha = shrinkFade),
                        primaryBlue = starPrimary.copy(alpha = shrinkFade),
                        brightBlue = starBright.copy(alpha = shrinkFade),
                        alpha = shrinkFade
                    )
                    if (rise > 0.68f) {
                        val ringAlpha = 0.85f * ((rise - 0.68f) / 0.32f)
                        drawCircle(
                            brush = if (isWhitePinkBlue) {
                                Brush.sweepGradient(
                                    colors = listOf(
                                        auroraWhite.copy(alpha = ringAlpha),
                                        auroraPink.copy(alpha = ringAlpha),
                                        auroraBlue.copy(alpha = ringAlpha),
                                        auroraWhite.copy(alpha = ringAlpha)
                                    ),
                                    center = cameraPos
                                )
                            } else {
                                Brush.radialGradient(
                                    colors = listOf(
                                        starBright.copy(alpha = ringAlpha),
                                        starBright.copy(alpha = ringAlpha)
                                    ),
                                    center = cameraPos
                                )
                            },
                            radius = cutoutAnchor.radius + 6.dp.toPx(),
                            center = cameraPos,
                            style = Stroke(width = 4.dp.toPx())
                        )
                    }
                }
            }

            // ── PART 4: Soft Full-Screen Radial Flash (0.54 -> 0.66) ────────────────
            if (t in 0.54f..0.66f) {
                val f = ((t - 0.54f) / 0.12f).coerceIn(0f, 1f)
                val flashAlpha = sin(f * PI.toFloat()).coerceIn(0f, 1f) * 0.58f
                drawRect(
                    brush = Brush.radialGradient(
                        colors = if (isWhitePinkBlue) {
                            listOf(
                                auroraWhite.copy(alpha = flashAlpha * 0.92f),
                                auroraPink.copy(alpha = flashAlpha * 0.82f),
                                auroraBlue.copy(alpha = flashAlpha * 0.62f),
                                Color.Transparent
                            )
                        } else {
                            listOf(
                                brightTone.copy(alpha = flashAlpha * 0.9f),
                                primaryTone.copy(alpha = flashAlpha * 0.75f),
                                deepTone.copy(alpha = flashAlpha * 0.4f)
                            )
                        },
                        center = Offset(w * 0.5f, h * 0.36f),
                        radius = maxOf(w, h) * 0.88f
                    )
                )
            }

            // ── PART 5 & 6: Thick Perimeter Sweep From Camera Bar (0.64 -> 1.00) ────
            if (t >= 0.64f) {
                val sweepRaw = ((t - 0.64f) / 0.30f).coerceIn(0f, 1f)
                val sweepProgress = easeInOutCubic(sweepRaw)

                val topEdgeY = edgeInset
                val startX = cutoutAnchor.centerX.coerceIn(edgeInset + cornerRadius, w - edgeInset - cornerRadius)
                val bottomCenter = Offset(w * 0.5f, h - edgeInset)

                val leftPath = Path().apply {
                    moveTo(startX, topEdgeY)
                    lineTo(edgeInset + cornerRadius, topEdgeY)
                    quadraticTo(edgeInset, topEdgeY, edgeInset, topEdgeY + cornerRadius)
                    lineTo(edgeInset, h - edgeInset - cornerRadius)
                    quadraticTo(edgeInset, h - edgeInset, edgeInset + cornerRadius, h - edgeInset)
                    lineTo(bottomCenter.x, bottomCenter.y)
                }

                val rightPath = Path().apply {
                    moveTo(startX, topEdgeY)
                    lineTo(w - edgeInset - cornerRadius, topEdgeY)
                    quadraticTo(w - edgeInset, topEdgeY, w - edgeInset, topEdgeY + cornerRadius)
                    lineTo(w - edgeInset, h - edgeInset - cornerRadius)
                    quadraticTo(w - edgeInset, h - edgeInset, w - edgeInset - cornerRadius, h - edgeInset)
                    lineTo(bottomCenter.x, bottomCenter.y)
                }

                val leftMeasure = PathMeasure().apply { setPath(leftPath, false) }
                val rightMeasure = PathMeasure().apply { setPath(rightPath, false) }

                val leftSeg = Path()
                leftMeasure.getSegment(0f, leftMeasure.length * sweepProgress, leftSeg, true)

                val rightSeg = Path()
                rightMeasure.getSegment(0f, rightMeasure.length * sweepProgress, rightSeg, true)

                val diffusionBrush = if (isWhitePinkBlue) {
                    Brush.verticalGradient(
                        colors = listOf(
                            auroraWhite.copy(alpha = 0.34f),
                            auroraPink.copy(alpha = 0.34f),
                            auroraBlue.copy(alpha = 0.34f),
                            auroraPinkDeep.copy(alpha = 0.28f),
                            auroraWhite.copy(alpha = 0.30f)
                        )
                    )
                } else {
                    Brush.verticalGradient(
                        colors = listOf(primaryTone.copy(alpha = 0.28f), primaryTone.copy(alpha = 0.28f))
                    )
                }

                drawPath(
                    path = leftSeg,
                    brush = diffusionBrush,
                    style = Stroke(width = strokeDiffusion, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = rightSeg,
                    brush = diffusionBrush,
                    style = Stroke(width = strokeDiffusion, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                val trailBrush = if (isWhitePinkBlue) {
                    Brush.verticalGradient(
                        colors = listOf(
                            auroraWhite,
                            auroraPink,
                            auroraBlue,
                            auroraPink,
                            auroraWhite
                        )
                    )
                } else {
                    Brush.verticalGradient(colors = listOf(brightTone, primaryTone, deepTone))
                }
                drawPath(
                    path = leftSeg,
                    brush = trailBrush,
                    style = Stroke(width = strokeCore, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = rightSeg,
                    brush = trailBrush,
                    style = Stroke(width = strokeCore, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                // Razor pearl-white inner luxury filament + leading comet sparks
                val filamentBrush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.92f),
                        Color.White.copy(alpha = 0.55f),
                        Color.White.copy(alpha = 0.85f)
                    )
                )
                drawPath(
                    path = leftSeg,
                    brush = filamentBrush,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = rightSeg,
                    brush = filamentBrush,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                if (sweepProgress in 0.02f..0.98f) {
                    val leftTip = leftMeasure.getPosition(leftMeasure.length * sweepProgress)
                    val rightTip = rightMeasure.getPosition(rightMeasure.length * sweepProgress)
                    listOf(leftTip, rightTip).forEach { tip ->
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.95f),
                                    (if (isWhitePinkBlue) auroraPink else primaryTone).copy(alpha = 0.55f),
                                    Color.Transparent
                                ),
                                center = tip,
                                radius = 16.dp.toPx()
                            ),
                            radius = 16.dp.toPx(),
                            center = tip
                        )
                    }
                }

                if (t >= 0.94f) {
                    val s6 = ((t - 0.94f) / 0.06f).coerceIn(0f, 1f)
                    val meetAlpha = easeInOutCubic(s6)
                    drawOval(
                        brush = Brush.radialGradient(
                            colors = if (isWhitePinkBlue) {
                                listOf(
                                    auroraWhite.copy(alpha = 0.90f * meetAlpha),
                                    auroraPink.copy(alpha = 0.56f * meetAlpha),
                                    auroraBlue.copy(alpha = 0.40f * meetAlpha),
                                    Color.Transparent
                                )
                            } else {
                                listOf(
                                    brightTone.copy(alpha = 0.82f * meetAlpha),
                                    primaryTone.copy(alpha = 0.36f * meetAlpha),
                                    Color.Transparent
                                )
                            },
                            center = bottomCenter,
                            radius = 86.dp.toPx()
                        ),
                        topLeft = Offset(bottomCenter.x - 86.dp.toPx(), bottomCenter.y - 30.dp.toPx()),
                        size = Size(172.dp.toPx(), 60.dp.toPx())
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawDolphinWake(
    wakePoints: List<Offset>,
    colorMid: Color,
    colorBright: Color,
    alpha: Float
) {
    if (alpha <= 0.01f) return
    wakePoints.forEachIndexed { idx, pt ->
        val falloff = 1f - (idx.toFloat() / wakePoints.size.toFloat())
        val tone = if (idx % 2 == 0) colorBright else colorMid
        drawCircle(
            color = tone.copy(alpha = alpha * 0.55f * falloff),
            radius = (2.8.dp.toPx() * falloff).coerceAtLeast(0.8f),
            center = pt
        )
    }
}

private fun DrawScope.drawDolphin(
    center: Offset,
    lengthPx: Float,
    tangentDeg: Float,
    facingScaleY: Float,
    scale: Float,
    tailWave: Float,
    highlight: Color,
    midColor: Color,
    deepColor: Color,
    alpha: Float
) {
    if (alpha <= 0.01f) return
    val l = lengthPx
    val tailDy = tailWave * 0.085f * l

    val bodyPath = Path().apply {
        // Bottle-nose snout tip -> arched forehead -> swept dorsal fin -> tail fluke -> curved belly
        moveTo(0.56f * l, 0.02f * l)
        cubicTo(0.52f * l, -0.06f * l, 0.42f * l, -0.14f * l, 0.24f * l, -0.17f * l)
        cubicTo(0.12f * l, -0.19f * l, 0.03f * l, -0.18f * l, -0.02f * l, -0.17f * l)
        // Dorsal fin
        cubicTo(-0.07f * l, -0.26f * l, -0.11f * l, -0.35f * l, -0.16f * l, -0.34f * l)
        cubicTo(-0.14f * l, -0.25f * l, -0.12f * l, -0.17f * l, -0.16f * l, -0.14f * l)
        // Taper to tail peduncle
        cubicTo(-0.28f * l, -0.11f * l, -0.39f * l, -0.06f * l + tailDy * 0.4f, -0.47f * l, -0.02f * l + tailDy)
        // Tail fluke
        cubicTo(-0.53f * l, -0.10f * l + tailDy * 1.2f, -0.60f * l, -0.18f * l + tailDy * 1.35f, -0.64f * l, -0.16f * l + tailDy * 1.35f)
        cubicTo(-0.57f * l, -0.06f * l + tailDy * 1.1f, -0.54f * l, -0.01f * l + tailDy, -0.53f * l, 0.0f * l + tailDy)
        cubicTo(-0.54f * l, 0.03f * l + tailDy, -0.58f * l, 0.09f * l + tailDy * 1.15f, -0.63f * l, 0.16f * l + tailDy * 1.35f)
        cubicTo(-0.58f * l, 0.17f * l + tailDy * 1.35f, -0.51f * l, 0.10f * l + tailDy * 1.15f, -0.46f * l, 0.04f * l + tailDy * 0.7f)
        // Belly curve back to snout
        cubicTo(-0.34f * l, 0.09f * l + tailDy * 0.3f, -0.12f * l, 0.15f * l, 0.12f * l, 0.14f * l)
        cubicTo(0.32f * l, 0.13f * l, 0.47f * l, 0.09f * l, 0.56f * l, 0.02f * l)
        close()
    }

    val pectoralPath = Path().apply {
        moveTo(0.18f * l, 0.09f * l)
        cubicTo(0.12f * l, 0.18f * l, 0.04f * l, 0.25f * l, -0.01f * l, 0.24f * l)
        cubicTo(0.03f * l, 0.16f * l, 0.07f * l, 0.11f * l, 0.11f * l, 0.08f * l)
        close()
    }

    withTransform({
        translate(left = center.x, top = center.y)
        rotate(degrees = tangentDeg, pivot = Offset.Zero)
        scale(scaleX = scale, scaleY = scale * facingScaleY, pivot = Offset.Zero)
    }) {
        // Luminous aura behind dolphin
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(midColor.copy(alpha = 0.28f * alpha), Color.Transparent),
                center = Offset.Zero,
                radius = 0.72f * l
            ),
            radius = 0.72f * l,
            center = Offset.Zero
        )

        // Dolphin body
        drawPath(
            path = bodyPath,
            brush = Brush.linearGradient(
                colors = listOf(
                    highlight.copy(alpha = alpha),
                    midColor.copy(alpha = alpha),
                    deepColor.copy(alpha = alpha)
                ),
                start = Offset(0.45f * l, -0.25f * l),
                end = Offset(-0.55f * l, 0.20f * l)
            )
        )

        // Pectoral flipper
        drawPath(
            path = pectoralPath,
            brush = Brush.linearGradient(
                colors = listOf(
                    midColor.copy(alpha = alpha * 0.92f),
                    deepColor.copy(alpha = alpha * 0.92f)
                ),
                start = Offset(0.18f * l, 0.08f * l),
                end = Offset(-0.01f * l, 0.24f * l)
            )
        )

        // Luminous dorsal crystal highlight ridge
        val dorsalSheen = Path().apply {
            moveTo(0.46f * l, -0.05f * l)
            cubicTo(0.34f * l, -0.14f * l, 0.16f * l, -0.17f * l, 0.01f * l, -0.15f * l)
        }
        drawPath(
            path = dorsalSheen,
            color = highlight.copy(alpha = alpha * 0.72f),
            style = Stroke(width = (0.028f * l).coerceAtLeast(1.4f), cap = StrokeCap.Round)
        )

        // Specular eye gleam
        drawCircle(
            color = highlight.copy(alpha = alpha * 0.95f),
            radius = (0.025f * l).coerceAtLeast(1.4f),
            center = Offset(0.39f * l, -0.02f * l)
        )
    }
}

private fun resolveCameraCutoutAnchor(
    rect: Rect?,
    overlayWindowOffset: Offset,
    canvasWidth: Float,
    fallbackTopY: Float,
    defaultRadius: Float
): CutoutAnchor {
    if (rect == null || rect.isEmpty) {
        return CutoutAnchor(
            centerX = canvasWidth * 0.5f,
            centerY = fallbackTopY,
            radius = defaultRadius
        )
    }
    val localX = (rect.exactCenterX() - overlayWindowOffset.x).coerceIn(24f, canvasWidth - 24f)
    val localY = (rect.exactCenterY() - overlayWindowOffset.y).coerceAtLeast(fallbackTopY * 0.65f)
    val halfSpan = (minOf(rect.width(), rect.height()) / 2f).coerceIn(defaultRadius * 0.6f, defaultRadius * 1.8f)
    return CutoutAnchor(
        centerX = localX,
        centerY = localY,
        radius = halfSpan
    )
}

private fun DrawScope.drawBlueGeminiSparkle(
    center: Offset,
    outerRadius: Float,
    deepBlue: Color,
    primaryBlue: Color,
    brightBlue: Color,
    alpha: Float = 1f
) {
    if (alpha <= 0.01f) return
    val innerOffset = outerRadius * 0.24f
    val sparklePath = Path().apply {
        moveTo(center.x, center.y - outerRadius)
        quadraticTo(center.x + innerOffset, center.y - innerOffset, center.x + outerRadius, center.y)
        quadraticTo(center.x + innerOffset, center.y + innerOffset, center.x, center.y + outerRadius)
        quadraticTo(center.x - innerOffset, center.y + innerOffset, center.x - outerRadius, center.y)
        quadraticTo(center.x - innerOffset, center.y - innerOffset, center.x, center.y - outerRadius)
        close()
    }

    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(primaryBlue.copy(alpha = 0.35f * alpha), Color.Transparent),
            center = center,
            radius = outerRadius * 1.45f
        ),
        radius = outerRadius * 1.45f,
        center = center
    )

    drawPath(
        path = sparklePath,
        brush = Brush.linearGradient(
            colors = listOf(
                brightBlue.copy(alpha = alpha),
                primaryBlue.copy(alpha = alpha),
                deepBlue.copy(alpha = alpha)
            ),
            start = Offset(center.x - outerRadius, center.y - outerRadius),
            end = Offset(center.x + outerRadius, center.y + outerRadius)
        )
    )

    // Cut-diamond pearl inner heart & razor specular glint rays on hero stars
    if (outerRadius >= 12f) {
        val innerR = outerRadius * 0.44f
        val innerOffset = innerR * 0.24f
        val heartPath = Path().apply {
            moveTo(center.x, center.y - innerR)
            quadraticTo(center.x + innerOffset, center.y - innerOffset, center.x + innerR, center.y)
            quadraticTo(center.x + innerOffset, center.y + innerOffset, center.x, center.y + innerR)
            quadraticTo(center.x - innerOffset, center.y + innerOffset, center.x - innerR, center.y)
            quadraticTo(center.x - innerOffset, center.y - innerOffset, center.x, center.y - innerR)
            close()
        }
        drawPath(
            path = heartPath,
            color = Color.White.copy(alpha = alpha * 0.88f)
        )
        val flareLen = outerRadius * 1.25f
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, Color.White.copy(alpha = alpha * 0.72f), Color.Transparent),
                startX = center.x - flareLen,
                endX = center.x + flareLen
            ),
            start = Offset(center.x - flareLen, center.y),
            end = Offset(center.x + flareLen, center.y),
            strokeWidth = 1.4.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color.White.copy(alpha = alpha * 0.72f), Color.Transparent),
                startY = center.y - flareLen,
                endY = center.y + flareLen
            ),
            start = Offset(center.x, center.y - flareLen),
            end = Offset(center.x, center.y + flareLen),
            strokeWidth = 1.4.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

private fun easeInOutCubic(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return if (t < 0.5f) {
        4f * t * t * t
    } else {
        1f - ((-2f * t + 2f) * (-2f * t + 2f) * (-2f * t + 2f)) / 2f
    }
}

private fun easeOutCubic(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    val inv = 1f - t
    return 1f - inv * inv * inv
}
