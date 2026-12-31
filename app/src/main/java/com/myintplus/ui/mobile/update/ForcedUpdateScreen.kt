package com.myintplus.ui.mobile.update

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myintplus.BuildConfig
import com.myintplus.R
import com.myintplus.update.AppUpdateUtils
import com.myintplus.update.UpdateReleaseInfo
import com.myintplus.update.UpdateUiState
import java.util.Locale

private val AmoledBlack = Color(0xFF000000)
private val CardSurface = Color(0xFF111216)
private val CardBorder = Color(0xFF232630)
private val MutedText = Color(0xFFA0A4B0)
private val SubtleNoteText = Color(0xFF7D8291)
private val BrandBlue = Color(0xFF2689FF)
private val BrandBlueLight = Color(0xFF43C6FF)
private val BrandPurple = Color(0xFF8C4DFF)
private val AmberBackground = Color(0xFF221A08)
private val AmberBorder = Color(0xFF725517)
private val AmberText = Color(0xFFF3C63F)
private val CheckCircleBg = Color(0xFF183254)
private val CheckIconTint = Color(0xFF4EA2FF)
private val AdminMsgCardBg = Color(0xFF0F2039)
private val AdminMsgCardBorder = Color(0xFF1D4E89)
private val AdminMsgBadgeBlue = Color(0xFF4CA3FF)
private val ErrorTint = Color(0xFFFF6B6B)

@Composable
fun ForcedUpdateScreen(
    state: UpdateUiState,
    onUpdateClick: () -> Unit,
) {
    // Mandatory lock: consume hardware/gesture back completely.
    BackHandler(enabled = true) {}

    val info: UpdateReleaseInfo = when (state) {
        is UpdateUiState.Required -> state.info
        is UpdateUiState.Downloading -> state.info
        is UpdateUiState.Installing -> state.info
        is UpdateUiState.AwaitingInstallPermission -> state.info
        is UpdateUiState.Error -> state.info
        UpdateUiState.Hidden -> return
    }

    val displayBullets = info.changelogBullets
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AmoledBlack)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(modifier = Modifier.height(14.dp))

                if (AppUpdateUtils.hasAdminMessage(info.adminMessageTitle, info.adminMessage)) {
                    val msgTitle = info.adminMessageTitle?.trim().orEmpty()
                    val msgBody = info.adminMessage?.trim().orEmpty()
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = AdminMsgCardBg,
                        border = BorderStroke(1.dp, AdminMsgCardBorder.copy(alpha = 0.8f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("update_admin_message_card"),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.admin_fu_message_badge_uppercase),
                                color = AdminMsgBadgeBlue,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.7.sp,
                            )
                            if (msgTitle.isNotEmpty()) {
                                Text(
                                    text = msgTitle,
                                    color = Color.White,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 20.sp,
                                )
                            }
                            if (msgBody.isNotEmpty()) {
                                Text(
                                    text = msgBody,
                                    color = Color(0xFFDCE6F7),
                                    fontSize = 13.5.sp,
                                    lineHeight = 19.sp,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }

                UpdateHeroRingsIcon()

            Spacer(modifier = Modifier.height(8.dp))

            // Amber pill badge
            Surface(
                shape = RoundedCornerShape(50),
                color = AmberBackground,
                border = BorderStroke(1.dp, AmberBorder),
                modifier = Modifier.testTag("update_mandatory_badge"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WarningTriangleIcon(
                        tint = AmberText,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.update_mandatory_badge),
                        color = AmberText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.1.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = stringResource(R.string.update_title_ready),
                color = Color.White,
                fontSize = 31.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                letterSpacing = (-0.5).sp,
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.update_description),
                color = MutedText,
                fontSize = 16.sp,
                lineHeight = 23.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 6.dp),
            )

            Spacer(modifier = Modifier.height(28.dp))

            val showVersionCodes = AppUpdateUtils.shouldShowVersionCodesInCard(
                currentVersionName = BuildConfig.VERSION_NAME,
                targetVersionName = info.displayVersion,
            )
            val currentVersionLabel = if (showVersionCodes) {
                AppUpdateUtils.formatVersionWithCode(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
            } else {
                BuildConfig.VERSION_NAME
            }
            val targetVersionLabel = if (showVersionCodes) {
                AppUpdateUtils.formatVersionWithCode(info.displayVersion, info.requiredVersionCode)
            } else {
                info.displayVersion
            }
            val versionFontSize = if (showVersionCodes) 19.sp else 24.sp

            // Version comparison card
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = CardSurface,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("update_version_card"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(horizontalAlignment = Alignment.Start) {
                        Text(
                            text = stringResource(R.string.update_current_version_label),
                            color = MutedText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = currentVersionLabel,
                            color = Color.White,
                            fontSize = versionFontSize,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    ArrowRightIcon(
                        tint = SubtleNoteText,
                        modifier = Modifier.size(22.dp),
                    )

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = stringResource(R.string.update_new_version_label),
                            color = MutedText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = targetVersionLabel,
                            style = TextStyle(
                                brush = Brush.linearGradient(
                                    colors = listOf(BrandBlueLight, BrandPurple),
                                ),
                                fontSize = versionFontSize,
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                    }
                }
            }

            if (displayBullets.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))

                // Dynamic changelog card (only shown when admin supplied features)
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = CardSurface,
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("update_changelog_card"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp, vertical = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        displayBullets.forEach { bullet ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(CheckCircleBg),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CheckMarkIcon(
                                        tint = CheckIconTint,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                Text(
                                    text = bullet,
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeight = 20.sp,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (state is UpdateUiState.Error) {
                Text(
                    text = state.message,
                    color = ErrorTint,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .testTag("update_error_text"),
                )
            }

            UpdateActionButton(
                state = state,
                onClick = onUpdateClick,
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.update_footer_note),
                color = SubtleNoteText,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 18.dp),
            )
        }
    }
}

@Composable
private fun UpdateHeroRingsIcon() {
    val pulseTransition = rememberInfiniteTransition(label = "ringPulse")
    val ringAlpha by pulseTransition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "ringAlpha",
    )

    Box(
        modifier = Modifier
            .size(228.dp)
            .semantics { contentDescription = "Myint" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        BrandBlue.copy(alpha = 0.24f * ringAlpha),
                        BrandPurple.copy(alpha = 0.14f * ringAlpha),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = size.minDimension * 0.52f,
                ),
                radius = size.minDimension * 0.52f,
                center = center,
            )
            listOf(0.47f, 0.37f, 0.29f).forEachIndexed { idx, factor ->
                val color = if (idx == 0) {
                    Color(0xFF1F2C4C).copy(alpha = 0.72f * ringAlpha)
                } else {
                    Color(0xFF28355E).copy(alpha = 0.6f * ringAlpha)
                }
                drawCircle(
                    color = color,
                    radius = size.minDimension * factor,
                    center = center,
                    style = Stroke(width = 1.25.dp.toPx()),
                )
            }
        }

        // Rounded gradient square with infinity mark
        Box(
            modifier = Modifier
                .size(106.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(
                    Brush.linearGradient(
                        colors = listOf(BrandBlueLight, BrandBlue, BrandPurple),
                        start = Offset(0f, 0f),
                        end = Offset(320f, 320f),
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_stat_name),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(62.dp),
            )
        }

        // Bottom-right circular download badge
        Box(
            modifier = Modifier
                .offset(x = 42.dp, y = 42.dp)
                .size(40.dp)
                .clip(CircleShape)
                .background(Color(0xFF0C1018))
                .border(1.5.dp, Color(0xFF1E2942), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            DownloadArrowIcon(
                tint = BrandBlueLight,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun UpdateActionButton(
    state: UpdateUiState,
    onClick: () -> Unit,
) {
    val isBusy = state is UpdateUiState.Downloading ||
        state is UpdateUiState.Installing ||
        state is UpdateUiState.AwaitingInstallPermission

    val buttonBrush = Brush.horizontalGradient(
        colors = listOf(BrandBlue, BrandPurple),
    )

    val labelText = when (state) {
        is UpdateUiState.Downloading -> {
            if (state.progressPercent != null) {
                stringResource(R.string.update_downloading_percent, state.progressPercent)
            } else {
                val mb = state.downloadedBytes / (1024.0 * 1024.0)
                val mbFormatted = String.format(Locale.forLanguageTag("tr-TR"), "%.1f", mb)
                stringResource(R.string.update_downloading_mb, mbFormatted)
            }
        }
        is UpdateUiState.Installing -> stringResource(R.string.update_installing)
        is UpdateUiState.AwaitingInstallPermission -> stringResource(R.string.update_awaiting_permission)
        is UpdateUiState.Error -> stringResource(R.string.update_action_retry)
        is UpdateUiState.Required -> if (state.hasVerifiedPendingApk) {
            stringResource(R.string.update_action_install_now)
        } else {
            stringResource(R.string.update_action_now)
        }
        UpdateUiState.Hidden -> stringResource(R.string.update_action_now)
    }

    val buttonCd = labelText
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(RoundedCornerShape(50))
            .background(buttonBrush)
            .clickable(enabled = !isBusy, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = buttonCd }
            .testTag("update_primary_button"),
        contentAlignment = Alignment.Center,
    ) {
        if (state is UpdateUiState.Downloading) {
            if (state.progressPercent != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(state.progressPercent.coerceIn(0, 100) / 100f)
                        .height(58.dp)
                        .align(Alignment.CenterStart)
                        .background(Color.White.copy(alpha = 0.16f)),
                )
            }
            if (state.progressPercent != null) {
                LinearProgressIndicator(
                    progress = { state.progressPercent.coerceIn(0, 100) / 100f },
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.22f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.BottomCenter),
                )
            } else {
                LinearProgressIndicator(
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.22f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.BottomCenter),
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (state !is UpdateUiState.Downloading &&
                state !is UpdateUiState.Installing &&
                state !is UpdateUiState.AwaitingInstallPermission
            ) {
                DownloadArrowIcon(
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
            }
            Text(
                text = labelText,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun DownloadArrowIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(
            color = tint,
            start = Offset(w * 0.5f, h * 0.12f),
            end = Offset(w * 0.5f, h * 0.66f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
        val chevron = Path().apply {
            moveTo(w * 0.26f, h * 0.44f)
            lineTo(w * 0.5f, h * 0.68f)
            lineTo(w * 0.74f, h * 0.44f)
        }
        drawPath(chevron, color = tint, style = stroke)
        drawLine(
            color = tint,
            start = Offset(w * 0.18f, h * 0.86f),
            end = Offset(w * 0.82f, h * 0.86f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun WarningTriangleIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.105f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val triangle = Path().apply {
            moveTo(w * 0.5f, h * 0.12f)
            lineTo(w * 0.9f, h * 0.86f)
            lineTo(w * 0.1f, h * 0.86f)
            close()
        }
        drawPath(triangle, color = tint, style = stroke)
        drawLine(
            color = tint,
            start = Offset(w * 0.5f, h * 0.42f),
            end = Offset(w * 0.5f, h * 0.64f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = tint,
            radius = w * 0.06f,
            center = Offset(w * 0.5f, h * 0.75f),
        )
    }
}

@Composable
private fun CheckMarkIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.16f, h * 0.52f)
            lineTo(w * 0.41f, h * 0.77f)
            lineTo(w * 0.86f, h * 0.25f)
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = w * 0.15f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun ArrowRightIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(
            color = tint,
            start = Offset(w * 0.16f, h * 0.5f),
            end = Offset(w * 0.82f, h * 0.5f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
        val head = Path().apply {
            moveTo(w * 0.58f, h * 0.26f)
            lineTo(w * 0.84f, h * 0.5f)
            lineTo(w * 0.58f, h * 0.74f)
        }
        drawPath(head, color = tint, style = stroke)
    }
}
