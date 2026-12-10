package com.derech.poc

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.derech.poc.logic.Sun
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Calendar

/**
 * העיצוב של האפליקציה: "הכביש".
 * בלילה: אספלט כהה עם צהוב של סימון נתיבים. ביום: בטון בהיר.
 * כרטיס "היום" עשוי כמו שלט דרכים בישראל (ירוק עם מסגרת לבנה, כחול של שלטי שירות),
 * ואותם צבעים בשני המצבים, כמו שלט אמיתי.
 */

/** מצב התצוגה שנבחר: 0 = אוטומטי לפי זריחה ושקיעה, 1 = כהה, 2 = בהיר. משותף לאפליקציה ולבועה. */
object ThemeState {
    val mode = MutableStateFlow(0)
}

/** האם עכשיו יום (השמש מעל האופק במיקום האחרון; בלי מיקום: 6:00–17:59). */
fun isDayNow(): Boolean {
    val gps = StatusStore.gps.value
    return if (gps.lat != 0.0 || gps.lon != 0.0) {
        Sun.isDaytime(gps.lat, gps.lon, System.currentTimeMillis())
    } else {
        Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 6..17
    }
}

/** האם להציג במצב כהה, לפי מצב התצוגה. */
fun darkFor(mode: Int): Boolean = when (mode) {
    1 -> true
    2 -> false
    else -> !isDayNow()
}

/** צבעים שאין להם מקום בערכת הצבעים של Material: שלטים, נורות מצב, פס אזהרה. */
@Immutable
data class RoadColors(
    val signGreen: Color,
    val signBlue: Color,
    val signAmber: Color,
    val signGray: Color,
    val onSign: Color,
    val onSignAmber: Color,
    /** נורה דולקת (תקין), נורה כתומה (צריך תשומת לב), נורה כבויה. */
    val lampOn: Color,
    val lampWarn: Color,
    val lampOff: Color,
    val warnContainer: Color,
    val onWarnContainer: Color,
    /** קו מפריד בין שורות. */
    val line: Color,
)

object Road {
    val SignGreen = Color(0xFF006B45)   // ירוק של שלטי כיוון בין-עירוניים
    val SignBlue = Color(0xFF1B4E9B)    // כחול של שלטי שירות
    val SignAmber = Color(0xFFF0B23A)   // צהוב של סימון נתיבים
    val SignGray = Color(0xFF4E5862)
    val Asphalt = Color(0xFF161C22)
    val AsphaltRaised = Color(0xFF1F272F)
    val AsphaltLine = Color(0xFF2E3943)
    val Concrete = Color(0xFFEDF0F2)
    val ConcreteRaised = Color(0xFFFFFFFF)
    val ConcreteLine = Color(0xFFD3D9DE)
    val InkDark = Color(0xFFE9EDF0)
    val InkLight = Color(0xFF1A2530)
}

private val DarkRoad = RoadColors(
    signGreen = Road.SignGreen, signBlue = Road.SignBlue, signAmber = Road.SignAmber, signGray = Road.SignGray,
    onSign = Color.White, onSignAmber = Color(0xFF221800),
    lampOn = Color(0xFF34B373), lampWarn = Road.SignAmber, lampOff = Color(0xFF6B7782),
    warnContainer = Color(0xFF3A2C0E), onWarnContainer = Color(0xFFF7DDA6),
    line = Road.AsphaltLine,
)

private val LightRoad = RoadColors(
    signGreen = Road.SignGreen, signBlue = Road.SignBlue, signAmber = Road.SignAmber, signGray = Road.SignGray,
    onSign = Color.White, onSignAmber = Color(0xFF221800),
    lampOn = Color(0xFF1E8A55), lampWarn = Color(0xFFC98A0C), lampOff = Color(0xFF8E99A3),
    warnContainer = Color(0xFFFFEFCC), onWarnContainer = Color(0xFF4F3500),
    line = Road.ConcreteLine,
)

private val DarkScheme = darkColorScheme(
    primary = Road.SignAmber,
    onPrimary = Color(0xFF221800),
    secondary = Color(0xFF9FB3C6),
    onSecondary = Road.Asphalt,
    secondaryContainer = Color(0xFF2B3640),
    onSecondaryContainer = Road.InkDark,
    background = Road.Asphalt,
    onBackground = Road.InkDark,
    surface = Road.Asphalt,
    onSurface = Road.InkDark,
    surfaceVariant = Road.AsphaltRaised,
    onSurfaceVariant = Color(0xFF9DAAB6),
    outline = Color(0xFF52606C),
    outlineVariant = Road.AsphaltLine,
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF7A4E00),        // צהוב כהה, כדי שטקסט וכפתורים יהיו קריאים על רקע בהיר
    onPrimary = Color.White,
    secondary = Color(0xFF3E5468),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE3E8),
    onSecondaryContainer = Road.InkLight,
    background = Road.Concrete,
    onBackground = Road.InkLight,
    surface = Road.Concrete,
    onSurface = Road.InkLight,
    surfaceVariant = Road.ConcreteRaised,
    onSurfaceVariant = Color(0xFF53606C),
    outline = Color(0xFF9AA5AF),
    outlineVariant = Road.ConcreteLine,
)

/** Rubik: גופן עם עברית (כולל ניקוד), מעוגל וקריא. רישיון OFL. */
val Rubik = FontFamily(
    Font(R.font.rubik_regular, FontWeight.Normal),
    Font(R.font.rubik_medium, FontWeight.Medium),
    Font(R.font.rubik_bold, FontWeight.Bold),
)

private val RubikTypography: Typography = Typography().let { b ->
    Typography(
        displayLarge = b.displayLarge.copy(fontFamily = Rubik),
        displayMedium = b.displayMedium.copy(fontFamily = Rubik),
        displaySmall = b.displaySmall.copy(fontFamily = Rubik),
        headlineLarge = b.headlineLarge.copy(fontFamily = Rubik),
        headlineMedium = b.headlineMedium.copy(fontFamily = Rubik),
        headlineSmall = b.headlineSmall.copy(fontFamily = Rubik),
        titleLarge = b.titleLarge.copy(fontFamily = Rubik),
        titleMedium = b.titleMedium.copy(fontFamily = Rubik),
        titleSmall = b.titleSmall.copy(fontFamily = Rubik),
        bodyLarge = b.bodyLarge.copy(fontFamily = Rubik),
        bodyMedium = b.bodyMedium.copy(fontFamily = Rubik),
        bodySmall = b.bodySmall.copy(fontFamily = Rubik),
        labelLarge = b.labelLarge.copy(fontFamily = Rubik),
        labelMedium = b.labelMedium.copy(fontFamily = Rubik),
        labelSmall = b.labelSmall.copy(fontFamily = Rubik),
    )
}

val LocalRoad = staticCompositionLocalOf { DarkRoad }

@Composable
fun DerechTheme(dark: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalRoad provides if (dark) DarkRoad else LightRoad) {
        MaterialTheme(
            colorScheme = if (dark) DarkScheme else LightScheme,
            typography = RubikTypography,
            content = content,
        )
    }
}
