package com.myintplus.ui.mobile.main.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myintplus.R
import com.myintplus.handler.SpeedTestEngine
import com.myintplus.handler.SpeedTestPhase
import com.myintplus.handler.SpeedTestProgress
import com.myintplus.ui.mobile.compose.GoButtonShape
import com.myintplus.ui.mobile.compose.IosGreen
import com.myintplus.ui.mobile.compose.IosRed
import com.myintplus.ui.mobile.compose.LocalMyintThemeStyle
import com.myintplus.ui.mobile.compose.SpeedTestLayout
import com.myintplus.ui.mobile.compose.ThemeUiStyle

private val TitleDarkColor = Color(0xFFE5E5EA)
private val LabelGrayColor = Color(0xFF9CA3AF)

@Composable
fun SpeedTestCard(
    state: SpeedTestProgress,
    onToggleSpeedTest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val themeStyle = LocalMyintThemeStyle.current

    val cardBg = themeStyle.cardBackground
    val cardBorder = themeStyle.cardBorder
    val ringBg = themeStyle.goRingBg
    val ringBorder = themeStyle.goRingBorder
    val innerBtnBg = themeStyle.goInnerBg
    val metricBoxBg = themeStyle.metricBoxBackground
    val metricBoxBorder = themeStyle.metricBoxBorder
    val accentColor = themeStyle.primary
    val titleColor = TitleDarkColor
    val statusColor = if (themeStyle.isHudCornerFramed) themeStyle.secondary else Color.White
    val labelColor = LabelGrayColor
    val numberColor = Color.White

    val statusText = when (state.phase) {
        SpeedTestPhase.IDLE -> stringResource(R.string.speed_test_ready)
        SpeedTestPhase.PING -> stringResource(R.string.speed_test_pinging)
        SpeedTestPhase.DOWNLOAD -> stringResource(R.string.speed_test_downloading)
        SpeedTestPhase.UPLOAD -> stringResource(R.string.speed_test_uploading)
        SpeedTestPhase.COMPLETED -> stringResource(R.string.speed_test_completed)
        SpeedTestPhase.ERROR -> stringResource(R.string.speed_test_error)
    }

    val isRunning = state.isRunning
    val actionLabel = if (isRunning) {
        stringResource(R.string.speed_test_stop)
    } else {
        stringResource(R.string.speed_test_go)
    }

    val cardCorner = RoundedCornerShape(
        if (themeStyle.speedTestLayout == SpeedTestLayout.CENTERED_VALLEY) 24.dp else 22.dp
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (themeStyle.isHudCornerFramed) {
                    Modifier.hudCornerBrackets(themeStyle.secondary)
                } else Modifier
            )
            .testTag("speed_test_card"),
        shape = cardCorner,
        color = cardBg,
        border = BorderStroke(if (themeStyle.isThemed) 1.1.dp else 1.dp, cardBorder),
    ) {
        when (themeStyle.speedTestLayout) {
            SpeedTestLayout.CENTERED_FOCUS -> {
                CenteredFocusSpeedTestContent(
                    state = state,
                    statusText = statusText,
                    actionLabel = actionLabel,
                    isRunning = isRunning,
                    themeStyle = themeStyle,
                    onToggleSpeedTest = onToggleSpeedTest,
                )
            }

            SpeedTestLayout.CENTERED_VALLEY -> {
                CenteredValleySpeedTestContent(
                    state = state,
                    statusText = statusText,
                    actionLabel = actionLabel,
                    isRunning = isRunning,
                    themeStyle = themeStyle,
                    onToggleSpeedTest = onToggleSpeedTest,
                )
            }

            SpeedTestLayout.STANDARD -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpeedTestGoButton(
                        label = actionLabel,
                        isRunning = isRunning,
                        buttonShape = themeStyle.goShape,
                        ringBg = ringBg,
                        ringBorder = ringBorder,
                        innerBg = innerBtnBg,
                        accentColor = if (themeStyle.isThemed) themeStyle.goAccent else themeStyle.goGlowColor,
                        glowColor = themeStyle.goGlowColor,
                        isThemed = themeStyle.isThemed,
                        onClick = onToggleSpeedTest,
                    )

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.speed_test_title),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = titleColor,
                                maxLines = 1,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = statusText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (state.phase == SpeedTestPhase.ERROR) IosRed else statusColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SpeedMetricBox(
                                label = stringResource(R.string.speed_test_download),
                                value = SpeedTestEngine.formatSpeedMbpsTr(state.downloadMbps),
                                isEmpty = state.downloadMbps == null,
                                unit = stringResource(R.string.speed_test_unit_mbps),
                                boxBg = metricBoxBg,
                                boxBorder = metricBoxBorder,
                                labelColor = labelColor,
                                numberColor = numberColor,
                                emptyAccent = accentColor,
                                modifier = Modifier.weight(1f),
                            )
                            SpeedMetricBox(
                                label = stringResource(R.string.speed_test_upload),
                                value = SpeedTestEngine.formatSpeedMbpsTr(state.uploadMbps),
                                isEmpty = state.uploadMbps == null,
                                unit = stringResource(R.string.speed_test_unit_mbps),
                                boxBg = metricBoxBg,
                                boxBorder = metricBoxBorder,
                                labelColor = labelColor,
                                numberColor = numberColor,
                                emptyAccent = accentColor,
                                modifier = Modifier.weight(1f),
                            )
                            SpeedMetricBox(
                                label = stringResource(R.string.speed_test_ping),
                                value = SpeedTestEngine.formatPingMsTr(state.pingMs),
                                isEmpty = state.pingMs == null,
                                unit = stringResource(R.string.speed_test_unit_ms),
                                boxBg = metricBoxBg,
                                boxBorder = metricBoxBorder,
                                labelColor = labelColor,
                                numberColor = numberColor,
                                emptyAccent = accentColor,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        SpeedTestErrorBanner(state = state)
                    }
                }
            }
        }
    }
}

@Composable
private fun CenteredFocusSpeedTestContent(
    state: SpeedTestProgress,
    statusText: String,
    actionLabel: String,
    isRunning: Boolean,
    themeStyle: ThemeUiStyle,
    onToggleSpeedTest: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.speed_test_title),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
        )
        Spacer(modifier = Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .size(110.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            Color(0x2864748B),
                            Color(0x10334155),
                            Color.Transparent,
                        )
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            SpeedTestGoButton(
                label = actionLabel,
                isRunning = isRunning,
                buttonShape = GoButtonShape.CIRCLE,
                ringBg = themeStyle.goRingBg,
                ringBorder = themeStyle.goRingBorder,
                innerBg = themeStyle.goInnerBg,
                accentColor = themeStyle.goAccent,
                glowColor = themeStyle.goGlowColor,
                isThemed = true,
                outerSize = 86.dp,
                innerSize = 72.dp,
                onClick = onToggleSpeedTest,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        ThreeColumnIconMetricsRow(
            state = state,
            accentColor = themeStyle.primary,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = statusText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (state.phase == SpeedTestPhase.ERROR) IosRed else Color.White,
            )
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (state.phase == SpeedTestPhase.ERROR) IosRed else IosGreen)
            )
        }
        SpeedTestErrorBanner(state = state)
    }
}

@Composable
private fun CenteredValleySpeedTestContent(
    state: SpeedTestProgress,
    statusText: String,
    actionLabel: String,
    isRunning: Boolean,
    themeStyle: ThemeUiStyle,
    onToggleSpeedTest: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0x555B4CB8),
                        Color(0x38382B78),
                    )
                )
            )
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.speed_test_title),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
            Text(
                text = statusText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = if (state.phase == SpeedTestPhase.ERROR) IosRed else Color.White,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .size(104.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            Color(0x558B5CF6),
                            Color(0x226366F1),
                            Color.Transparent,
                        )
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            SpeedTestGoButton(
                label = actionLabel,
                isRunning = isRunning,
                buttonShape = GoButtonShape.CIRCLE,
                ringBg = themeStyle.goRingBg,
                ringBorder = themeStyle.goRingBorder,
                innerBg = themeStyle.goInnerBg,
                accentColor = themeStyle.goAccent,
                glowColor = themeStyle.goGlowColor,
                isThemed = true,
                outerSize = 84.dp,
                innerSize = 70.dp,
                onClick = onToggleSpeedTest,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        ThreeColumnIconMetricsRow(
            state = state,
            accentColor = Color(0xFFC4B5FD),
        )
        SpeedTestErrorBanner(state = state)
    }
}

@Composable
private fun ThreeColumnIconMetricsRow(
    state: SpeedTestProgress,
    accentColor: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        CenteredIconMetric(
            iconType = MetricIconType.DOWNLOAD,
            label = stringResource(R.string.speed_test_download),
            value = SpeedTestEngine.formatSpeedMbpsTr(state.downloadMbps),
            unit = stringResource(R.string.speed_test_unit_mbps),
            isEmpty = state.downloadMbps == null,
            accentColor = accentColor,
            modifier = Modifier.weight(1f),
        )
        CenteredIconMetric(
            iconType = MetricIconType.UPLOAD,
            label = stringResource(R.string.speed_test_upload),
            value = SpeedTestEngine.formatSpeedMbpsTr(state.uploadMbps),
            unit = stringResource(R.string.speed_test_unit_mbps),
            isEmpty = state.uploadMbps == null,
            accentColor = accentColor,
            modifier = Modifier.weight(1f),
        )
        CenteredIconMetric(
            iconType = MetricIconType.PING,
            label = stringResource(R.string.speed_test_ping),
            value = SpeedTestEngine.formatPingMsTr(state.pingMs),
            unit = stringResource(R.string.speed_test_unit_ms),
            isEmpty = state.pingMs == null,
            accentColor = accentColor,
            modifier = Modifier.weight(1f),
        )
    }
}

private enum class MetricIconType { DOWNLOAD, UPLOAD, PING }

@Composable
private fun CenteredIconMetric(
    iconType: MetricIconType,
    label: String,
    value: String,
    unit: String,
    isEmpty: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Canvas(modifier = Modifier.size(16.dp)) {
            val w = size.width
            val h = size.height
            val stroke = 1.8.dp.toPx()
            val tint = Color.White.copy(alpha = 0.85f)
            when (iconType) {
                MetricIconType.DOWNLOAD -> {
                    drawLine(tint, Offset(w * 0.5f, h * 0.15f), Offset(w * 0.5f, h * 0.82f), stroke, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.25f, h * 0.58f), Offset(w * 0.5f, h * 0.84f), stroke, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.75f, h * 0.58f), Offset(w * 0.5f, h * 0.84f), stroke, StrokeCap.Round)
                }

                MetricIconType.UPLOAD -> {
                    drawLine(tint, Offset(w * 0.5f, h * 0.85f), Offset(w * 0.5f, h * 0.18f), stroke, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.25f, h * 0.42f), Offset(w * 0.5f, h * 0.16f), stroke, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.75f, h * 0.42f), Offset(w * 0.5f, h * 0.16f), stroke, StrokeCap.Round)
                }

                MetricIconType.PING -> {
                    drawLine(tint, Offset(w * 0.22f, h * 0.85f), Offset(w * 0.22f, h * 0.60f), stroke, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.50f, h * 0.85f), Offset(w * 0.50f, h * 0.38f), stroke, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.78f, h * 0.85f), Offset(w * 0.78f, h * 0.18f), stroke, StrokeCap.Round)
                }
            }
        }
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            color = Color.White.copy(alpha = 0.78f),
            maxLines = 1,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = buildAnnotatedString {
                withStyle(
                    SpanStyle(
                        color = if (isEmpty) accentColor else Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                    )
                ) {
                    append(value)
                }
                withStyle(
                    SpanStyle(
                        color = LabelGrayColor,
                        fontWeight = FontWeight.Normal,
                        fontSize = 11.sp,
                    )
                ) {
                    append(" ")
                    append(unit)
                }
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SpeedTestErrorBanner(state: SpeedTestProgress) {
    if (state.phase != SpeedTestPhase.ERROR) return
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = state.errorMessage ?: stringResource(R.string.speed_test_error_timeout),
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Medium,
        color = IosRed,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag("speed_test_error_text"),
    )
}

@Composable
private fun SpeedTestGoButton(
    label: String,
    isRunning: Boolean,
    buttonShape: GoButtonShape,
    ringBg: Color,
    ringBorder: Color,
    innerBg: Color,
    accentColor: Color,
    glowColor: Color,
    isThemed: Boolean,
    outerSize: Dp = 72.dp,
    innerSize: Dp = 58.dp,
    onClick: () -> Unit,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "speed_test_ring")
    val sweepStartAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "speed_test_arc_rotation",
    )
    val buttonDescription = "${stringResource(R.string.speed_test_title)}: $label"
    val outerShape = if (buttonShape == GoButtonShape.ROUNDED_SQUARE) RoundedCornerShape(16.dp) else CircleShape
    val innerShape = if (buttonShape == GoButtonShape.ROUNDED_SQUARE) RoundedCornerShape(12.dp) else CircleShape

    Box(
        modifier = Modifier
            .size(outerSize)
            .clip(outerShape)
            .background(ringBg)
            .border(if (isThemed) 2.dp else 1.5.dp, ringBorder, outerShape)
            .semantics { contentDescription = buttonDescription }
            .testTag("speed_test_button")
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (isRunning) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = 2.5.dp.toPx()
                val inset = strokePx / 2f + 1.5.dp.toPx()
                if (buttonShape == GoButtonShape.ROUNDED_SQUARE) {
                    val cornerPx = 14.dp.toPx()
                    drawRoundRect(
                        color = glowColor,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - inset * 2f, size.height - inset * 2f),
                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                        style = Stroke(width = strokePx),
                    )
                } else {
                    val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                    drawArc(
                        color = glowColor,
                        startAngle = sweepStartAngle,
                        sweepAngle = 210f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .size(innerSize)
                .clip(innerShape)
                .background(innerBg),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                color = accentColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SpeedMetricBox(
    label: String,
    value: String,
    isEmpty: Boolean,
    unit: String,
    boxBg: Color,
    boxBorder: Color,
    labelColor: Color,
    numberColor: Color,
    emptyAccent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(boxBg)
            .then(
                if (boxBorder != Color.Transparent) {
                    Modifier.border(0.75.dp, boxBorder, RoundedCornerShape(12.dp))
                } else Modifier
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = buildAnnotatedString {
                withStyle(
                    SpanStyle(
                        color = if (isEmpty) emptyAccent else numberColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                    )
                ) {
                    append(value)
                }
                withStyle(
                    SpanStyle(
                        color = labelColor,
                        fontWeight = FontWeight.Normal,
                        fontSize = 11.5.sp,
                    )
                ) {
                    append(" ")
                    append(unit)
                }
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun Modifier.hudCornerBrackets(accentColor: Color): Modifier = drawWithContent {
    drawContent()
    val stroke = 2.4.dp.toPx()
    val bracketLen = 16.dp.toPx()
    val pad = 2.dp.toPx()
    val w = size.width
    val h = size.height
    // Top-left bracket
    drawLine(accentColor, Offset(pad, pad + bracketLen), Offset(pad, pad), stroke, StrokeCap.Round)
    drawLine(accentColor, Offset(pad, pad), Offset(pad + bracketLen, pad), stroke, StrokeCap.Round)
    // Top-right bracket
    drawLine(accentColor, Offset(w - pad - bracketLen, pad), Offset(w - pad, pad), stroke, StrokeCap.Round)
    drawLine(accentColor, Offset(w - pad, pad), Offset(w - pad, pad + bracketLen), stroke, StrokeCap.Round)
    // Bottom-left bracket
    drawLine(accentColor, Offset(pad, h - pad - bracketLen), Offset(pad, h - pad), stroke, StrokeCap.Round)
    drawLine(accentColor, Offset(pad, h - pad), Offset(pad + bracketLen, h - pad), stroke, StrokeCap.Round)
    // Bottom-right bracket
    drawLine(accentColor, Offset(w - pad - bracketLen, h - pad), Offset(w - pad, h - pad), stroke, StrokeCap.Round)
    drawLine(accentColor, Offset(w - pad, h - pad), Offset(w - pad, h - pad - bracketLen), stroke, StrokeCap.Round)
}
