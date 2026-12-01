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
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hardware-accelerated native Android Canvas view rendering the full 6-stage audio-locked
 * NameDrop animation directly inside a floating overlay window (outside the main app):
 *
 * 1. Blue 4-point Gemini star drops from the device camera bar / cutout.
 * 2. Sparkles, shakes & bursts into 40 sparkles synced with the chime.
 * 3. Star reforms and rises back into the camera cutout.
 * 4. Full-screen radial blue/theme flash synced with the Gemini sound.
 * 5. Thick perimeter trails sweep down both edges from the camera cutout.
 * 6. Bottom-center convergence bloom, then calls [onAnimationFinished].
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

    private val sparkles = List(40) { idx ->
        Sparkle(
            angleRad = idx * 2.399963f,
            distFactor = 0.28f + ((idx % 7) / 6f) * 0.72f,
            radiusDp = 1.6f + (idx % 4) * 1.0f,
            isMiniStar = idx % 5 == 0
        )
    }

    private val totalDurationMs = ShareSoundPlayer.CHIME_DURATION_MS.toFloat()
    private var normalizedTime = 0f
    private var maxSeenMs = 0L
    private var startWallMs = 0L
    private var running = false
    private var completed = false
    private var cutoutRect: Rect? = null
    private var burstHapticFired = false
    private var flashHapticFired = false

    private val starDeepColor = Color.parseColor("#0055D4")
    private val starPrimaryColor = Color.parseColor("#0A84FF")
    private val starBrightColor = Color.parseColor("#64B5FF")

    private val primaryColor: Int
    private val deepColor: Int
    private val brightColor: Int

    init {
        val (p, d, b) = when (glowTheme) {
            GlowThemeStyle.RED_EDGE -> Triple("#FF3B30", "#D92D20", "#FF8A80")
            GlowThemeStyle.GREEN_GLOW -> Triple("#34C759", "#1B8E3E", "#86EFAC")
            GlowThemeStyle.PURPLE_SURROUNDED -> Triple("#AF52DE", "#7B2CBF", "#D8B4FE")
            GlowThemeStyle.NONE -> Triple("#0A84FF", "#0055D4", "#64B5FF")
        }
        primaryColor = Color.parseColor(p)
        deepColor = Color.parseColor(d)
        brightColor = Color.parseColor(b)
    }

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

            if (!burstHapticFired && currentMs >= 820L) {
                burstHapticFired = true
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            if (!flashHapticFired && currentMs >= 1850L) {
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
        val centerStageY = h * 0.42f
        val t = normalizedTime

        // Stage 1: Star drops from camera bar (0.00 -> 0.14)
        if (t < 0.14f) {
            val p = easeInOutCubic(t / 0.14f)
            val sx = cameraX + (centerStageX - cameraX) * p
            val sy = cameraY + (centerStageY - cameraY) * p

            strokePaint.strokeWidth = dp(6f)
            strokePaint.shader = LinearGradient(
                cameraX,
                cameraY,
                sx,
                sy,
                intArrayOf(
                    withAlpha(starBrightColor, 0.48f * (1f - p * 0.35f)),
                    withAlpha(starPrimaryColor, 0.28f),
                    Color.TRANSPARENT
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawLine(cameraX, cameraY, sx, sy, strokePaint)
            strokePaint.shader = null

            drawBlueStar(canvas, sx, sy, dp(10f) + dp(24f) * p, 1f)
        }

        // Stage 2: Star sparkles, shakes & bursts (0.14 -> 0.28)
        if (t in 0.14f..0.28f) {
            val s2 = ((t - 0.14f) / 0.14f).coerceIn(0f, 1f)
            if (s2 < 0.42f) {
                val shakeProg = s2 / 0.42f
                val amp = dp(7f) * shakeProg
                val sx = centerStageX + sin(shakeProg * 36f) * amp
                val sy = centerStageY + cos(shakeProg * 28f) * (amp * 0.6f)

                sparkles.take(16).forEach { pt ->
                    val orbitR = (dp(36f) + dp(16f) * shakeProg) * pt.distFactor
                    val px = sx + cos(pt.angleRad + shakeProg * 4f) * orbitR
                    val py = sy + sin(pt.angleRad + shakeProg * 4f) * orbitR
                    fillPaint.shader = null
                    fillPaint.color = withAlpha(starBrightColor, (0.85f * shakeProg).coerceIn(0f, 1f))
                    canvas.drawCircle(px, py, dp(pt.radiusDp) * 0.7f, fillPaint)
                }

                drawBlueStar(
                    canvas,
                    sx,
                    sy,
                    dp(34f) * (1f + 0.15f * sin(shakeProg * 18f)),
                    1f
                )
            } else {
                val burstProg = easeOutCubic((s2 - 0.42f) / 0.58f)
                val coreFade = (1f - burstProg * 1.45f).coerceIn(0f, 1f)
                if (coreFade > 0.02f) {
                    drawBlueStar(
                        canvas,
                        centerStageX,
                        centerStageY,
                        dp(36f) * (1f + 0.35f * burstProg),
                        coreFade
                    )
                }

                val maxBlast = dp(142f)
                sparkles.forEach { pt ->
                    val dist = maxBlast * pt.distFactor * burstProg
                    val px = centerStageX + cos(pt.angleRad) * dist
                    val py = centerStageY + sin(pt.angleRad) * dist
                    val pAlpha = (1f - burstProg * 0.25f).coerceIn(0f, 1f)
                    if (pt.isMiniStar) {
                        drawBlueStar(canvas, px, py, dp(7f) * (1f - 0.3f * burstProg), pAlpha)
                    } else {
                        fillPaint.shader = null
                        fillPaint.color = withAlpha(starBrightColor, pAlpha * 0.9f)
                        canvas.drawCircle(px, py, dp(pt.radiusDp), fillPaint)
                    }
                }
            }
        }

        // Stage 3: Star reforms & goes up into camera cutout (0.28 -> 0.42)
        if (t in 0.28f..0.42f) {
            val s3 = ((t - 0.28f) / 0.14f).coerceIn(0f, 1f)
            if (s3 < 0.34f) {
                val coalesce = 1f - easeInOutCubic(s3 / 0.34f)
                val maxBlast = dp(142f)
                sparkles.forEach { pt ->
                    val dist = maxBlast * pt.distFactor * coalesce
                    val px = centerStageX + cos(pt.angleRad) * dist
                    val py = centerStageY + sin(pt.angleRad) * dist
                    fillPaint.shader = null
                    fillPaint.color = withAlpha(starBrightColor, 0.85f * coalesce + 0.15f)
                    canvas.drawCircle(px, py, dp(pt.radiusDp), fillPaint)
                }
                val reformAlpha = easeInOutCubic(s3 / 0.34f)
                drawBlueStar(
                    canvas,
                    centerStageX,
                    centerStageY,
                    dp(32f) * (0.4f + 0.6f * reformAlpha),
                    reformAlpha
                )
            } else {
                val rise = easeInOutCubic((s3 - 0.34f) / 0.66f)
                val sx = centerStageX + (cameraX - centerStageX) * rise
                val sy = centerStageY + (cameraY - centerStageY) * rise

                strokePaint.strokeWidth = dp(8f)
                strokePaint.shader = LinearGradient(
                    cameraX,
                    cameraY,
                    sx,
                    (sy + dp(84f)).coerceAtMost(h * 0.6f),
                    intArrayOf(
                        withAlpha(starBrightColor, 0.72f),
                        withAlpha(starPrimaryColor, 0.35f),
                        Color.TRANSPARENT
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawLine(cameraX, cameraY, sx, sy, strokePaint)
                strokePaint.shader = null

                val shrinkFade = if (rise > 0.85f) 1f - ((rise - 0.85f) / 0.15f) else 1f
                drawBlueStar(
                    canvas,
                    sx,
                    sy,
                    (dp(32f) * (1f - 0.7f * rise)).coerceAtLeast(dp(8f)),
                    shrinkFade
                )

                if (rise > 0.72f) {
                    strokePaint.strokeWidth = dp(4f)
                    strokePaint.shader = null
                    strokePaint.color = withAlpha(starBrightColor, 0.75f * ((rise - 0.72f) / 0.28f))
                    canvas.drawCircle(cameraX, cameraY, cameraRadius + dp(6f), strokePaint)
                }
            }
        }

        // Stage 4: Soft full-screen radial flash (0.40 -> 0.56)
        if (t in 0.40f..0.56f) {
            val f = ((t - 0.40f) / 0.16f).coerceIn(0f, 1f)
            val flashAlpha = sin(f * PI.toFloat()).coerceIn(0f, 1f) * 0.55f
            fillPaint.shader = RadialGradient(
                w * 0.5f,
                h * 0.38f,
                maxOf(w, h) * 0.85f,
                intArrayOf(
                    withAlpha(brightColor, flashAlpha * 0.9f),
                    withAlpha(primaryColor, flashAlpha * 0.75f),
                    withAlpha(deepColor, flashAlpha * 0.4f)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, fillPaint)
            fillPaint.shader = null
        }

        // Stage 5 & 6: Thick perimeter sweep from camera bar + bottom bloom (0.54 -> 1.00)
        if (t >= 0.54f) {
            val sweepRaw = ((t - 0.54f) / 0.38f).coerceIn(0f, 1f)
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
            diffusionPaint.color = withAlpha(primaryColor, 0.28f)
            canvas.drawPath(leftSeg, diffusionPaint)
            canvas.drawPath(rightSeg, diffusionPaint)

            strokePaint.strokeWidth = strokeCore
            strokePaint.shader = LinearGradient(
                0f,
                0f,
                0f,
                h,
                intArrayOf(brightColor, primaryColor, deepColor),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(leftSeg, strokePaint)
            canvas.drawPath(rightSeg, strokePaint)
            strokePaint.shader = null

            if (t >= 0.92f) {
                val s6 = ((t - 0.92f) / 0.08f).coerceIn(0f, 1f)
                val meetAlpha = easeInOutCubic(s6)
                val rx = dp(78f)
                val ry = dp(28f)
                fillPaint.shader = RadialGradient(
                    bottomCenterX,
                    bottomCenterY,
                    rx,
                    intArrayOf(
                        withAlpha(brightColor, 0.82f * meetAlpha),
                        withAlpha(primaryColor, 0.36f * meetAlpha),
                        Color.TRANSPARENT
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
                ovalRect.set(bottomCenterX - rx, bottomCenterY - ry, bottomCenterX + rx, bottomCenterY + ry)
                canvas.drawOval(ovalRect, fillPaint)
                fillPaint.shader = null
            }
        }
    }

    private fun drawBlueStar(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        outerRadius: Float,
        alpha: Float
    ) {
        val inner = outerRadius * 0.24f
        tempPath.reset()
        tempPath.moveTo(cx, cy - outerRadius)
        tempPath.quadTo(cx + inner, cy - inner, cx + outerRadius, cy)
        tempPath.quadTo(cx + inner, cy + inner, cx, cy + outerRadius)
        tempPath.quadTo(cx - inner, cy + inner, cx - outerRadius, cy)
        tempPath.quadTo(cx - inner, cy - inner, cx, cy - outerRadius)
        tempPath.close()

        fillPaint.shader = RadialGradient(
            cx,
            cy,
            outerRadius * 1.45f,
            intArrayOf(withAlpha(starPrimaryColor, 0.35f * alpha), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, outerRadius * 1.45f, fillPaint)

        fillPaint.shader = LinearGradient(
            cx - outerRadius,
            cy - outerRadius,
            cx + outerRadius,
            cy + outerRadius,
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
