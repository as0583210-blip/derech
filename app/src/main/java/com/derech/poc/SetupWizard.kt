package com.derech.poc

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * אשף ההגדרות: כל מה שצריך כדי שהאפליקציה תפעל תמיד ותחזור לבד אחרי הנעה.
 * כשחסר משהו, האשף פותח בעצמו את המסך הנכון, אחד אחרי השני, ובועה מעליו אומרת מה ללחוץ.
 * כשחוזרים לאפליקציה, הוא ממשיך לבד לשלב הבא.
 */
enum class SetupStep(val title: String, val why: String, val bubble: String?) {
    LOCATION(
        "מיקום", "כדי לדעת מתי יוצאים מהעיר.",
        null, // חלון של המערכת, בלי בועה
    ),
    BACKGROUND_LOCATION(
        "מיקום כל הזמן", "כדי שהמיקום יפעל גם כשהאפליקציה לא פתוחה על המסך.",
        null,
    ),
    OVERLAY(
        "הצגה מעל אפליקציות", "כדי שהשאלה תופיע מעל Waze.",
        null, // עוד אין הרשאה לבועה
    ),
    NOTIFICATIONS(
        "הצגת התראות", "ההתראה הקבועה של האפליקציה היא מה שמשאיר אותה פועלת ברקע.",
        null,
    ),
    BATTERY(
        "ללא הגבלת סוללה", "כדי שהמערכת לא תעצור את האפליקציה כדי לחסוך.",
        "אשר: לאפשר לתפילת הדרך לפעול ברקע בלי הגבלה",
    ),
    AUTOSTART(
        "חזרה אוטומטית (גישה להתראות)", "המערכת מפעילה את האפליקציה מחדש אחרי כל הנעה, וגם אם נסגרה. ההתראות עצמן לא נקראות.",
        "הדלק את המתג \"הענקת גישה להתראות\" ואז חזור (חץ אחורה)",
    ),
    /** כמו "תמלול קולי עברי", שעולה לבד באותה מערכת: שירות נגישות שהמערכת מחברת מחדש. */
    A11Y(
        "חזרה אוטומטית (נגישות)", "דרך נוספת שבה המערכת מפעילה את האפליקציה מחדש. השירות לא קורא את המסך ולא מבצע שום פעולה.",
        "נגישות ← \"תפילת הדרך: חזרה אוטומטית\" ← הדלק ← אשר. ואז חזור (חץ אחורה)",
    ),
    BACKGROUND(
        "פעילות ברקע", "המערכת חוסמת את האפליקציה כשהיא ברקע.",
        "סוללה ← \"ללא הגבלה\", ואז חזור (חץ אחורה)",
    ),
    /** "תוכנת שינה" של FYT. אי אפשר לקרוא את הסימון, ולכן המשתמש מאשר, והאפליקציה בודקת בכיבוי הבא. */
    SLEEP(
        "לא לסגור בכיבוי הרכב", "בהגדרות של מערכת הרכב: ${SleepGuard.PATH}.",
        null, // הבועה מוצגת ב-SleepGuard.openSleepSettings
    );

    /** שורת ההסבר, לפי המצב הנוכחי. */
    fun detail(c: Context): String = if (this == SLEEP) SleepGuard.describe(c) else why

    /** האם השלב רלוונטי במכשיר הזה. */
    fun applies(c: Context): Boolean = when (this) {
        NOTIFICATIONS -> Build.VERSION.SDK_INT >= 33
        BACKGROUND -> isBackgroundRestricted(c) // מוצג רק כשהמערכת באמת חוסמת
        SLEEP -> SleepGuard.isFyt(c) // רק במערכות FYT
        else -> true
    }

    fun done(c: Context): Boolean = when (this) {
        LOCATION -> Permissions.hasLocation(c)
        BACKGROUND_LOCATION -> Permissions.hasBackgroundLocation(c)
        OVERLAY -> Permissions.canOverlay(c)
        NOTIFICATIONS -> Permissions.hasPostNotifications(c)
        BATTERY -> Permissions.isBatteryExempt(c)
        AUTOSTART -> Permissions.hasAutoStart(c)
        A11Y -> Permissions.hasA11y(c)
        BACKGROUND -> !isBackgroundRestricted(c)
        SLEEP -> SleepGuard.done(c)
    }

    companion object {
        fun missing(c: Context): List<SetupStep> = entries.filter { it.applies(c) && !it.done(c) }

        private fun isBackgroundRestricted(c: Context): Boolean = try {
            (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isBackgroundRestricted
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * מסך האשף. autoRun: לפתוח לבד את השלבים החסרים, אחד אחרי השני (כל שלב פעם אחת בכל הרצה).
 * resumeTick משתנה בכל חזרה לאפליקציה, ואז ממשיכים לשלב הבא.
 */
@Composable
fun SetupScreen(resumeTick: Int, autoRun: Boolean, onFinished: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(autoRun) }
    val tried = remember { mutableSetOf<SetupStep>() }
    var showGrayHelp by remember { mutableStateOf(false) }
    // "תוכנת שינה": resumeTick כשנפתחו ההגדרות של הרכב. כשחוזרים, שואלים אם סימן
    var sleepOpenedAt by remember { mutableIntStateOf(-1) }
    val askSleep = sleepOpenedAt >= 0 && resumeTick > sleepOpenedAt

    val multiLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val singleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

    fun launch(step: SetupStep) {
        AppLog.log("הגדרות", "האשף פותח: ${step.title}")
        when (step) {
            SetupStep.LOCATION -> multiLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
            SetupStep.BACKGROUND_LOCATION -> singleLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            SetupStep.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) singleLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            SetupStep.OVERLAY -> Permissions.openSettings(context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
            SetupStep.BATTERY -> Permissions.openSettings(context, Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true)
            SetupStep.AUTOSTART -> Permissions.openAutoStartSettings(context)
            SetupStep.A11Y -> AutoStartA11y.openSettings(context)
            SetupStep.BACKGROUND -> Permissions.openSettings(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
            SetupStep.SLEEP -> {
                sleepOpenedAt = resumeTick
                SleepGuard.openSleepSettings(context)
            }
        }
        step.bubble?.let { BubbleOverlay.showToast(context, it, 12_000) }
    }

    val missing = remember(resumeTick, tick) { SetupStep.missing(context) }

    // מעבר אוטומטי: אחרי כל חזרה לאפליקציה, השלב החסר הבא שעוד לא נוסה
    LaunchedEffect(resumeTick, tick, running, sleepOpenedAt) {
        if (!running || sleepOpenedAt >= 0) return@LaunchedEffect // מחכים לתשובה על "תוכנת שינה"
        delay(900)
        val next = SetupStep.missing(context).firstOrNull { it !in tried }
        if (next == null) {
            running = false
            val left = SetupStep.missing(context)
            AppLog.log("הגדרות", if (left.isEmpty()) "האשף הסתיים: הכול מוגדר" else "האשף הסתיים. חסר: " + left.joinToString { it.title })
        } else {
            tried += next
            launch(next)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("הגדרה כדי שהאפליקציה תפעל תמיד", fontSize = 30.sp, fontWeight = FontWeight.Bold)
        val road = LocalRoad.current
        if (missing.isEmpty()) {
            // הכול מוגדר: שלט ירוק, כמו במסך הראשי
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(road.signGreen)
                    .padding(7.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(3.dp, road.onSign, RoundedCornerShape(14.dp))
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("✔ הכול מוגדר", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = road.onSign)
                    Text(
                        if (SleepGuard.isFyt(context) && SleepGuard.verdict(context) == SleepVerdict.VERIFIED) {
                            "כיבוי הרכב לא סוגר את האפליקציה (נבדק), והיא ממשיכה לפעול כשמניעים. " +
                                "בהנעה יישמע צליל קצר ותופיע הודעה \"תפילת הדרך פועלת\"."
                        } else if (SleepGuard.isFyt(context)) {
                            "בכיבוי הרכב הבא האפליקציה תבדוק לבד שהיא נשארת פועלת. " +
                                "בהנעה יישמע צליל קצר ותופיע הודעה \"תפילת הדרך פועלת\"."
                        } else {
                            "אם מערכת הרכב תסגור את האפליקציה (למשל בכיבוי הרכב), היא תחזור לבד אחרי ההנעה. " +
                                "בהנעה יישמע צליל קצר ותופיע הודעה \"תפילת הדרך פועלת\"."
                        },
                        fontSize = 20.sp,
                        color = road.onSign,
                    )
                    OutlinedButton(
                        onClick = onFinished,
                        border = BorderStroke(2.dp, road.onSign),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = road.onSign),
                    ) { Text("סיום", fontSize = 20.sp) }
                }
            }
        } else {
            Text(
                if (running) "האשף פותח כל מסך בתורו. בכל מסך עשה מה שכתוב בבועה, וחזור (חץ אחורה)."
                else "לחץ \"המשך\" כדי לסדר את מה שחסר, או \"סדר\" ליד שלב מסוים.",
                fontSize = 20.sp,
            )
        }

        // השלבים, לפי הסדר שבו האשף פותח אותם
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, road.line, RoundedCornerShape(16.dp))
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            SetupStep.entries.filter { it.applies(context) }.forEachIndexed { k, step ->
                if (k > 0) HorizontalDivider(color = road.line)
                val ok = step !in missing
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(if (ok) road.lampOn else road.lampWarn))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(step.title, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                        Text(step.detail(context), fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (step == SetupStep.SLEEP) {
                        // אי אפשר לבדוק את הסימון: פותחים את ההגדרות של הרכב, והמשתמש מאשר
                        val verdict = SleepGuard.verdict(context)
                        if (verdict == SleepVerdict.VERIFIED) {
                            Text("פעיל", fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            OutlinedButton(onClick = { running = false; launch(step) }) { Text("פתח", fontSize = 18.sp) }
                            if (verdict == SleepVerdict.USER_SAID) {
                                Text("סומן", fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                Button(onClick = { SleepGuard.userConfirmed(context); tick++ }) { Text("סימנתי", fontSize = 18.sp) }
                            }
                        }
                    } else if (ok) Text("פעיל", fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else Button(onClick = { running = false; launch(step) }) { Text("סדר", fontSize = 18.sp) }
                }
            }
        }

        if (missing.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { tried.clear(); running = true; tick++ }) { Text("המשך", fontSize = 20.sp) }
                OutlinedButton(onClick = onFinished) { Text("אחר כך", fontSize = 18.sp) }
            }
        }

        if (SetupStep.AUTOSTART in missing || SetupStep.A11Y in missing) {
            OutlinedButton(onClick = { showGrayHelp = !showGrayHelp }) { Text("המתג של \"חזרה אוטומטית\" אפור או חסום?", fontSize = 18.sp) }
            if (showGrayHelp) {
                Text(
                    "בחלק מהמערכות המתג חסום לאפליקציה שהותקנה מדיסק און קי. כדי לשחרר:\n" +
                        "1. לחץ \"פרטי האפליקציה\" כאן למטה.\n" +
                        "2. במסך שנפתח, לחץ על שלוש הנקודות בפינה העליונה.\n" +
                        "3. בחר באפשרות של \"הגדרות מוגבלות\" ואשר.\n" +
                        "4. חזור לכאן ולחץ \"סדר\" ליד \"חזרה אוטומטית\".",
                    fontSize = 18.sp,
                )
                OutlinedButton(onClick = {
                    Permissions.openSettings(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
                }) { Text("פרטי האפליקציה", fontSize = 18.sp) }
            }
        }

        if (SetupStep.SLEEP in missing) {
            Text(
                "הקוד של \"הגדרות יצרן\": ${SleepGuard.FACTORY_CODE}. אם הוא לא מתאים, הקוד מופיע בחוברת של מערכת הרכב, או אצל מי שהתקין אותה. " +
                    "אחרי הסימון, האפליקציה תבדוק לבד בכיבוי הרכב הבא שהיא נשארת פועלת.",
                fontSize = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // חזרה מההגדרות של הרכב: האם סימן? (אי אפשר לבדוק את זה מתוך האפליקציה)
    if (askSleep) {
        fun answer(marked: Boolean) {
            if (marked) SleepGuard.userConfirmed(context)
            else AppLog.log("שינה", "המשתמש עוד לא סימן ב\"תוכנת שינה\"")
            sleepOpenedAt = -1
            tick++
        }
        AlertDialog(
            onDismissRequest = { answer(false) },
            title = { Text("סימנת את \"תפילת הדרך\"?", fontSize = 24.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "בהגדרות יצרן ← \"תוכנת שינה\": האם יש ✓ ליד \"תפילת הדרך\"?\n" +
                        "האפליקציה תבדוק לבד בכיבוי הרכב הבא.",
                    fontSize = 19.sp,
                )
            },
            confirmButton = { Button(onClick = { answer(true) }) { Text("כן, סימנתי", fontSize = 19.sp) } },
            dismissButton = { OutlinedButton(onClick = { answer(false) }) { Text("עוד לא", fontSize = 18.sp) } },
        )
    }
}
