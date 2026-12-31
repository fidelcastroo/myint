package com.myintplus.ui.mobile.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myintplus.R
import com.myintplus.extension.toast
import com.myintplus.handler.AppIconManager
import com.myintplus.handler.LauncherIconPreset

@Composable
fun AppIconGallerySection(
    selectedIcon: LauncherIconPreset,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val selectedBadge = stringResource(R.string.selected_badge)
    val accent = MaterialTheme.colorScheme.primary

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.summary_app_icon_section),
            fontSize = 12.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp),
        )

        LauncherIconPreset.entries.chunked(5).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEach { preset ->
                    val isSelected = preset == selectedIcon
                    val itemDesc = if (isSelected) "${preset.title}, $selectedBadge" else preset.title
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 76.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSelected) accent.copy(alpha = 0.14f) else Color.Transparent
                            )
                            .border(
                                width = if (isSelected) 1.5.dp else 0.7.dp,
                                color = if (isSelected) accent else Color.White.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable(role = Role.RadioButton) {
                                if (preset != selectedIcon) {
                                    AppIconManager.selectIcon(context, preset)
                                    context.toast(context.getString(R.string.app_icon_changed_toast, preset.title))
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 8.dp)
                            .semantics { contentDescription = itemDesc }
                            .testTag("launcher_icon_${preset.id}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(46.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            LauncherIconPreviewGlyph(
                                preset = preset,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                        .border(1.2.dp, Color.Black, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_fab_check),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(10.dp),
                                    )
                                }
                            }
                        }
                        Text(
                            text = preset.title,
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LauncherIconPreviewGlyph(
    preset: LauncherIconPreset,
    modifier: Modifier = Modifier,
) {
    val isHolidayActive = rememberIsNewYearSeasonActive()
    val shape = if (preset.isCircular) CircleShape else RoundedCornerShape(12.dp)
    val borderBrush = if (preset.accentBorder != null) {
        Brush.linearGradient(
            colors = listOf(
                preset.accentBorder,
                preset.accentBorderEnd ?: preset.accentBorder,
            )
        )
    } else null

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        val hatSize = maxWidth * 0.66f
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
            .background(
                brush = Brush.linearGradient(preset.bgColors),
                shape = shape,
            )
            .then(
                if (borderBrush != null) {
                    Modifier.border(width = 1.6.dp, brush = borderBrush, shape = shape)
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            if (preset.hasCarbonFacets) {
                val facet = Path().apply {
                    moveTo(0f, h * 0.36f)
                    lineTo(w * 0.64f, 0f)
                    lineTo(w, h * 0.34f)
                    lineTo(w * 0.38f, h)
                    close()
                }
                drawPath(facet, color = Color.White.copy(alpha = 0.06f))
            }

            if (preset.hasWaves) {
                val wave = Path().apply {
                    moveTo(0f, h * 0.72f)
                    cubicTo(w * 0.32f, h * 0.56f, w * 0.68f, h * 0.86f, w, h * 0.64f)
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                drawPath(wave, color = Color(0xFF0284C7).copy(alpha = 0.42f))
                val waveStroke = Path().apply {
                    moveTo(0f, h * 0.72f)
                    cubicTo(w * 0.32f, h * 0.56f, w * 0.68f, h * 0.86f, w, h * 0.64f)
                }
                drawPath(waveStroke, color = Color(0xAA7DD3FC), style = Stroke(width = w * 0.03f))
            }

            if (preset.hasBottomNeonGlow) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x9938BDF8), Color(0x331D4ED8), Color.Transparent),
                        center = Offset(w * 0.5f, h * 0.96f),
                        radius = w * 0.62f,
                    ),
                    radius = w * 0.62f,
                    center = Offset(w * 0.5f, h * 0.96f),
                )
            }

            if (preset.hasCrystalGloss) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x66FFFFFF), Color.Transparent),
                        center = Offset(w * 0.30f, h * 0.25f),
                        radius = w * 0.46f,
                    ),
                    radius = w * 0.46f,
                    center = Offset(w * 0.30f, h * 0.25f),
                )
            }

            // Crisp rounded lowercase 'm' path
            val strokeW = w * 0.135f
            val mPath = Path().apply {
                moveTo(w * 0.255f, h * 0.655f)
                lineTo(w * 0.255f, h * 0.455f)
                cubicTo(w * 0.255f, h * 0.345f, w * 0.475f, h * 0.345f, w * 0.475f, h * 0.460f)
                lineTo(w * 0.475f, h * 0.655f)
                moveTo(w * 0.475f, h * 0.460f)
                cubicTo(w * 0.475f, h * 0.345f, w * 0.695f, h * 0.345f, w * 0.695f, h * 0.460f)
                lineTo(w * 0.695f, h * 0.655f)
            }
            drawPath(
                path = mPath,
                color = preset.fgColor,
                style = Stroke(
                    width = strokeW,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )

            // Signature top-right turquoise dot
            drawCircle(
                color = preset.dotColor,
                radius = w * 0.082f,
                center = Offset(w * 0.775f, h * 0.255f),
            )
        }
        }
        if (isHolidayActive) {
            SantaHatOverlay(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(hatSize)
                    .offset(x = hatSize * 0.22f, y = -hatSize * 0.36f),
            )
        }
    }
}

@Composable
fun UiThemeGallerySection(
    selectedTheme: AppThemePreset,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val themeStyle = LocalMyintThemeStyle.current
    val selectedBadge = stringResource(R.string.selected_badge)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.summary_ui_theme_section),
            fontSize = 12.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp),
        )

        // Default AMOLED black theme option
        val isDefaultSelected = selectedTheme == AppThemePreset.AMOLED_DEFAULT
        val defaultTitle = stringResource(R.string.theme_default_black_title)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.RadioButton) {
                    ThemeEngine.selectTheme(AppThemePreset.AMOLED_DEFAULT)
                }
                .semantics {
                    contentDescription = if (isDefaultSelected) "$defaultTitle, $selectedBadge" else defaultTitle
                }
                .testTag("ui_theme_${AppThemePreset.AMOLED_DEFAULT.id}"),
            shape = RoundedCornerShape(14.dp),
            color = if (isDefaultSelected) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(
                width = if (isDefaultSelected) 1.8.dp else 0.8.dp,
                color = if (isDefaultSelected) accent else themeStyle.cardBorder,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.Black)
                        .border(1.dp, IosBlue.copy(alpha = 0.6f), RoundedCornerShape(9.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(IosBlue),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = defaultTitle,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                    Text(
                        text = stringResource(R.string.theme_default_black_subtitle),
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isDefaultSelected) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(accent)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_fab_check),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = selectedBadge,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }

        // 2x5 visual theme grid
        AppThemePreset.visualThemes.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                pair.forEach { preset ->
                    val isSelected = selectedTheme == preset
                    val style = ThemeEngine.styleFor(preset)
                    val desc = if (isSelected) "${preset.title}, $selectedBadge" else preset.title
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(role = Role.RadioButton) {
                                ThemeEngine.selectTheme(preset)
                            }
                            .semantics { contentDescription = desc }
                            .testTag("ui_theme_${preset.id}"),
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                        border = BorderStroke(
                            width = if (isSelected) 2.dp else 0.9.dp,
                            color = if (isSelected) accent else style.cardBorder.copy(alpha = 0.65f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                ThemeMiniPreview(
                                    preset = preset,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(0.72f),
                                )
                                if (isSelected) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(accent)
                                            .border(1.2.dp, Color.Black, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_fab_check),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(13.dp),
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = preset.title,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(style.primary),
                                )
                            }
                        }
                    }
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
