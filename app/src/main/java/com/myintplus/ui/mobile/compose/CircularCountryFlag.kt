package com.myintplus.ui.mobile.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myintplus.util.CountryCatalog
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight vector/Canvas circular country flag component.
 * Renders crisp flags without emoji font breakage or APK bloat.
 */
@Composable
fun CircularCountryFlag(
    countryCode: String?,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    borderColor: Color = Color.White.copy(alpha = 0.14f),
) {
    val code = CountryCatalog.normalizeCode(countryCode) ?: return
    val desc = CountryCatalog.turkishName(code).ifBlank { code }
    val supportedCanvas = code in CANVAS_SUPPORTED_CODES
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .border(width = 0.8.dp, color = borderColor, shape = CircleShape)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        if (supportedCanvas) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawFlagCanvas(code)
            }
        } else {
            val palette = fallbackPaletteForCode(code)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.first),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = code,
                    color = palette.second,
                    fontSize = (size.value * 0.34f).sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.4.sp,
                )
            }
        }
    }
}

private val CANVAS_SUPPORTED_CODES = setOf(
    "TR", "DE", "NL", "FR", "IT", "BE", "RO", "IE", "AT", "HU", "BG", "LU", "EE", "LT", "LV",
    "PL", "UA", "RU", "ES", "PT", "SE", "FI", "NO", "DK", "IS", "CH", "GR", "CZ", "SK", "SI",
    "HR", "RS", "AZ", "GE", "AE", "SA", "EG", "JP", "KR", "CN", "SG", "IN", "ID", "TH", "VN",
    "US", "GB", "CA", "BR", "AR", "CO", "PE", "CL", "MX", "AU", "NZ", "IL", "KZ", "UZ", "CY",
    "BY", "MD", "AL", "BA", "MK", "ME", "QA", "KW", "BH", "OM", "JO", "IQ", "IR", "PK", "BD",
    "ZA", "NG", "MA", "TN", "DZ", "KE", "GH", "PH", "MY", "TW", "HK",
)

private fun fallbackPaletteForCode(code: String): Pair<Color, Color> {
    val palettes = listOf(
        Color(0xFF1D4ED8) to Color.White,
        Color(0xFF0F766E) to Color.White,
        Color(0xFF7C3AED) to Color.White,
        Color(0xFFB91C1C) to Color.White,
        Color(0xFF0369A1) to Color.White,
        Color(0xFF4338CA) to Color.White,
        Color(0xFF15803D) to Color.White,
        Color(0xFFC2410C) to Color.White,
    )
    val idx = (code[0].code * 31 + code[1].code).mod(palettes.size)
    return palettes[idx]
}

private fun DrawScope.drawFlagCanvas(code: String) {
    val w = size.width
    val h = size.height
    when (code) {
        "TR" -> {
            drawRect(Color(0xFFE30A17))
            drawCircle(color = Color.White, radius = h * 0.25f, center = Offset(w * 0.42f, h * 0.5f))
            drawCircle(color = Color(0xFFE30A17), radius = h * 0.20f, center = Offset(w * 0.475f, h * 0.5f))
            drawStar(Color.White, Offset(w * 0.65f, h * 0.5f), h * 0.12f, h * 0.048f, -18f)
        }
        "DE" -> drawHStripes(Color(0xFF0D0D0F), Color(0xFFDD0000), Color(0xFFFFCE00))
        "NL" -> drawHStripes(Color(0xFFAE1C28), Color.White, Color(0xFF21468B))
        "LU" -> drawHStripes(Color(0xFFED2939), Color.White, Color(0xFF00A1DE))
        "RU" -> drawHStripes(Color.White, Color(0xFF0039A6), Color(0xFFD52B1E))
        "AT" -> drawHStripes(Color(0xFFED2939), Color.White, Color(0xFFED2939))
        "HU" -> drawHStripes(Color(0xFFCD2A3E), Color.White, Color(0xFF436F4D))
        "BG" -> drawHStripes(Color.White, Color(0xFF00966E), Color(0xFFD62612))
        "EE" -> drawHStripes(Color(0xFF0072CE), Color(0xFF111111), Color.White)
        "LT" -> drawHStripes(Color(0xFFFDB913), Color(0xFF006A44), Color(0xFFC1272D))
        "LV" -> {
            drawRect(Color(0xFF9E3039))
            drawRect(Color.White, Offset(0f, h * 0.40f), Size(w, h * 0.20f))
        }
        "ES" -> {
            drawRect(Color(0xFFAA151B))
            drawRect(Color(0xFFF1BF00), Offset(0f, h * 0.25f), Size(w, h * 0.50f))
        }
        "UA" -> {
            drawRect(Color(0xFF005BBB), Offset.Zero, Size(w, h * 0.5f))
            drawRect(Color(0xFFFFD500), Offset(0f, h * 0.5f), Size(w, h * 0.5f))
        }
        "PL" -> {
            drawRect(Color.White, Offset.Zero, Size(w, h * 0.5f))
            drawRect(Color(0xFFDC143C), Offset(0f, h * 0.5f), Size(w, h * 0.5f))
        }
        "ID" -> {
            drawRect(Color(0xFFCE1126), Offset.Zero, Size(w, h * 0.5f))
            drawRect(Color.White, Offset(0f, h * 0.5f), Size(w, h * 0.5f))
        }
        "FR" -> drawVStripes(Color(0xFF002395), Color.White, Color(0xFFED2939))
        "IT" -> drawVStripes(Color(0xFF009246), Color.White, Color(0xFFCE2B37))
        "BE" -> drawVStripes(Color(0xFF111111), Color(0xFFFAE042), Color(0xFFED2939))
        "RO" -> drawVStripes(Color(0xFF002B7F), Color(0xFFFCD116), Color(0xFFCE1126))
        "IE" -> drawVStripes(Color(0xFF169B62), Color.White, Color(0xFFFF883E))
        "NG" -> drawVStripes(Color(0xFF008751), Color.White, Color(0xFF008751))
        "PE" -> drawVStripes(Color(0xFFD91023), Color.White, Color(0xFFD91023))
        "CH" -> {
            drawRect(Color(0xFFD52B1E))
            drawRect(Color.White, Offset(w * 0.40f, h * 0.20f), Size(w * 0.20f, h * 0.60f))
            drawRect(Color.White, Offset(w * 0.20f, h * 0.40f), Size(w * 0.60f, h * 0.20f))
        }
        "JP" -> {
            drawRect(Color.White)
            drawCircle(Color(0xFFBC002D), radius = h * 0.28f, center = Offset(w * 0.5f, h * 0.5f))
        }
        "BD" -> {
            drawRect(Color(0xFF006A4E))
            drawCircle(Color(0xFFF42A41), radius = h * 0.27f, center = Offset(w * 0.45f, h * 0.5f))
        }
        "SE" -> {
            drawRect(Color(0xFF006AA7))
            drawRect(Color(0xFFFECC00), Offset(w * 0.30f, 0f), Size(w * 0.16f, h))
            drawRect(Color(0xFFFECC00), Offset(0f, h * 0.42f), Size(w, h * 0.16f))
        }
        "FI" -> {
            drawRect(Color.White)
            drawRect(Color(0xFF003580), Offset(w * 0.30f, 0f), Size(w * 0.18f, h))
            drawRect(Color(0xFF003580), Offset(0f, h * 0.41f), Size(w, h * 0.18f))
        }
        "DK" -> {
            drawRect(Color(0xFFC60C30))
            drawRect(Color.White, Offset(w * 0.30f, 0f), Size(w * 0.14f, h))
            drawRect(Color.White, Offset(0f, h * 0.43f), Size(w, h * 0.14f))
        }
        "NO" -> {
            drawRect(Color(0xFFBA0C2F))
            drawRect(Color.White, Offset(w * 0.27f, 0f), Size(w * 0.20f, h))
            drawRect(Color.White, Offset(0f, h * 0.40f), Size(w, h * 0.20f))
            drawRect(Color(0xFF00205B), Offset(w * 0.32f, 0f), Size(w * 0.10f, h))
            drawRect(Color(0xFF00205B), Offset(0f, h * 0.45f), Size(w, h * 0.10f))
        }
        "IS" -> {
            drawRect(Color(0xFF02529C))
            drawRect(Color.White, Offset(w * 0.27f, 0f), Size(w * 0.20f, h))
            drawRect(Color.White, Offset(0f, h * 0.40f), Size(w, h * 0.20f))
            drawRect(Color(0xFFDC1E35), Offset(w * 0.32f, 0f), Size(w * 0.10f, h))
            drawRect(Color(0xFFDC1E35), Offset(0f, h * 0.45f), Size(w, h * 0.10f))
        }
        "GB" -> {
            drawRect(Color(0xFF012169))
            drawLine(Color.White, Offset(0f, 0f), Offset(w, h), strokeWidth = h * 0.20f)
            drawLine(Color.White, Offset(w, 0f), Offset(0f, h), strokeWidth = h * 0.20f)
            drawLine(Color(0xFFC8102E), Offset(0f, 0f), Offset(w, h), strokeWidth = h * 0.10f)
            drawLine(Color(0xFFC8102E), Offset(w, 0f), Offset(0f, h), strokeWidth = h * 0.10f)
            drawRect(Color.White, Offset(w * 0.36f, 0f), Size(w * 0.28f, h))
            drawRect(Color.White, Offset(0f, h * 0.36f), Size(w, h * 0.28f))
            drawRect(Color(0xFFC8102E), Offset(w * 0.42f, 0f), Size(w * 0.16f, h))
            drawRect(Color(0xFFC8102E), Offset(0f, h * 0.42f), Size(w, h * 0.16f))
        }
        "US" -> {
            val stripeH = h / 13f
            for (i in 0 until 13) {
                drawRect(
                    color = if (i % 2 == 0) Color(0xFFB22234) else Color.White,
                    topLeft = Offset(0f, i * stripeH),
                    size = Size(w, stripeH + 1f),
                )
            }
            drawRect(Color(0xFF3C3B6E), Offset.Zero, Size(w * 0.50f, stripeH * 7f))
            for (r in 0..2) {
                for (c in 0..2) {
                    drawCircle(
                        color = Color.White,
                        radius = h * 0.028f,
                        center = Offset(w * (0.12f + c * 0.13f), h * (0.12f + r * 0.14f)),
                    )
                }
            }
        }
        "CA" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFFF0000), Offset.Zero, Size(w * 0.26f, h))
            drawRect(Color(0xFFFF0000), Offset(w * 0.74f, 0f), Size(w * 0.26f, h))
            drawCircle(Color(0xFFFF0000), radius = h * 0.18f, center = Offset(w * 0.5f, h * 0.5f))
            drawRect(Color(0xFFFF0000), Offset(w * 0.47f, h * 0.5f), Size(w * 0.06f, h * 0.28f))
        }
        "AZ" -> {
            drawHStripes(Color(0xFF00B5E2), Color(0xFFEF3340), Color(0xFF509E2F))
            drawCircle(Color.White, h * 0.12f, Offset(w * 0.48f, h * 0.5f))
            drawCircle(Color(0xFFEF3340), h * 0.10f, Offset(w * 0.51f, h * 0.5f))
            drawStar(Color.White, Offset(w * 0.59f, h * 0.5f), h * 0.06f, h * 0.025f, 0f)
        }
        "AE" -> {
            drawHStripes(Color(0xFF00732F), Color.White, Color(0xFF111111))
            drawRect(Color(0xFFFF0000), Offset.Zero, Size(w * 0.28f, h))
        }
        "SG" -> {
            drawRect(Color(0xFFED2939), Offset.Zero, Size(w, h * 0.5f))
            drawRect(Color.White, Offset(0f, h * 0.5f), Size(w, h * 0.5f))
            drawCircle(Color.White, h * 0.16f, Offset(w * 0.34f, h * 0.26f))
            drawCircle(Color(0xFFED2939), h * 0.135f, Offset(w * 0.39f, h * 0.26f))
        }
        "GR" -> {
            val stripeH = h / 9f
            for (i in 0 until 9) {
                drawRect(
                    color = if (i % 2 == 0) Color(0xFF0D5EAF) else Color.White,
                    topLeft = Offset(0f, i * stripeH),
                    size = Size(w, stripeH + 1f),
                )
            }
            drawRect(Color(0xFF0D5EAF), Offset.Zero, Size(w * 0.44f, stripeH * 5f))
            drawRect(Color.White, Offset(w * 0.17f, 0f), Size(w * 0.10f, stripeH * 5f))
            drawRect(Color.White, Offset(0f, stripeH * 2f), Size(w * 0.44f, stripeH))
        }
        "CZ" -> {
            drawRect(Color.White, Offset.Zero, Size(w, h * 0.5f))
            drawRect(Color(0xFFD7141A), Offset(0f, h * 0.5f), Size(w, h * 0.5f))
            val tri = Path().apply {
                moveTo(0f, 0f)
                lineTo(w * 0.52f, h * 0.5f)
                lineTo(0f, h)
                close()
            }
            drawPath(tri, Color(0xFF11457E))
        }
        "BR" -> {
            drawRect(Color(0xFF009C3B))
            val diamond = Path().apply {
                moveTo(w * 0.5f, h * 0.16f)
                lineTo(w * 0.86f, h * 0.5f)
                lineTo(w * 0.5f, h * 0.84f)
                lineTo(w * 0.14f, h * 0.5f)
                close()
            }
            drawPath(diamond, Color(0xFFFFDF00))
            drawCircle(Color(0xFF002776), h * 0.19f, Offset(w * 0.5f, h * 0.5f))
        }
        "IN" -> {
            drawHStripes(Color(0xFFFF9933), Color.White, Color(0xFF138808))
            drawCircle(Color(0xFF000080), h * 0.11f, Offset(w * 0.5f, h * 0.5f))
            drawCircle(Color.White, h * 0.085f, Offset(w * 0.5f, h * 0.5f))
        }
        "CN" -> {
            drawRect(Color(0xFFDE2910))
            drawStar(Color(0xFFFFDE00), Offset(w * 0.30f, h * 0.34f), h * 0.16f, h * 0.065f, -90f)
        }
        "VN" -> {
            drawRect(Color(0xFFDA251D))
            drawStar(Color(0xFFFFFF00), Offset(w * 0.5f, h * 0.5f), h * 0.24f, h * 0.095f, -90f)
        }
        "PT" -> {
            drawRect(Color(0xFF006600), Offset.Zero, Size(w * 0.40f, h))
            drawRect(Color(0xFFFF0000), Offset(w * 0.40f, 0f), Size(w * 0.60f, h))
            drawCircle(Color(0xFFFFCC00), h * 0.16f, Offset(w * 0.40f, h * 0.5f))
        }
        "KR" -> {
            drawRect(Color.White)
            drawArc(
                color = Color(0xFFCD2E3A),
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = Offset(w * 0.28f, h * 0.28f),
                size = Size(w * 0.44f, h * 0.44f),
            )
            drawArc(
                color = Color(0xFF0047A0),
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = Offset(w * 0.28f, h * 0.28f),
                size = Size(w * 0.44f, h * 0.44f),
            )
        }
        "AR" -> {
            drawHStripes(Color(0xFF74ACDF), Color.White, Color(0xFF74ACDF))
            drawCircle(Color(0xFFF6B40E), h * 0.10f, Offset(w * 0.5f, h * 0.5f))
        }
        "CO" -> {
            drawRect(Color(0xFFFCD116), Offset.Zero, Size(w, h * 0.50f))
            drawRect(Color(0xFF003893), Offset(0f, h * 0.50f), Size(w, h * 0.25f))
            drawRect(Color(0xFFCE1126), Offset(0f, h * 0.75f), Size(w, h * 0.25f))
        }
        "MX" -> {
            drawVStripes(Color(0xFF006847), Color.White, Color(0xFFCE1126))
            drawCircle(Color(0xFF8B5A2B), h * 0.08f, Offset(w * 0.5f, h * 0.5f))
        }
        "GE" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFFF0000), Offset(w * 0.42f, 0f), Size(w * 0.16f, h))
            drawRect(Color(0xFFFF0000), Offset(0f, h * 0.42f), Size(w, h * 0.16f))
        }
        "SA" -> {
            drawRect(Color(0xFF006C35))
            drawRect(Color.White, Offset(w * 0.22f, h * 0.44f), Size(w * 0.56f, h * 0.09f))
        }
        "EG" -> {
            drawHStripes(Color(0xFFCE1126), Color.White, Color(0xFF111111))
            drawCircle(Color(0xFFC09300), h * 0.07f, Offset(w * 0.5f, h * 0.5f))
        }
        "IL" -> {
            drawRect(Color.White)
            drawRect(Color(0xFF0038B8), Offset(0f, h * 0.16f), Size(w, h * 0.12f))
            drawRect(Color(0xFF0038B8), Offset(0f, h * 0.72f), Size(w, h * 0.12f))
            drawCircle(Color(0xFF0038B8), h * 0.12f, Offset(w * 0.5f, h * 0.5f))
            drawCircle(Color.White, h * 0.09f, Offset(w * 0.5f, h * 0.5f))
        }
        "TH" -> {
            drawRect(Color(0xFFA51931))
            drawRect(Color.White, Offset(0f, h * 0.18f), Size(w, h * 0.64f))
            drawRect(Color(0xFF2D2A4A), Offset(0f, h * 0.34f), Size(w, h * 0.32f))
        }
        "CY" -> {
            drawRect(Color.White)
            drawCircle(Color(0xFFD57800), h * 0.17f, Offset(w * 0.5f, h * 0.46f))
            drawRect(Color(0xFF4E5B31), Offset(w * 0.28f, h * 0.70f), Size(w * 0.44f, h * 0.07f))
        }
        "KZ" -> {
            drawRect(Color(0xFF00AFCA))
            drawCircle(Color(0xFFFEC50C), h * 0.18f, Offset(w * 0.5f, h * 0.5f))
        }
        "UZ" -> {
            drawHStripes(Color(0xFF1EB53A), Color.White, Color(0xFF0099B5))
            drawHStripes(Color(0xFF0099B5), Color.White, Color(0xFF1EB53A))
        }
        "PK" -> {
            drawRect(Color.White, Offset.Zero, Size(w * 0.28f, h))
            drawRect(Color(0xFF01411C), Offset(w * 0.28f, 0f), Size(w * 0.72f, h))
            drawCircle(Color.White, h * 0.18f, Offset(w * 0.60f, h * 0.5f))
            drawCircle(Color(0xFF01411C), h * 0.145f, Offset(w * 0.65f, h * 0.46f))
        }
        "IR" -> drawHStripes(Color(0xFF239F40), Color.White, Color(0xFFDA0000))
        "IQ" -> drawHStripes(Color(0xFFCE1126), Color.White, Color(0xFF111111))
        "HK" -> {
            drawRect(Color(0xFFDE2910))
            drawStar(Color.White, Offset(w * 0.5f, h * 0.5f), h * 0.20f, h * 0.09f, -90f)
        }
        "TW" -> {
            drawRect(Color(0xFFFE0000))
            drawRect(Color(0xFF000095), Offset.Zero, Size(w * 0.5f, h * 0.5f))
            drawStar(Color.White, Offset(w * 0.26f, h * 0.26f), h * 0.12f, h * 0.06f, 0f)
        }
        "AU", "NZ" -> {
            drawRect(Color(0xFF00247D))
            drawRect(Color.White, Offset(0f, h * 0.20f), Size(w * 0.48f, h * 0.12f))
            drawRect(Color.White, Offset(w * 0.20f, 0f), Size(w * 0.12f, h * 0.50f))
            drawRect(Color(0xFFCF142B), Offset(0f, h * 0.23f), Size(w * 0.48f, h * 0.06f))
            drawRect(Color(0xFFCF142B), Offset(w * 0.23f, 0f), Size(w * 0.06f, h * 0.50f))
            drawStar(Color.White, Offset(w * 0.72f, h * 0.34f), h * 0.08f, h * 0.035f, -90f)
            drawStar(Color.White, Offset(w * 0.70f, h * 0.70f), h * 0.09f, h * 0.04f, -90f)
        }
        "ZA" -> {
            drawRect(Color(0xFFE03C31), Offset.Zero, Size(w, h * 0.38f))
            drawRect(Color.White, Offset(0f, h * 0.38f), Size(w, h * 0.24f))
            drawRect(Color(0xFF001489), Offset(0f, h * 0.62f), Size(w, h * 0.38f))
            drawRect(Color(0xFF007749), Offset(0f, h * 0.42f), Size(w, h * 0.16f))
        }
        "SK" -> drawHStripes(Color.White, Color(0xFF0B4EA2), Color(0xFFEE1C25))
        "SI" -> drawHStripes(Color.White, Color(0xFF005DA4), Color(0xFFED1C24))
        "HR" -> drawHStripes(Color(0xFFFF0000), Color.White, Color(0xFF171796))
        "RS" -> drawHStripes(Color(0xFFC6363C), Color(0xFF0C4076), Color.White)
        "CL" -> {
            drawRect(Color.White, Offset.Zero, Size(w, h * 0.5f))
            drawRect(Color(0xFFD52B1E), Offset(0f, h * 0.5f), Size(w, h * 0.5f))
            drawRect(Color(0xFF0039A6), Offset.Zero, Size(w * 0.46f, h * 0.5f))
            drawStar(Color.White, Offset(w * 0.24f, h * 0.25f), h * 0.10f, h * 0.042f, -90f)
        }
        "AL" -> {
            drawRect(Color(0xFFE41E20))
            drawCircle(Color(0xFF111111), h * 0.18f, Offset(w * 0.5f, h * 0.5f))
        }
        "BA" -> {
            drawRect(Color(0xFF002395))
            val tri = Path().apply {
                moveTo(w * 0.28f, 0f)
                lineTo(w * 0.80f, 0f)
                lineTo(w * 0.80f, h)
                close()
            }
            drawPath(tri, Color(0xFFFECB00))
        }
        "MK" -> {
            drawRect(Color(0xFFD20000))
            drawCircle(Color(0xFFFFE600), h * 0.18f, Offset(w * 0.5f, h * 0.5f))
        }
        "ME" -> drawRect(Color(0xFFC40308))
        "BY" -> {
            drawRect(Color(0xFFD22730), Offset.Zero, Size(w, h * 0.66f))
            drawRect(Color(0xFF00AF66), Offset(0f, h * 0.66f), Size(w, h * 0.34f))
        }
        "MD" -> drawVStripes(Color(0xFF0046AE), Color(0xFFFFD200), Color(0xFFCC092F))
        "QA" -> {
            drawRect(Color.White, Offset.Zero, Size(w * 0.32f, h))
            drawRect(Color(0xFF8A1538), Offset(w * 0.32f, 0f), Size(w * 0.68f, h))
        }
        "KW" -> {
            drawHStripes(Color(0xFF007A3D), Color.White, Color(0xFFCE1126))
            drawRect(Color(0xFF111111), Offset.Zero, Size(w * 0.24f, h))
        }
        "BH" -> {
            drawRect(Color.White, Offset.Zero, Size(w * 0.30f, h))
            drawRect(Color(0xFFCE1126), Offset(w * 0.30f, 0f), Size(w * 0.70f, h))
        }
        "OM" -> {
            drawHStripes(Color.White, Color(0xFFDB161B), Color(0xFF008000))
            drawRect(Color(0xFFDB161B), Offset.Zero, Size(w * 0.28f, h))
        }
        "JO" -> {
            drawHStripes(Color(0xFF111111), Color.White, Color(0xFF007A3D))
            val tri = Path().apply {
                moveTo(0f, 0f)
                lineTo(w * 0.48f, h * 0.5f)
                lineTo(0f, h)
                close()
            }
            drawPath(tri, Color(0xFFCE1126))
        }
        "MA" -> {
            drawRect(Color(0xFFC1272D))
            drawStar(Color(0xFF006233), Offset(w * 0.5f, h * 0.5f), h * 0.20f, h * 0.09f, -90f)
        }
        "TN" -> {
            drawRect(Color(0xFFE70013))
            drawCircle(Color.White, h * 0.24f, Offset(w * 0.5f, h * 0.5f))
            drawCircle(Color(0xFFE70013), h * 0.14f, Offset(w * 0.50f, h * 0.5f))
            drawCircle(Color.White, h * 0.115f, Offset(w * 0.535f, h * 0.5f))
        }
        "DZ" -> {
            drawRect(Color(0xFF006233), Offset.Zero, Size(w * 0.5f, h))
            drawRect(Color.White, Offset(w * 0.5f, 0f), Size(w * 0.5f, h))
            drawCircle(Color(0xFFD21034), h * 0.20f, Offset(w * 0.5f, h * 0.5f))
            drawCircle(Color.White, h * 0.155f, Offset(w * 0.55f, h * 0.5f))
        }
        "KE" -> drawHStripes(Color(0xFF111111), Color(0xFFBB0000), Color(0xFF006600))
        "GH" -> {
            drawHStripes(Color(0xFFCE1126), Color(0xFFFCD116), Color(0xFF006B3F))
            drawStar(Color(0xFF111111), Offset(w * 0.5f, h * 0.5f), h * 0.10f, h * 0.042f, -90f)
        }
        "PH" -> {
            drawRect(Color(0xFF0038A8), Offset.Zero, Size(w, h * 0.5f))
            drawRect(Color(0xFFCE1126), Offset(0f, h * 0.5f), Size(w, h * 0.5f))
            val tri = Path().apply {
                moveTo(0f, 0f)
                lineTo(w * 0.45f, h * 0.5f)
                lineTo(0f, h)
                close()
            }
            drawPath(tri, Color.White)
        }
        "MY" -> {
            val stripeH = h / 14f
            for (i in 0 until 14) {
                drawRect(
                    color = if (i % 2 == 0) Color(0xFFCC0001) else Color.White,
                    topLeft = Offset(0f, i * stripeH),
                    size = Size(w, stripeH + 1f),
                )
            }
            drawRect(Color(0xFF010066), Offset.Zero, Size(w * 0.52f, h * 0.55f))
            drawCircle(Color(0xFFFFCC00), h * 0.14f, Offset(w * 0.25f, h * 0.27f))
        }
        else -> drawRect(Color(0xFF334155))
    }
}

private fun DrawScope.drawHStripes(top: Color, mid: Color, bottom: Color) {
    val h3 = size.height / 3f
    drawRect(top, Offset.Zero, Size(size.width, h3 + 1f))
    drawRect(mid, Offset(0f, h3), Size(size.width, h3 + 1f))
    drawRect(bottom, Offset(0f, h3 * 2f), Size(size.width, h3 + 1f))
}

private fun DrawScope.drawVStripes(left: Color, mid: Color, right: Color) {
    val w3 = size.width / 3f
    drawRect(left, Offset.Zero, Size(w3 + 1f, size.height))
    drawRect(mid, Offset(w3, 0f), Size(w3 + 1f, size.height))
    drawRect(right, Offset(w3 * 2f, 0f), Size(w3 + 1f, size.height))
}

private fun DrawScope.drawStar(
    color: Color,
    center: Offset,
    outerR: Float,
    innerR: Float,
    startAngleDeg: Float,
) {
    val path = Path()
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) outerR else innerR
        val angle = (startAngleDeg + i * 36f) * PI / 180.0
        val x = center.x + (r * cos(angle)).toFloat()
        val y = center.y + (r * sin(angle)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color)
}
