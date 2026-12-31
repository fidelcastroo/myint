package com.myintplus.ui.mobile.compose

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.myintplus.handler.SeasonalHolidayHelper
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Tracks whether the New Year season (Dec 31 00:00 – Jan 1 23:59:59) is active right now,
 * silently re-evaluating on ON_RESUME and across midnight without any toast or dialog.
 */
@Composable
fun rememberIsNewYearSeasonActive(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var active by remember { mutableStateOf(SeasonalHolidayHelper.isNewYearSeasonActive()) }
    var resumeTick by remember { mutableLongStateOf(0L) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                active = SeasonalHolidayHelper.isNewYearSeasonActive()
                resumeTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(active, resumeTick) {
        while (true) {
            val now = System.currentTimeMillis()
            active = SeasonalHolidayHelper.isNewYearSeasonActive(now)
            val waitMs = minOf(60_000L, SeasonalHolidayHelper.millisUntilNextMidnight(now) + 250L)
            delay(waitMs)
        }
    }

    return active
}

private class SnowflakeState(
    var xFraction: Float,
    var yFraction: Float,
    val radiusDp: Float,
    val speedPerSec: Float,
    val swayAmplitude: Float,
    val swayFreq: Float,
    val phase: Float,
    val alpha: Float,
)

private class FallingSantaState(
    var xFraction: Float,
    var yFraction: Float,
    val sizeDp: Float,
    val speedPerSec: Float,
    val swayAmplitude: Float,
    val swayFreq: Float,
    val tiltDeg: Float,
    val phase: Float,
)

/**
 * Non-interactive, touch-passthrough snow + cheerful falling Santa Claus overlay
 * rendered over the main Configuration screen only during Dec 31 00:00 – Jan 1 23:59:59.
 * Uses a cached ImageBitmap for Santa so 120 fps scrolling/drawing stays smooth and lightweight.
 * Automatically pauses when the app moves to background (ON_PAUSE / ON_STOP).
 */
@Composable
fun NewYearSnowAndSantaOverlay(
    modifier: Modifier = Modifier,
) {
    val isSeasonActive = rememberIsNewYearSeasonActive()
    if (!isSeasonActive) return

    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val santaBitmap = remember { createSantaImageBitmap(sizePx = 192) }
    val snowflakes = remember {
        val rng = Random(20261231)
        List(72) {
            val isMedium = rng.nextFloat() > 0.72f
            SnowflakeState(
                xFraction = rng.nextFloat(),
                yFraction = rng.nextFloat(),
                radiusDp = if (isMedium) 2.2f + rng.nextFloat() * 1.4f else 1.0f + rng.nextFloat() * 1.2f,
                speedPerSec = if (isMedium) 0.055f + rng.nextFloat() * 0.04f else 0.032f + rng.nextFloat() * 0.03f,
                swayAmplitude = 0.008f + rng.nextFloat() * 0.014f,
                swayFreq = 0.6f + rng.nextFloat() * 0.9f,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                alpha = if (isMedium) 0.85f + rng.nextFloat() * 0.15f else 0.45f + rng.nextFloat() * 0.45f,
            )
        }
    }
    val santas = remember {
        listOf(
            FallingSantaState(xFraction = 0.14f, yFraction = 0.08f, sizeDp = 58f, speedPerSec = 0.052f, swayAmplitude = 0.018f, swayFreq = 0.85f, tiltDeg = 14f, phase = 0.2f),
            FallingSantaState(xFraction = 0.86f, yFraction = -0.06f, sizeDp = 54f, speedPerSec = 0.048f, swayAmplitude = 0.016f, swayFreq = 0.72f, tiltDeg = -13f, phase = 1.6f),
            FallingSantaState(xFraction = 0.42f, yFraction = 0.30f, sizeDp = 52f, speedPerSec = 0.056f, swayAmplitude = 0.020f, swayFreq = 0.92f, tiltDeg = 12f, phase = 2.9f),
            FallingSantaState(xFraction = 0.78f, yFraction = 0.50f, sizeDp = 56f, speedPerSec = 0.046f, swayAmplitude = 0.015f, swayFreq = 0.78f, tiltDeg = -15f, phase = 4.1f),
            FallingSantaState(xFraction = 0.24f, yFraction = 0.72f, sizeDp = 50f, speedPerSec = 0.054f, swayAmplitude = 0.017f, swayFreq = 0.88f, tiltDeg = 13f, phase = 5.0f),
            FallingSantaState(xFraction = 0.62f, yFraction = 0.90f, sizeDp = 54f, speedPerSec = 0.050f, swayAmplitude = 0.016f, swayFreq = 0.80f, tiltDeg = -12f, phase = 0.9f),
        )
    }

    var elapsedSeconds by remember { mutableStateOf(0f) }

    LaunchedEffect(isResumed, isSeasonActive) {
        if (!isResumed || !isSeasonActive) return@LaunchedEffect
        var lastFrameNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastFrameNanos == 0L) {
                    lastFrameNanos = frameNanos
                    return@withFrameNanos
                }
                val dt = ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastFrameNanos = frameNanos
                elapsedSeconds += dt

                for (i in snowflakes.indices) {
                    val flake = snowflakes[i]
                    flake.yFraction += flake.speedPerSec * dt
                    if (flake.yFraction > 1.04f) {
                        flake.yFraction = -0.04f
                        flake.xFraction = ((flake.xFraction + 0.37f) % 1f)
                    }
                }
                for (i in santas.indices) {
                    val santa = santas[i]
                    santa.yFraction += santa.speedPerSec * dt
                    if (santa.yFraction > 1.16f) {
                        santa.yFraction = -0.14f
                        santa.xFraction = ((santa.xFraction + 0.29f) % 0.82f) + 0.09f
                    }
                }
            }
        }
    }

    // Trigger draw invalidation cleanly when elapsedSeconds advances
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("new_year_santa_snow_overlay"),
    ) {
        val w = size.width
        val h = size.height
        val t = elapsedSeconds

        for (i in snowflakes.indices) {
            val flake = snowflakes[i]
            val swayX = sin(t * flake.swayFreq + flake.phase) * flake.swayAmplitude * w
            val cx = (flake.xFraction * w + swayX)
            val cy = flake.yFraction * h
            val r = flake.radiusDp * density
            drawCircle(
                color = Color.White.copy(alpha = flake.alpha),
                radius = r,
                center = Offset(cx, cy),
            )
        }

        for (i in santas.indices) {
            val santa = santas[i]
            val sway = sin(t * santa.swayFreq + santa.phase)
            val cx = santa.xFraction * w + sway * santa.swayAmplitude * w
            val cy = santa.yFraction * h
            val drawSize = (santa.sizeDp * density).roundToInt()
            val half = drawSize / 2
            val angle = santa.tiltDeg * sway

            withTransform({
                rotate(degrees = angle, pivot = Offset(cx, cy))
            }) {
                drawImage(
                    image = santaBitmap,
                    dstOffset = IntOffset((cx - half).roundToInt(), (cy - half).roundToInt()),
                    dstSize = IntSize(drawSize, drawSize),
                )
            }
        }
    }
}

/**
 * Vector Santa Claus hat badge placed on top-right or top-left corner of app logos
 * during the New Year window (Dec 31 00:00 – Jan 1 23:59:59).
 */
@Composable
fun SantaHatOverlay(
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.testTag("santa_hat_overlay")) {
        val w = size.width
        val h = size.height

        // Subtle shadow behind the hat brim
        drawOval(
            color = Color.Black.copy(alpha = 0.25f),
            topLeft = Offset(w * 0.06f, h * 0.64f),
            size = androidx.compose.ui.geometry.Size(w * 0.72f, h * 0.26f),
        )

        // Red cone curving playfully to the right
        val conePath = Path().apply {
            moveTo(w * 0.14f, h * 0.70f)
            cubicTo(w * 0.18f, h * 0.16f, w * 0.56f, h * 0.04f, w * 0.86f, h * 0.36f)
            quadraticTo(w * 0.70f, h * 0.42f, w * 0.62f, h * 0.52f)
            quadraticTo(w * 0.68f, h * 0.60f, w * 0.70f, h * 0.70f)
            close()
        }
        drawPath(conePath, color = Color(0xFFD91E2A))

        // Highlight fold on the red cone
        val foldPath = Path().apply {
            moveTo(w * 0.26f, h * 0.62f)
            cubicTo(w * 0.30f, h * 0.30f, w * 0.54f, h * 0.18f, w * 0.72f, h * 0.34f)
        }
        drawPath(
            foldPath,
            color = Color(0xFFFF5A5F).copy(alpha = 0.55f),
            style = Stroke(width = (w * 0.08f).coerceAtLeast(1.5f), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Fluffy white fur brim
        val brimPath = Path().apply {
            moveTo(w * 0.08f, h * 0.74f)
            quadraticTo(w * 0.10f, h * 0.60f, w * 0.24f, h * 0.62f)
            quadraticTo(w * 0.40f, h * 0.54f, w * 0.58f, h * 0.62f)
            quadraticTo(w * 0.74f, h * 0.60f, w * 0.74f, h * 0.74f)
            quadraticTo(w * 0.72f, h * 0.88f, w * 0.56f, h * 0.86f)
            quadraticTo(w * 0.40f, h * 0.90f, w * 0.22f, h * 0.86f)
            quadraticTo(w * 0.09f, h * 0.88f, w * 0.08f, h * 0.74f)
            close()
        }
        drawPath(brimPath, color = Color(0xFFFDFDFD))
        drawPath(
            brimPath,
            color = Color(0xFFE2E8F0),
            style = Stroke(width = (w * 0.03f).coerceAtLeast(1f)),
        )

        // Fluffy white pom-pom at tip
        drawCircle(
            color = Color(0xFFCBD5E1),
            radius = w * 0.135f,
            center = Offset(w * 0.86f, h * 0.44f),
        )
        drawCircle(
            color = Color(0xFFFFFFFF),
            radius = w * 0.12f,
            center = Offset(w * 0.855f, h * 0.425f),
        )
    }
}

/**
 * Renders the cheerful falling Santa Claus character matching the reference GIF once into
 * a reusable ImageBitmap (arms raised, red suit, white fur trim & beard, black belt & boots,
 * smiling face, red-white pom-pom hat).
 */
private fun createSantaImageBitmap(sizePx: Int): ImageBitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val s = sizePx.toFloat()

    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val red = 0xFFD91E2A.toInt()
    val redLight = 0xFFEF4444.toInt()
    val white = 0xFFFDFDFD.toInt()
    val softGray = 0xFFE2E8F0.toInt()
    val skin = 0xFFFFCFB3.toInt()
    val cheek = 0xFFF48FB1.toInt()
    val black = 0xFF1A1D24.toInt()
    val gold = 0xFFFBBF24.toInt()

    // Boots
    paint.color = black
    c.drawRoundRect(RectF(s * 0.30f, s * 0.82f, s * 0.46f, s * 0.93f), s * 0.04f, s * 0.04f, paint)
    c.drawRoundRect(RectF(s * 0.54f, s * 0.82f, s * 0.70f, s * 0.93f), s * 0.04f, s * 0.04f, paint)

    // Raised arms (red sleeves + white cuffs + black mittens)
    paint.strokeCap = Paint.Cap.ROUND
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = s * 0.12f
    paint.color = red
    c.drawLine(s * 0.34f, s * 0.52f, s * 0.17f, s * 0.34f, paint)
    c.drawLine(s * 0.66f, s * 0.52f, s * 0.83f, s * 0.34f, paint)
    paint.style = Paint.Style.FILL

    // White cuffs
    paint.color = white
    c.drawCircle(s * 0.21f, s * 0.38f, s * 0.068f, paint)
    c.drawCircle(s * 0.79f, s * 0.38f, s * 0.068f, paint)

    // Black mittens
    paint.color = black
    c.drawCircle(s * 0.15f, s * 0.31f, s * 0.058f, paint)
    c.drawCircle(s * 0.85f, s * 0.31f, s * 0.058f, paint)

    // Red legs / pants
    paint.color = red
    c.drawRoundRect(RectF(s * 0.31f, s * 0.66f, s * 0.47f, s * 0.84f), s * 0.06f, s * 0.06f, paint)
    c.drawRoundRect(RectF(s * 0.53f, s * 0.66f, s * 0.69f, s * 0.84f), s * 0.06f, s * 0.06f, paint)

    // White pant cuffs
    paint.color = white
    c.drawRoundRect(RectF(s * 0.295f, s * 0.79f, s * 0.485f, s * 0.845f), s * 0.03f, s * 0.03f, paint)
    c.drawRoundRect(RectF(s * 0.515f, s * 0.79f, s * 0.705f, s * 0.845f), s * 0.03f, s * 0.03f, paint)

    // Plump red jacket / belly
    paint.color = red
    c.drawOval(RectF(s * 0.26f, s * 0.44f, s * 0.74f, s * 0.78f), paint)

    // Subtle coat highlight
    paint.color = redLight
    c.drawOval(RectF(s * 0.34f, s * 0.46f, s * 0.60f, s * 0.70f), paint)

    // Center white fur trim
    paint.color = white
    c.drawRoundRect(RectF(s * 0.465f, s * 0.46f, s * 0.535f, s * 0.75f), s * 0.025f, s * 0.025f, paint)

    // Bottom white fur trim
    c.drawRoundRect(RectF(s * 0.26f, s * 0.70f, s * 0.74f, s * 0.775f), s * 0.04f, s * 0.04f, paint)

    // Black belt + gold buckle
    paint.color = black
    c.drawRoundRect(RectF(s * 0.26f, s * 0.60f, s * 0.74f, s * 0.675f), s * 0.02f, s * 0.02f, paint)
    paint.color = gold
    c.drawRoundRect(RectF(s * 0.43f, s * 0.59f, s * 0.57f, s * 0.685f), s * 0.02f, s * 0.02f, paint)
    paint.color = black
    c.drawRoundRect(RectF(s * 0.462f, s * 0.618f, s * 0.538f, s * 0.658f), s * 0.01f, s * 0.01f, paint)

    // Head (skin)
    paint.color = skin
    c.drawCircle(s * 0.50f, s * 0.34f, s * 0.145f, paint)

    // Fluffy white beard
    paint.color = white
    c.drawCircle(s * 0.50f, s * 0.45f, s * 0.115f, paint)
    c.drawCircle(s * 0.415f, s * 0.415f, s * 0.078f, paint)
    c.drawCircle(s * 0.585f, s * 0.415f, s * 0.078f, paint)
    paint.color = softGray
    c.drawArc(RectF(s * 0.39f, s * 0.38f, s * 0.61f, s * 0.56f), 20f, 140f, false, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = softGray
        strokeWidth = s * 0.012f
    })

    // Rosy cheeks
    paint.color = cheek
    paint.alpha = 140
    c.drawCircle(s * 0.425f, s * 0.365f, s * 0.032f, paint)
    c.drawCircle(s * 0.575f, s * 0.365f, s * 0.032f, paint)
    paint.alpha = 255

    // Eyes
    paint.color = black
    c.drawCircle(s * 0.45f, s * 0.325f, s * 0.020f, paint)
    c.drawCircle(s * 0.55f, s * 0.325f, s * 0.020f, paint)

    // Round nose
    paint.color = redLight
    c.drawCircle(s * 0.50f, s * 0.355f, s * 0.026f, paint)

    // Mustache
    paint.color = white
    c.drawOval(RectF(s * 0.40f, s * 0.368f, s * 0.50f, s * 0.418f), paint)
    c.drawOval(RectF(s * 0.50f, s * 0.368f, s * 0.60f, s * 0.418f), paint)

    // Santa hat red cone
    val hatPath = AndroidPath().apply {
        moveTo(s * 0.34f, s * 0.25f)
        cubicTo(s * 0.36f, s * 0.06f, s * 0.60f, s * 0.04f, s * 0.72f, s * 0.17f)
        quadTo(s * 0.64f, s * 0.20f, s * 0.66f, s * 0.25f)
        close()
    }
    paint.color = red
    c.drawPath(hatPath, paint)

    // Hat white brim
    paint.color = white
    c.drawRoundRect(RectF(s * 0.32f, s * 0.22f, s * 0.68f, s * 0.29f), s * 0.038f, s * 0.038f, paint)

    // Hat pom-pom
    c.drawCircle(s * 0.73f, s * 0.19f, s * 0.052f, paint)

    return bmp.asImageBitmap()
}
