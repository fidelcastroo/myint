package com.myintplus.ui.mobile.main.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myintplus.R
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.TimeZone

internal val DAILY_TIPS: List<String> = listOf(
    "Wi-Fi bağlıyken sunucuya bağlanma nadir durumlarda farklı IP olarak algılayıp yasaklanma ihtimalin vardır. Herkese açık sunucular bundan etkilenmez.",
    "hız düşüklüğü bazen uygulamanın önbelleği dolmasından da kaynaklanabilir en az haftada bir önbelleği temizlemek hem telefonunu hem uygulamayı diri tutar",
    "Sunucun kimliğin gibidir, başkasıyla paylaşma. paylaşırsan başkası kullanıp yasaklanmana neden olabilir",
    "Akşam yoğunluğunda hızın düşmesi normaldir",
    "Telefonun pil optimizasyonunu bu uygulama için kapat, yoksa sistem arka planda kapatabilir.",
    "Bağlı görünüp internet yoksa sunucu süresi dolmuş olabilir.",
    "Bildirimler geç geliyorsa uygulama arka planda kısıtlanmış olabilir.",
    "Medya indirme takılıyorsa hız testi yapıp sunucuyu kıyasla.",
)

private val DailyTipBgStart = Color(0xFF18140C)
private val DailyTipBgEnd = Color(0xFF14120B)
private val DailyTipBorder = Color(0xFF3B3117)
private val DailyTipAmber = Color(0xFFFBBF24)
private val DailyTipBody = Color(0xFFE7DFCB)

internal fun localCalendarDayIndex(calendar: Calendar = Calendar.getInstance()): Int {
    val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH),
        )
    }
    val epochDay = utcCal.timeInMillis / 86_400_000L
    val size = DAILY_TIPS.size
    return (((epochDay % size) + size) % size).toInt()
}

private fun millisUntilNextLocalMidnight(nowMillis: Long = System.currentTimeMillis()): Long {
    val nextMidnight = Calendar.getInstance().apply {
        timeInMillis = nowMillis
        add(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 50)
    }
    return (nextMidnight.timeInMillis - nowMillis).coerceAtLeast(1_000L)
}

@Composable
internal fun DailyTipCard(
    modifier: Modifier = Modifier,
) {
    var tipIndex by remember { mutableIntStateOf(localCalendarDayIndex()) }

    LaunchedEffect(tipIndex) {
        delay(millisUntilNextLocalMidnight())
        tipIndex = localCalendarDayIndex()
    }

    val tipText = DAILY_TIPS[tipIndex]

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("daily_tip_card"),
        shape = RoundedCornerShape(16.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, DailyTipBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(DailyTipBgStart, DailyTipBgEnd)
                    )
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(DailyTipAmber.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                LightbulbIcon(
                    color = DailyTipAmber,
                    modifier = Modifier.size(18.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.daily_tip_title),
                    color = DailyTipAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                )
                Text(
                    text = tipText,
                    color = DailyTipBody,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun LightbulbIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.105f, cap = StrokeCap.Round)

        // Bulb dome
        drawCircle(
            color = color,
            radius = w * 0.27f,
            center = Offset(w * 0.5f, h * 0.36f),
            style = stroke,
        )
        // Base lines
        drawLine(
            color = color,
            start = Offset(w * 0.37f, h * 0.72f),
            end = Offset(w * 0.63f, h * 0.72f),
            strokeWidth = w * 0.105f,
            cap = StrokeCap.Round,
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.41f, h * 0.81f),
            size = Size(w * 0.18f, h * 0.08f),
            cornerRadius = CornerRadius(w * 0.04f, w * 0.04f),
        )
    }
}
