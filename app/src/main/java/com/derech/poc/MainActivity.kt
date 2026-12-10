package com.derech.poc

import android.Manifest
import android.content.ActivityNotFoundException
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.derech.poc.logic.AlertMode
import com.derech.poc.logic.HebrewCalendar
import com.derech.poc.logic.ZmanAlerts
import com.derech.poc.logic.ZmanDue
import com.derech.poc.logic.ZmanKind
import com.derech.poc.logic.ZmanSettings
import com.derech.poc.logic.Zmanim
import com.derech.poc.logic.Phase
import com.derech.poc.logic.PrayerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.derech.poc.logic.Gpx
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // חסרה הגדרה: האשף נפתח לבד ומוביל לכל מסך בתורו. פעם אחת בכל עלייה של האפליקציה.
        val startSetup = savedInstanceState == null && !setupShown && SetupStep.missing(this).isNotEmpty()
        if (startSetup) setupShown = true
        ThemeState.mode.value = Prefs.settings(this).bubbleTheme
        setContent {
            // מצב תצוגה: כהה או בהיר (באוטומטי: לפי זריחה ושקיעה, נבדק כל דקה)
            val mode by ThemeState.mode.collectAsState()
            var minute by remember { mutableIntStateOf(0) }
            LaunchedEffect(Unit) {
                while (true) {
                    delay(60_000)
                    minute++
                }
            }
            val dark = remember(mode, minute, resumeTick) { darkFor(mode) }
            // מימין לשמאל תמיד, גם אם שפת המערכת ברכב היא אנגלית
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                DerechTheme(dark) {
                    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        MainScreen(resumeTick, startSetup)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++ // מרענן את מצב ההרשאות כשחוזרים ממסך ההגדרות
        if (Permissions.hasLocation(this)) TripService.start(this)
    }

    companion object {
        /** האשף כבר נפתח לבד מאז שהאפליקציה עלתה (כדי לא לפתוח אותו שוב ושוב). */
        private var setupShown = false
    }
}

/** פותח את מסך המתג של "גישה להתראות", ובועה מעליו שאומרת מה להדליק. */
private fun openAutoStart(context: android.content.Context) {
    AppLog.log("הרשאות", "פותח את מסך \"גישה להתראות\" (חזרה אוטומטית אחרי הנעה)")
    Permissions.openAutoStartSettings(context)
    BubbleOverlay.showToast(context, "הדלק את המתג \"הענקת גישה להתראות\", ואז חזור לאפליקציה", 10_000)
}

private enum class Screen { HOME, SETTINGS, TESTS, SETUP }

/** נסיעה מוקלטת, לרשימה במסך הבדיקות. */
private class TripInfo(val file: File, val title: String, val details: String)

private fun readTripInfo(f: File): TripInfo {
    val when_ = SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(f.lastModified()))
    return try {
        val t = Gpx.parse(f.readText())
        val start = t.points.firstOrNull()?.sample?.timeMs
        val title = (if (f.name.startsWith("imported")) "קובץ שנוסף · " else "") +
            (start?.let { SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(it)) } ?: when_)
        val asked = t.points.any { p -> p.notes.any { it.kind == "EXIT" } }
        TripInfo(
            f, title,
            "${t.durationMs / 60_000} דק' · %.1f ק\"מ".format(t.lengthKm) + if (asked) " · נשאלה השאלה" else "",
        )
    } catch (e: Exception) {
        TripInfo(f, when_, "לא ניתן לקרוא את הקובץ")
    }
}

private val hhmm = SimpleDateFormat("HH:mm", Locale.US)
private val ddmmHhmm = SimpleDateFormat("dd/MM HH:mm", Locale.US)

private fun prayerText(p: PrayerState, now: Long, mode: Int): String = when (p.phase) {
    Phase.READY -> when (AlertMode.of(mode)) {
        AlertMode.AUDIO_ONLY -> "התזכורת תישמע ביציאה מהעיר"
        AlertMode.VISUAL_ONLY -> "התזכורת תופיע ביציאה מהעיר"
        else -> "השאלה תופיע ביציאה מהעיר"
    }
    Phase.ASKING -> if (AlertMode.of(mode) == AlertMode.VISUAL_ONLY) "התזכורת על המסך עכשיו" else "שואל עכשיו"
    Phase.PLAYING -> "משמיע את תפילת הדרך"
    Phase.CONFIRM_STOP -> "ההשמעה נעצרה. שואל אם לתזכר שוב"
    Phase.SNOOZED -> "נדחתה. תזכורת בעוד ${((p.snoozeUntilMs - now).coerceAtLeast(0) / 60_000) + 1} דקות לכל היותר"
    Phase.DONE -> when {
        p.said -> "נאמרה היום ב-${hhmm.format(Date(p.doneAtMs))}"
        p.reminded -> "הוזכרה בקול היום ב-${hhmm.format(Date(p.doneAtMs))}"
        else -> "לא תהיה תזכורת נוספת היום"
    }
}

/**
 * השלט של "היום": סמל, צבע רקע וצבע טקסט, כמו שלטי הדרכים.
 * ירוק: נאמרה. כחול (שלט שירות): מחכה ליציאה, או שואל עכשיו. צהוב: נדחתה. אפור: לא תהיה תזכורת.
 */
private fun signStyle(p: PrayerState, r: RoadColors): Triple<String, Color, Color> = when (p.phase) {
    Phase.DONE -> when {
        p.said -> Triple("✔", r.signGreen, r.onSign)
        // תזכורת קולית בלבד: הוזכרה, אבל האפליקציה לא יודעת אם נאמרה
        p.reminded -> Triple("♪", r.signBlue, r.onSign)
        else -> Triple("–", r.signGray, r.onSign)
    }
    Phase.SNOOZED -> Triple("…", r.signAmber, r.onSignAmber)
    Phase.ASKING, Phase.PLAYING, Phase.CONFIRM_STOP -> Triple("!", r.signBlue, r.onSign)
    Phase.READY -> Triple("↑", r.signBlue, r.onSign)
}

/** קובץ שאפשר להחליף מהדיסק און קי. */
private class UserFile(val name: String, val label: String, val audio: Boolean, val optional: Boolean)

/** הקבצים שאפשר להחליף. ההקלטה והטקסט של הנוסח לפי הנוסח שנבחר. */
private fun userFiles(n: Nusach, zmanim: Boolean) = baseFiles(n) +
    if (zmanim) ZmanKind.entries.map { UserFile(it.file, "התראת זמן: ${it.title}", audio = true, optional = true) } else emptyList()

private fun baseFiles(n: Nusach) = listOf(
    UserFile(TripService.QUESTION_FILE, "שאלה", audio = true, optional = false),
    UserFile(TripService.REMINDER_FILE, "תזכורת קולית (לתזכורת קולית בלבד)", audio = true, optional = true),
    UserFile(n.audioFile, "נוסח תפילת הדרך (${n.label})", audio = true, optional = false),
    UserFile(n.textFile, "טקסט הנוסח (${n.label}), להצגה על המסך", audio = false, optional = true),
    UserFile(Nusach.EXTRA_TEXT_FILE, "טקסט הפסוקים הנוספים, להצגה על המסך", audio = false, optional = true),
    UserFile(TripService.EXTRA_FILE, "פסוקים נוספים", audio = true, optional = true),
    UserFile(UserFiles.CITIES_FILE, "גבולות יישובים", audio = false, optional = true),
)

@Composable
fun MainScreen(resumeTick: Int, startSetup: Boolean = false) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf(if (startSetup) Screen.SETUP else Screen.HOME) }
    var setupAuto by remember { mutableStateOf(startSetup) }
    val missingSetup = remember(resumeTick, screen) { SetupStep.missing(context) }
    BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }

    var localTick by remember { mutableIntStateOf(0) }
    var filesTick by remember { mutableIntStateOf(0) }
    val perms = remember(resumeTick, localTick) { PermissionSnapshot.read(context) }
    val multiLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { localTick++ }
    val singleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { localTick++ }

    val prayer by StatusStore.prayer.collectAsState()
    val trip by StatusStore.trip.collectAsState()
    val gps by StatusStore.gps.collectAsState()
    val running by StatusStore.serviceRunning.collectAsState()
    val autoConnected by StatusStore.autoStartConnected.collectAsState()
    val a11yConnected by StatusStore.a11yConnected.collectAsState()
    val a11yEnabled = remember(resumeTick, localTick) { Permissions.hasA11y(context) }
    val logLines by AppLog.lines.collectAsState()
    val update by Updater.state.collectAsState()
    var titleTaps by remember { mutableIntStateOf(0) }
    var testsUnlocked by remember { mutableStateOf(false) }

    val player = remember { AudioPlayer(context) }
    val hasQuestion = remember(resumeTick, filesTick) { player.hasFile(TripService.QUESTION_FILE) }
    val hasExtra = remember(resumeTick, filesTick) { player.hasFile(TripService.EXTRA_FILE) }
    val hasReminder = remember(resumeTick, filesTick) { player.hasFile(TripService.REMINDER_FILE) }
    val cityCount = remember(filesTick) { CityStore.get(context)?.size ?: 0 }
    val startHistory = remember(resumeTick, running) { Prefs.startHistory(context) }

    var settings by remember { mutableStateOf(Prefs.settings(context)) }
    val nusach = Nusach.of(settings.nusach)
    val hasNusach = remember(resumeTick, filesTick, nusach) { player.hasFile(nusach.audioFile) }
    val alertMode = AlertMode.of(settings.alertMode)
    fun update(s: com.derech.poc.logic.Settings) {
        settings = s
        Prefs.saveSettings(context, s)
        ThemeState.mode.value = s.bubbleTheme
    }

    // בחירת קובץ מהדיסק און קי
    var pickTarget by remember { mutableStateOf<String?>(null) }
    var fileMessage by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val name = pickTarget
        if (uri != null && name != null) {
            fileMessage = UserFiles.import(context, uri, name)
            filesTick++
        }
    }
    fun pick(file: UserFile) {
        pickTarget = file.name
        try {
            picker.launch(if (file.audio) arrayOf("audio/*") else arrayOf("*/*"))
        } catch (e: ActivityNotFoundException) {
            fileMessage = "אין במערכת מסך לבחירת קבצים"
            AppLog.log("קבצים", "אין מסך לבחירת קבצים במערכת")
        }
    }

    // נסיעות מוקלטות וייצוא
    val scope = rememberCoroutineScope()
    var tripsTick by remember { mutableIntStateOf(0) }
    var trips by remember { mutableStateOf<List<TripInfo>?>(null) }
    var exportMessage by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf(false) }
    LaunchedEffect(screen, tripsTick, trip.inTrip) {
        if (screen == Screen.TESTS) {
            trips = withContext(Dispatchers.IO) { TripRecorder.list(context).take(20).map { readTripInfo(it) } }
        }
    }
    fun exportTo(tree: android.net.Uri) {
        exporting = true
        exportMessage = "מעתיק..."
        scope.launch {
            val msg = withContext(Dispatchers.IO) { TripExport.exportToTree(context, tree) }
            exporting = false
            exportMessage = msg ?: "ההעתקה נכשלה. אם הדיסק און קי מחובר, לחץ \"בחר דיסק און קי\" ובחר אותו שוב"
        }
    }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            TripExport.rememberTree(context, uri)
            exportTo(uri)
        }
    }
    fun pickTree() {
        try {
            treePicker.launch(null)
        } catch (e: ActivityNotFoundException) {
            exportMessage = "אין במערכת מסך לבחירת תיקייה. אפשר לשמור בתיקיית ההורדות"
            AppLog.log("ייצוא", "אין מסך לבחירת תיקייה במערכת")
        }
    }
    val gpxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            exportMessage = TripExport.importGpx(context, uri)
            tripsTick++
        }
    }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }

    val gpsOk = gps.hasFix && now - gps.receivedAtMs < 10_000
    // "תוכנת שינה" של FYT: האם כיבוי הרכב סוגר את האפליקציה (נבדק לבד בכל כיבוי)
    val sleepFyt = remember { SleepGuard.isFyt(context) }
    val sleepVerdict = remember(resumeTick, localTick, now / 60_000) { SleepGuard.verdict(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (screen) {
            // ================= מסך ראשי =================
            Screen.HOME -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        // בגרסת ההפצה מסך "בדיקות ולוג" מוסתר. 7 לחיצות על הכותרת פותחות אותו (לאבחון)
                        Text(
                            "תפילת הדרך", fontSize = 30.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() }, indication = null,
                            ) { if (++titleTaps >= 7) testsUnlocked = true },
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("גרסה ${App.VERSION}", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(enabled = !update.checking, onClick = { Updater.check(context) }) {
                                Text("בדוק עדכון", fontSize = 15.sp)
                            }
                        }
                        if (update.message.isNotEmpty() && update.readyCode == 0) {
                            Text(update.message, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (BuildConfig.DEBUG || testsUnlocked) {
                        TextButton(onClick = { screen = Screen.TESTS }) { Text("בדיקות ולוג", fontSize = 18.sp) }
                    }
                    FilledTonalButton(onClick = { screen = Screen.SETTINGS }) { Text("הגדרות", fontSize = 18.sp) }
                }

                val tripLine = if (trip.inTrip) {
                    "בנסיעה, %.1f ק\"מ מנקודת המוצא".format(trip.distanceKm) + (trip.originCity?.let { ". יצאת מ$it" } ?: "")
                } else "לא בנסיעה"
                val warnings = buildList {
                    // בתזכורת קולית או על המסך בלבד התפילה לא מושמעת, ולכן ההקלטות שלה לא נחוצות
                    if (alertMode == AlertMode.FULL && !hasNusach) add("חסרה הקלטת הנוסח (${nusach.label})")
                    if (alertMode == AlertMode.FULL && !hasQuestion) add("חסרה הקלטת השאלה")
                    if (alertMode == AlertMode.AUDIO_ONLY && !hasReminder && !hasQuestion) add("חסרה הקלטת התזכורת")
                    if (!settings.enabled) add("התזכורת כבויה")
                }

                // השלט, ומה שצריך לתקן
                val main: @Composable () -> Unit = {
                    TodaySign(
                        prayer, now, tripLine, alertMode,
                        // למי שיוצא שוב לדרך באותו יום (למשל אחרי שהתכוון ללון בעיר)
                        onAskAgain = if (prayer.phase == Phase.DONE) {
                            { TripService.start(context, action = TripService.ACTION_ASK_AGAIN) }
                        } else null,
                    )
                    if (update.readyCode > 0) {
                        Banner(
                            "עדכון זמין: ${update.readyName.ifBlank { "גרסה חדשה" }}",
                            update.message.ifBlank { "האפליקציה תיסגר לרגע ותעלה מחדש בגרסה החדשה. עדיף כשהרכב עומד." },
                            "התקן",
                        ) { Updater.install(context) }
                    }
                    if (missingSetup.isNotEmpty()) {
                        Banner(
                            "האפליקציה עלולה להיסגר ולא לחזור לבד",
                            "חסר: " + missingSetup.joinToString(", ") { it.title },
                            "סדר עכשיו",
                        ) { setupAuto = true; screen = Screen.SETUP }
                    }
                    if (warnings.isNotEmpty()) {
                        Banner(warnings.joinToString(", "), null, "לתיקון") { screen = Screen.SETTINGS }
                    }
                    if (settings.zman.enabled) TodayZmanim(settings.zman, now)
                }

                // נורות מצב והיסטוריית עליות
                val side: @Composable () -> Unit = {
                    Panel {
                        Lamp(if (running) LampState.ON else LampState.WARN, if (running) "פועל ברקע" else "השירות לא פועל")
                        // המצב האמיתי: לא רק שהמתג דולק, אלא שהמערכת באמת מחוברת
                        if (sleepFyt) {
                            Lamp(
                                when (sleepVerdict) {
                                    SleepVerdict.VERIFIED -> LampState.ON
                                    SleepVerdict.USER_SAID -> LampState.OFF
                                    else -> LampState.WARN
                                },
                                when (sleepVerdict) {
                                    SleepVerdict.VERIFIED -> "נשארת פועלת בכיבוי הרכב"
                                    SleepVerdict.USER_SAID -> "סומנה ב\"תוכנת שינה\". תיבדק בכיבוי הבא"
                                    SleepVerdict.FAILED -> "נסגרה בכיבוי הרכב. צריך לסמן ב\"תוכנת שינה\""
                                    SleepVerdict.UNKNOWN -> "לא מסומנת ב\"תוכנת שינה\" של הרכב"
                                },
                            )
                        }
                        // כשכיבוי הרכב כבר לא סוגר את האפליקציה (נבדק), החזרה האוטומטית היא רק גיבוי: נורה אפורה ולא כתומה
                        val autoBackupOnly = sleepFyt && sleepVerdict == SleepVerdict.VERIFIED
                        // חזרה אוטומטית: נגישות או גישה להתראות. המצב האמיתי: לא רק שהמתג דולק, אלא שהמערכת באמת מחוברת
                        val anyConnected = (a11yEnabled && a11yConnected) || (perms.autoStart && autoConnected)
                        Lamp(
                            when {
                                anyConnected -> LampState.ON
                                autoBackupOnly -> LampState.OFF
                                else -> LampState.WARN
                            },
                            when {
                                a11yEnabled && a11yConnected -> "עולה לבד אחרי הנעה (נגישות)"
                                perms.autoStart && autoConnected -> "עולה לבד אחרי הנעה (גישה להתראות)"
                                !a11yEnabled && !perms.autoStart -> "לא עולה לבד אחרי הנעה (חזרה אוטומטית כבויה)"
                                else -> "חזרה אוטומטית: מופעלת, אבל המערכת לא מחוברת"
                            },
                        )
                        Lamp(if (gpsOk) LampState.ON else LampState.WARN, if (gpsOk) "קליטת GPS" else "אין קליטת GPS")
                        Lamp(
                            LampState.OFF,
                            if (cityCount > 0 && settings.useCityBoundaries) "יציאה לפי גבולות היישוב" else "יציאה לפי מרחק",
                        )
                        if (trip.simulating) Lamp(LampState.WARN, "סימולציה פעילה")
                    }
                    // האם האפליקציה עלתה לבד, או שפתחו אותה ידנית
                    if (startHistory.isNotEmpty()) {
                        Section("עליות אחרונות") {
                            val road = LocalRoad.current
                            startHistory.take(6).forEachIndexed { k, (ms, reason) ->
                                if (k > 0) HorizontalDivider(color = road.line)
                                val manual = reason == Prefs.MANUAL_START
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Text(
                                        if (manual) "✋" else "✔", fontSize = 20.sp, fontWeight = FontWeight.Bold,
                                        color = if (manual) road.lampWarn else road.lampOn,
                                    )
                                    Column {
                                        Text(ddmmHhmm.format(Date(ms)), fontSize = 18.sp, fontWeight = FontWeight.Medium)
                                        Text(
                                            if (manual) "לא פעלה, ופתחו אותה ידנית" else "עלתה לבד: $reason",
                                            fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // מסך רחב (מערכת הרכב, לרוחב): שתי עמודות. צר: אחד מתחת לשני
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    if (maxWidth >= 840.dp) {
                        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            Column(modifier = Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(16.dp)) { main() }
                            Column(modifier = Modifier.weight(0.42f), verticalArrangement = Arrangement.spacedBy(16.dp)) { side() }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            main()
                            side()
                        }
                    }
                }
            }

            // ================= הגדרות =================
            // ================= אשף ההגדרות =================
            Screen.SETUP -> {
                Header("הגדרות מערכת") { setupAuto = false; screen = Screen.HOME }
                SetupScreen(resumeTick, setupAuto) { setupAuto = false; screen = Screen.HOME }
            }

            Screen.SETTINGS -> {
                Header("הגדרות") { screen = Screen.HOME }

                Section("תזכורת") {
                    SwitchRow("תזכורת לתפילת הדרך", settings.enabled) { update(settings.copy(enabled = it)) }
                    Choice(
                        "סוג התזכורת",
                        listOf("שאלה והשמעת התפילה", "תזכורת קולית בלבד", "תזכורת על המסך בלבד"),
                        alertMode,
                    ) { update(settings.copy(alertMode = it)) }
                    when (alertMode) {
                        AlertMode.AUDIO_ONLY -> {
                            Hint(
                                "ביציאה מהעיר: צליל והקלטה קצרה, פעם אחת. בלי בועה על המסך ובלי השמעת התפילה: אומרים לבד. " +
                                    "אין תזכורת חוזרת, כי האפליקציה לא יכולה לדעת אם נאמרה. המוזיקה מונמכת רק בזמן ההקלטה.",
                            )
                            if (!hasReminder) {
                                Hint(
                                    "אין עדיין הקלטת תזכורת (reminder.mp3), ולכן מושמעת הקלטת השאלה. " +
                                        "אפשר להוסיף אותה בחלק \"קבצים\", למשל: \"יצאת מהעיר. זה הזמן לומר תפילת הדרך\".",
                                )
                            }
                            ButtonRow {
                                OutlinedButton(onClick = {
                                    player.chime()
                                    scope.launch {
                                        delay(600)
                                        player.play(
                                            TripService.reminderFile(player), duck = true,
                                            speedPct = settings.speechSpeedPct, volumePct = settings.playbackVolumePct,
                                        ) {}
                                    }
                                }) { Text("השמע את התזכורת (דוגמה)") }
                            }
                        }
                        AlertMode.VISUAL_ONLY -> {
                            Hint(
                                "ביציאה מהעיר: בועה על המסך, בלי שום צליל ובלי השמעה (גם המוזיקה לא מונמכת). " +
                                    "\"אמרתי\" = נאמרה היום. \"אחר כך\", או אם לא נלחץ כלום: תזכורת חוזרת. \"לא\" = בלי תזכורת נוספת היום.",
                            )
                            Stepper("זמן הצגת התזכורת", "${settings.visualBubbleSec} שנ'",
                                onMinus = { update(settings.copy(visualBubbleSec = (settings.visualBubbleSec - 10).coerceAtLeast(10))) },
                                onPlus = { update(settings.copy(visualBubbleSec = (settings.visualBubbleSec + 10).coerceAtMost(300))) })
                            if (settings.startupSound) {
                                Hint("הצליל הקצר בעליית האפליקציה הוא הגדרה נפרדת, בחלק \"השמעה\".")
                            }
                            ButtonRow {
                                OutlinedButton(enabled = perms.overlay, onClick = {
                                    BubbleOverlay.show(
                                        context, TripService.VISUAL_TEXT + " (דוגמה)",
                                        buttons = listOf(WheelMap.SAID, "אחר כך", "לא"),
                                        timeoutMs = settings.visualBubbleSec * 1000L, defaultButton = "אחר כך",
                                    )
                                }) { Text("הצג את התזכורת (דוגמה)") }
                            }
                        }
                        else -> Hint("צליל ושאלה על המסך: \"לומר עכשיו תפילת הדרך?\". בתשובה \"כן\" מושמעת התפילה.")
                    }
                    SwitchRow("זיהוי יציאה לפי גבולות היישוב", settings.useCityBoundaries) {
                        update(settings.copy(useCityBoundaries = it))
                    }
                    Hint(
                        if (cityCount > 0) "נטענו גבולות של $cityCount יישובים. ביישוב שאין עליו גבולות, הזיהוי לפי מרחק."
                        else "אין קובץ גבולות, ולכן היציאה מזוהה לפי מרחק. אפשר להוסיף קובץ בחלק \"קבצים\"."
                    )
                    if (cityCount > 0 && settings.useCityBoundaries) {
                        Stepper("לשאול אחרי נסיעה מקצה הבתים", "%.1f ק\"מ".format(settings.sayAfterKm),
                            onMinus = { update(settings.copy(sayAfterKm = (settings.sayAfterKm - 0.5).coerceAtLeast(0.0))) },
                            onPlus = { update(settings.copy(sayAfterKm = (settings.sayAfterKm + 0.5).coerceAtMost(10.0))) })
                        Stepper("רק כשהדרך עד היישוב הבא מעל", "%.1f ק\"מ".format(settings.minTripKm),
                            onMinus = { update(settings.copy(minTripKm = (settings.minTripKm - 0.5).coerceAtLeast(0.0))) },
                            onPlus = { update(settings.copy(minTripKm = (settings.minTripKm + 0.5).coerceAtMost(20.0))) })
                        Stepper("נסיעה מסמוך ליישוב נחשבת יציאה ממנו, עד", if (settings.nearCityM > 0) "%.0f מ'".format(settings.nearCityM) else "כבוי",
                            onMinus = { update(settings.copy(nearCityM = (settings.nearCityM - 100.0).coerceAtLeast(0.0))) },
                            onPlus = { update(settings.copy(nearCityM = (settings.nearCityM + 100.0).coerceAtMost(2000.0))) })
                        Hint("למשל יציאה מאזור תעשייה או מחניון בקצה העיר, שאינם חלק מהשטח הבנוי בקובץ הגבולות.")
                        Hint("המרחקים בדרך, לא אוויריים. אם בכיוון הנסיעה יש יישוב קרוב, האפליקציה מחכה: נכנסת אליו, הספירה מתחילה ממנו. הערכים לפי הוראת רב.")
                    }
                    Stepper("מרחק שנחשב יציאה (כשאין גבולות)", "%.1f ק\"מ".format(settings.exitDistanceKm),
                        onMinus = { update(settings.copy(exitDistanceKm = (settings.exitDistanceKm - 0.5).coerceAtLeast(0.5))) },
                        onPlus = { update(settings.copy(exitDistanceKm = (settings.exitDistanceKm + 0.5).coerceAtMost(30.0))) })
                    // בתזכורת קולית בלבד אין תזכורות חוזרות
                    if (alertMode != AlertMode.AUDIO_ONLY) {
                        Stepper("תזכורת חוזרת אחרי", "${settings.snoozeMinutes} דק'",
                            onMinus = { update(settings.copy(snoozeMinutes = (settings.snoozeMinutes - 1).coerceAtLeast(1))) },
                            onPlus = { update(settings.copy(snoozeMinutes = (settings.snoozeMinutes + 1).coerceAtMost(60))) })
                        Stepper("מספר תזכורות חוזרות", "${settings.maxSnoozes}",
                            onMinus = { update(settings.copy(maxSnoozes = (settings.maxSnoozes - 1).coerceAtLeast(0))) },
                            onPlus = { update(settings.copy(maxSnoozes = (settings.maxSnoozes + 1).coerceAtMost(10))) })
                    }
                    // רק לשאלה הרגילה
                    if (alertMode == AlertMode.FULL) {
                        Stepper("זמן הצגת השאלה", "${settings.bubbleTimeoutSec} שנ'",
                            onMinus = { update(settings.copy(bubbleTimeoutSec = (settings.bubbleTimeoutSec - 5).coerceAtLeast(5))) },
                            onPlus = { update(settings.copy(bubbleTimeoutSec = (settings.bubbleTimeoutSec + 5).coerceAtMost(120))) })
                        SwitchRow(
                            if (settings.noAnswerMeansYes) "כשלא עונים לשאלה: להשמיע את התפילה"
                            else "כשלא עונים לשאלה: לתזכר מאוחר יותר",
                            settings.noAnswerMeansYes,
                        ) { update(settings.copy(noAnswerMeansYes = it)) }
                    }
                    Stepper("עצירה שמסיימת נסיעה", "${settings.tripEndMinutes} דק'",
                        onMinus = { update(settings.copy(tripEndMinutes = (settings.tripEndMinutes - 5).coerceAtLeast(5))) },
                        onPlus = { update(settings.copy(tripEndMinutes = (settings.tripEndMinutes + 5).coerceAtMost(240))) })
                }

                Section("השמעה") {
                    if (alertMode != AlertMode.FULL) {
                        Hint("בסוג התזכורת שנבחר התפילה לא מושמעת. הנוסח, הטקסט והפסוקים כאן חלים רק על \"שאלה והשמעת התפילה\".")
                    }
                    Choice("נוסח", Nusach.entries.map { it.label }, settings.nusach) { update(settings.copy(nusach = it)) }
                    if (!hasNusach) {
                        Hint("אין עדיין הקלטה לנוסח ${nusach.label}. אפשר להוסיף אותה בחלק \"קבצים\" (\"החלף\" ליד \"נוסח תפילת הדרך\"). עד אז תפילת הדרך לא תושמע.")
                    }
                    SwitchRow("להציג את נוסח התפילה על המסך בזמן ההשמעה", settings.showPrayerText) {
                        update(settings.copy(showPrayerText = it))
                    }
                    Hint("הטקסט מופיע בבועת ההשמעה, כשלוש שורות, ונגלל לבד לפי קצב ההקלטה. הקטע שנקרא עכשיו מודגש. בזמן נהיגה עדיף להקשיב ולא לקרוא.")
                    ButtonRow {
                        OutlinedButton(enabled = hasNusach && perms.overlay, onClick = {
                            // דוגמה: ההקלטה עם הטקסט, גם אם ההצגה כבויה בהגדרות
                            val follower = TextFollower.phrasesFor(context, nusach)?.let { TextFollower(context, player, it, nusach.audioFile) }
                            BubbleOverlay.showPlayer(
                                context, "תפילת הדרך (דוגמה)",
                                progress = { player.progress() }, onStop = { player.stop() }, text = follower,
                                hint = if (settings.wheelButtons) WheelMap.hint(Phase.PLAYING) else null,
                            )
                            SampleWheel.start(context)
                            player.play(nusach.audioFile, duck = false, speedPct = settings.speechSpeedPct) {
                                BubbleOverlay.hide(context)
                                SampleWheel.stop()
                            }
                        }) { Text("השמע עם הטקסט (דוגמה)") }
                        OutlinedButton(enabled = hasExtra && perms.overlay, onClick = {
                            val follower = TextFollower.phrasesFromFile(context, Nusach.EXTRA_TEXT_FILE)
                                ?.let { TextFollower(context, player, it, TripService.EXTRA_FILE) }
                            BubbleOverlay.showPlayer(
                                context, "פסוקים נוספים (דוגמה)",
                                progress = { player.progress() }, onStop = { player.stop() }, text = follower,
                                hint = if (settings.wheelButtons) WheelMap.hint(Phase.PLAYING) else null,
                            )
                            SampleWheel.start(context)
                            ExtraVerses.prepare(context)
                            var stopSkipping: () -> Unit = {}
                            player.play(TripService.EXTRA_FILE, duck = false, speedPct = settings.speechSpeedPct) {
                                stopSkipping()
                                BubbleOverlay.hide(context)
                                SampleWheel.stop()
                            }
                            // כמו בהשמעה אמיתית: מדלג על הפסוקים שכובו
                            stopSkipping = ExtraVerses.follow(context, player, android.os.Handler(android.os.Looper.getMainLooper()))
                        }) { Text("פסוקים עם הטקסט (דוגמה)") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("להשמיע גם פסוקים נוספים אחרי הנוסח", fontSize = 20.sp, modifier = Modifier.weight(1f))
                        Switch(
                            checked = settings.playExtraVerses,
                            enabled = hasExtra,
                            onCheckedChange = { update(settings.copy(playExtraVerses = it)) },
                        )
                    }
                    if (!hasExtra) Hint("כדי להפעיל, צריך להוסיף את קובץ הפסוקים בחלק \"קבצים\".")
                    if (hasExtra && settings.playExtraVerses) {
                        val groups = remember(filesTick) { ExtraVerses.groups(context) }
                        if (groups.size > 1) {
                            val skip = VerseGroups.decode(settings.extraSkip)
                            Text("אילו פסוקים להשמיע", fontSize = 20.sp)
                            groups.forEach { g ->
                                SwitchRow(g.label + "…" + if (g.times > 1) " (${g.times} פעמים)" else "", g.label !in skip) { on ->
                                    update(settings.copy(extraSkip = VerseGroups.encode(if (on) skip - g.label else skip + g.label)))
                                }
                            }
                            Hint(
                                if (groups.all { it.label in skip }) "כל הפסוקים כבויים: אחרי הנוסח לא יושמע כלום."
                                else "ההקלטה מדלגת על הפסוקים הכבויים. אפשר לשמוע איך זה נשמע ב\"פסוקים עם הטקסט (דוגמה)\".",
                            )
                        }
                    }
                    Stepper("מהירות ההקראה", "${settings.speechSpeedPct}%",
                        onMinus = { update(settings.copy(speechSpeedPct = (settings.speechSpeedPct - 10).coerceAtLeast(70))) },
                        onPlus = { update(settings.copy(speechSpeedPct = (settings.speechSpeedPct + 10).coerceAtMost(150))) })
                    val volumes = listOf(0, 50, 70, 85, 100)
                    Choice(
                        "עוצמה בזמן ההקראה",
                        volumes.map { if (it == 0) "ללא שינוי" else "$it%" },
                        volumes.indexOf(settings.playbackVolumePct).coerceAtLeast(0),
                    ) { update(settings.copy(playbackVolumePct = volumes[it])) }
                    Hint("כשנבחרת עוצמה, היא נקבעת לזמן ההקראה בלבד, ואחר כך חוזרת למה שהיה.")
                    SwitchRow("צליל קצר כשהאפליקציה עולה", settings.startupSound) { update(settings.copy(startupSound = it)) }
                    if (settings.startupSound) {
                        val offs = listOf(0, 10, 30, 60)
                        Choice(
                            "מתי להשמיע את הצליל",
                            listOf("תמיד", "אחרי 10 דק' כיבוי", "אחרי 30 דק' כיבוי", "אחרי שעה כיבוי"),
                            offs.indexOf(settings.startupSoundMinOffMin).coerceAtLeast(0),
                        ) { update(settings.copy(startupSoundMinOffMin = offs[it])) }
                        Hint("כך הצליל לא נשמע בכל עצירה קצרה באמצע נסיעה. הבועונית \"תפילת הדרך פועלת\" מופיעה תמיד.")
                    }
                    Hint("נשמע בהנעת הרכב או כשהמערכת מתעוררת, יחד עם הבועונית \"תפילת הדרך פועלת\". כך יודעים שהאפליקציה פועלת גם בלי להסתכל על המסך.")
                    ButtonRow {
                        OutlinedButton(onClick = { player.startupChime() }) { Text("השמע צליל לדוגמה") }
                    }
                }

                Section("התראות זמנים") {
                    val z = settings.zman
                    fun upd(nz: ZmanSettings) = update(settings.copy(zman = nz))
                    SwitchRow("התראות זמנים", z.enabled) { upd(z.copy(enabled = it)) }
                    Hint(
                        "הזמנים מחושבים במכשיר, בלי אינטרנט, לפי מיקום הרכב, וזריחה ושקיעה מישוריות (בגובה פני הים). " +
                            "את השיטה בוחרים לפי המנהג. במסך הראשי מוצגים \"זמני היום\", כדי להשוות ללוח שלך.",
                    )
                    if (z.enabled) {
                        Choice("מתי להתריע", listOf("רק בנסיעה", "תמיד"), if (z.onlyDriving) 0 else 1) { upd(z.copy(onlyDriving = it == 0)) }
                        Choice("סוג ההתראה", listOf("צליל ובועה", "צליל בלבד", "בועה בלבד"), AlertMode.of(z.alertMode)) { upd(z.copy(alertMode = it)) }
                        ZmanRow("סוף זמן קריאת שמע", z.shemaOn, z.shemaLead, { upd(z.copy(shemaOn = it)) }, { upd(z.copy(shemaLead = it)) },
                            z.shemaMethod) { upd(z.copy(shemaMethod = it)) }
                        ZmanRow("סוף זמן תפילה", z.tefilaOn, z.tefilaLead, { upd(z.copy(tefilaOn = it)) }, { upd(z.copy(tefilaLead = it)) },
                            z.tefilaMethod) { upd(z.copy(tefilaMethod = it)) }
                        ZmanRow("מנחה גדולה", z.minchaOn, z.minchaLead, { upd(z.copy(minchaOn = it)) }, { upd(z.copy(minchaLead = it)) },
                            z.minchaMethod) { upd(z.copy(minchaMethod = it)) }
                        ZmanRow("שקיעה", z.shkiaOn, z.shkiaLead, { upd(z.copy(shkiaOn = it)) }, { upd(z.copy(shkiaLead = it)) })
                        ZmanRow("צאת הכוכבים", z.tzeitOn, z.tzeitLead, { upd(z.copy(tzeitOn = it)) }, { upd(z.copy(tzeitLead = it)) })
                        if (z.tzeitOn) {
                            Stepper("צאת הכוכבים: אחרי השקיעה", "${z.tzeitMinutes} דק'",
                                onMinus = { upd(z.copy(tzeitMinutes = (z.tzeitMinutes - 1).coerceAtLeast(0))) },
                                onPlus = { upd(z.copy(tzeitMinutes = (z.tzeitMinutes + 1).coerceAtMost(120))) })
                        }
                        SwitchRow("הדלקת נרות (ערב שבת ויום טוב)", z.candlesOn) { upd(z.copy(candlesOn = it)) }
                        if (z.candlesOn) {
                            Stepper("התראה ראשונה לפני", "${z.candlesLead} דק'",
                                onMinus = { upd(z.copy(candlesLead = (z.candlesLead - 15).coerceAtLeast(0))) },
                                onPlus = { upd(z.copy(candlesLead = (z.candlesLead + 15).coerceAtMost(240))) })
                            Stepper("התראה שנייה לפני", if (z.candlesLead2 > 0) "${z.candlesLead2} דק'" else "בלי",
                                onMinus = { upd(z.copy(candlesLead2 = (z.candlesLead2 - 5).coerceAtLeast(0))) },
                                onPlus = { upd(z.copy(candlesLead2 = (z.candlesLead2 + 5).coerceAtMost(120))) })
                            Stepper("הדלקת נרות: לפני השקיעה", "${z.candleMinutes} דק'",
                                onMinus = { upd(z.copy(candleMinutes = (z.candleMinutes - 1).coerceAtLeast(0))) },
                                onPlus = { upd(z.copy(candleMinutes = (z.candleMinutes + 1).coerceAtMost(90))) })
                            Stepper("בירושלים", "${z.candleMinutesJerusalem} דק'",
                                onMinus = { upd(z.copy(candleMinutesJerusalem = (z.candleMinutesJerusalem - 1).coerceAtLeast(0))) },
                                onPlus = { upd(z.copy(candleMinutesJerusalem = (z.candleMinutesJerusalem + 1).coerceAtMost(90))) })
                            Hint("לפי המקום שבו נמצא הרכב, כי האפליקציה לא יודעת מה היעד. בירושלים לפי הערך הנפרד.")
                        }
                        Hint("אפשר להוסיף הקלטה לכל התראה בחלק \"קבצים\" (למשל \"סוף זמן קריאת שמע מתקרב\"). בלי הקלטה: צליל ובועה.")
                        ButtonRow {
                            OutlinedButton(onClick = {
                                val loc = ZmanPlace.location(context)
                                if (loc == null) {
                                    BubbleOverlay.showToast(context, "אין עדיין מיקום GPS", 3_000)
                                } else {
                                    val t = System.currentTimeMillis()
                                    val next = ZmanAlerts.times(ZmanAlerts.dateOf(t), loc.first, loc.second, z, ZmanPlace.isJerusalem(context, loc.first, loc.second))
                                        .firstOrNull { it.timeMs > t }
                                    if (next == null) {
                                        BubbleOverlay.showToast(context, "אין עוד זמנים היום", 3_000)
                                    } else {
                                        val left = ((next.timeMs - t) / 60_000).toInt() + 1
                                        val text = ZmanAlerts.text(ZmanDue(next, left, left, emptyList())) + " (דוגמה)"
                                        val mode = AlertMode.of(z.alertMode)
                                        if (mode != AlertMode.VISUAL_ONLY) {
                                            player.chime()
                                            if (player.hasFile(next.kind.file)) {
                                                scope.launch {
                                                    delay(600)
                                                    player.play(next.kind.file, duck = true, speedPct = settings.speechSpeedPct) {}
                                                }
                                            }
                                        }
                                        if (mode != AlertMode.AUDIO_ONLY) BubbleOverlay.show(context, text, timeoutMs = TripService.ZMAN_BUBBLE_MS)
                                    }
                                }
                            }) { Text("התראה לדוגמה (הזמן הבא)") }
                        }
                    }
                }

                Section("כפתורי ההגה") {
                    SwitchRow("לענות בכפתורי ההגה", settings.wheelButtons) { update(settings.copy(wheelButtons = it)) }
                    Hint(
                        "בשאלה: ⏭ הבא = כן, ⏮ הקודם = אחר כך. בזמן ההשמעה: ⏮ הקודם או השהיה = עצור, גם כשהבועה מוסתרת. " +
                            "⏭ הבא = הסתר את הבועה (ההשמעה ממשיכה), ולחיצה נוספת מציגה אותה שוב. " +
                            "אחרי עצירה, \"לתזכר שוב?\": הבא = כן, הקודם = לא. בשאר הזמן הכפתורים שולטים במוזיקה כרגיל.",
                    )
                    Hint(
                        "עד שעונים, המוזיקה נשארת מונמכת, כדי שנגן המוזיקה לא יחזור לנגן ויקח את הכפתורים. " +
                            "אם \"חזרה אוטומטית (נגישות)\" מופעלת, הכפתורים מגיעים גם דרכה. אפשר לבדוק גם ב\"השמע עם הטקסט (דוגמה)\".",
                    )
                    var wheelTest by remember { mutableStateOf<String?>(null) }
                    var wheelTesting by remember { mutableStateOf(false) }
                    ButtonRow {
                        OutlinedButton(enabled = settings.wheelButtons && !wheelTesting, onClick = {
                            wheelTesting = true
                            // צליל קצר לסימן שהבדיקה התחילה. ההקשבה עצמה משמיעה שקט קצר, כדי שהמערכת תשלח אליה את הכפתורים
                            player.startupChime()
                            wheelTest = "לחץ עכשיו על כפתור בהגה (הבא / הקודם)..."
                            WheelButtons.start(context, "בדיקה", diagnostic = true) { key ->
                                wheelTest = "✓ התקבל מההגה: ${key.label}"
                                BubbleOverlay.showToast(context, "✓ התקבל מההגה: ${key.label}", 2_500)
                            }
                            scope.launch {
                                delay(20_000)
                                // לא סוגרים אם בינתיים התחילה שאלה אמיתית
                                if (!WheelMap.listening(StatusStore.prayer.value.phase)) WheelButtons.stop()
                                if (wheelTest?.startsWith("✓") != true) {
                                    AppLog.log("הגה", "בדיקה: לא התקבל שום כפתור ב-20 שניות")
                                    wheelTest = "לא התקבל כפתור. אפשר לנסות שוב, או לבדוק עם סימולציה (במסך \"בדיקות ולוג\")."
                                }
                                wheelTesting = false
                            }
                        }) { Text("בדיקת כפתורי ההגה") }
                    }
                    wheelTest?.let { Hint(it) }
                }

                Section("תצוגה") {
                    Choice(
                        "מצב תצוגה (האפליקציה והבועה)",
                        listOf("אוטומטי: בהיר ביום, כהה בלילה", "כהה", "בהיר"),
                        settings.bubbleTheme,
                    ) { update(settings.copy(bubbleTheme = it)) }
                    Hint("באוטומטי, ההחלפה לפי הזריחה והשקיעה במקום שבו נמצא הרכב.")
                }

                Section("בועה") {
                    Choice("מיקום", listOf("למעלה מימין", "למעלה משמאל", "למטה מימין", "למטה משמאל"), settings.bubblePosition) {
                        update(settings.copy(bubblePosition = it))
                    }
                    Button(enabled = perms.overlay, onClick = {
                        BubbleOverlay.show(context, "בועה לדוגמה", listOf("כן", "לא"), timeoutMs = 6000, defaultButton = "כן")
                    }) { Text("הצג בועה לדוגמה") }
                }

                Section("קבצים") {
                    userFiles(nusach, settings.zman.enabled).forEach { f ->
                        val custom = remember(filesTick, resumeTick) { UserFiles.hasCustom(context, f.name) }
                        val builtIn = remember(filesTick) { UserFiles.hasBuiltIn(context, f.name) }
                        val status = when {
                            custom -> "✔ קובץ שבחרת"
                            builtIn -> "✔ מובנה"
                            f.optional -> "– אין"
                            else -> "✘ חסר"
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(f.label, fontSize = 20.sp)
                                Text("$status  ·  ${f.name}", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (f.audio && (custom || builtIn)) {
                                OutlinedButton(onClick = {
                                    player.play(f.name, duck = false, speedPct = settings.speechSpeedPct) {}
                                }) { Text("השמע") }
                            }
                            Button(onClick = { pick(f) }) { Text("החלף") }
                            if (custom) {
                                OutlinedButton(onClick = {
                                    UserFiles.reset(context, f.name)
                                    fileMessage = "חזרה לקובץ המקורי: ${f.label}"
                                    filesTick++
                                }) { Text("מקורי") }
                            }
                        }
                    }
                    ButtonRow {
                        OutlinedButton(onClick = { player.stop() }) { Text("עצור השמעה") }
                    }
                    fileMessage?.let { Hint(it) }
                    Hint("\"החלף\" פותח את מסך הקבצים של המערכת. בוחרים את הקובץ מהדיסק און קי, והוא נשמר באפליקציה.")
                }

                Section("הרשאות") {
                    Button(onClick = { setupAuto = true; screen = Screen.SETUP }) { Text("אשף ההגדרות: לסדר הכול", fontSize = 20.sp) }
                    PermRow("מיקום", perms.location) {
                        multiLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                    PermRow("מיקום ברקע (\"כל הזמן\")", perms.backgroundLocation) {
                        singleLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    }
                    PermRow("הצגה מעל אפליקציות (בועה)", perms.overlay) {
                        Permissions.openSettings(context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
                    }
                    if (Build.VERSION.SDK_INT >= 33) {
                        PermRow("הצגת התראות", perms.postNotifications) {
                            singleLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    PermRow("החרגה מחיסכון בסוללה", perms.batteryExempt) {
                        Permissions.openSettings(context, Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true)
                    }
                    PermRow("חזרה אוטומטית (נגישות)", a11yEnabled) {
                        AutoStartA11y.openSettings(context)
                        BubbleOverlay.showToast(context, SetupStep.A11Y.bubble ?: "", 12_000)
                    }
                    PermRow("חזרה אוטומטית (גישה להתראות)", perms.autoStart) {
                        openAutoStart(context)
                    }
                    Hint("בלי זה, בחלק ממערכות הרכב האפליקציה לא עולה לבד אחרי הנעה. ההתראות עצמן לא נקראות.")
                    if (sleepFyt) {
                        PermRow("לא לסגור בכיבוי הרכב (\"תוכנת שינה\")", sleepVerdict == SleepVerdict.VERIFIED || sleepVerdict == SleepVerdict.USER_SAID) {
                            SleepGuard.openSleepSettings(context)
                        }
                        Hint(SleepGuard.describe(context))
                        if (sleepVerdict != SleepVerdict.VERIFIED && sleepVerdict != SleepVerdict.USER_SAID) {
                            OutlinedButton(onClick = { SleepGuard.userConfirmed(context); localTick++ }) {
                                Text("כבר סימנתי", fontSize = 18.sp)
                            }
                        }
                    }
                }
            }

            // ================= בדיקות ולוג =================
            Screen.TESTS -> {
                Header("בדיקות ולוג") { screen = Screen.HOME }

                Section("בדיקות") {
                    Hint("סימולציה: נסיעה מדומה, בלי לזוז, מואצת פי 30. לא משנה את המצב האמיתי. אפשר גם לבחור נסיעה מוקלטת, למטה.")
                    ButtonRow {
                        if (trip.simulating) {
                            Button(onClick = { TripService.start(context, action = TripService.ACTION_STOP_SIMULATION) }) {
                                Text("עצור סימולציה")
                            }
                        } else {
                            Button(enabled = perms.location, onClick = {
                                TripService.start(context, action = TripService.ACTION_SIMULATE, simFile = "asset:sim-jerusalem.gpx")
                            }) { Text("סימולציה: ירושלים, כביש 1") }
                            OutlinedButton(enabled = perms.location, onClick = {
                                TripService.start(context, action = TripService.ACTION_SIMULATE, simFile = "asset:sim-trip.gpx")
                            }) { Text("סימולציה: פתח תקווה") }
                        }
                        Button(enabled = perms.location, onClick = { TripService.start(context, action = TripService.ACTION_TEST_QUESTION) }) {
                            Text(
                                when (alertMode) {
                                    AlertMode.AUDIO_ONLY -> "תזכורת קולית עכשיו"
                                    AlertMode.VISUAL_ONLY -> "תזכורת על המסך עכשיו"
                                    else -> "שאלה עכשיו"
                                }
                            )
                        }
                        OutlinedButton(enabled = perms.location, onClick = { TripService.start(context, action = TripService.ACTION_RESET_TODAY) }) {
                            Text("איפוס מצב היום")
                        }
                    }
                }

                Section("נסיעות מוקלטות") {
                    Hint("כל נסיעה אמיתית נשמרת אוטומטית. מעתיקים לדיסק און קי, ובמחשב בודקים אותן מול הקוד וההגדרות.")
                    ButtonRow {
                        Button(enabled = !exporting, onClick = {
                            val tree = TripExport.savedTree(context)
                            if (tree != null) exportTo(tree) else pickTree()
                        }) { Text("העתק נסיעות ולוג לדיסק און קי") }
                        OutlinedButton(enabled = !exporting, onClick = { pickTree() }) { Text("בחר דיסק און קי") }
                        OutlinedButton(enabled = !exporting, onClick = {
                            exporting = true
                            scope.launch {
                                exportMessage = withContext(Dispatchers.IO) { TripExport.exportToDownloads(context) }
                                exporting = false
                            }
                        }) { Text("שמור בתיקיית ההורדות") }
                    }
                    exportMessage?.let { Line(it) }
                    SwitchRow("העתקה אוטומטית לדיסק און קי", settings.autoExport) { update(settings.copy(autoExport = it)) }
                    Hint(
                        "בסוף כל נסיעה, בעליית האפליקציה ובחיבור דיסק און קי: הנסיעות והלוג מועתקים לבד לתיקייה " +
                            "\"${TripExport.AUTO_FOLDER}\" בדיסק און קי שנבחר (רק מה שחדש). צריך לבחור את הדיסק און קי פעם אחת."
                    )
                    val lastAuto = remember(resumeTick, exportMessage) { TripExport.lastAuto(context) }
                    lastAuto?.let { (ms, msg) -> Hint("אחרונה: ${ddmmHhmm.format(Date(ms))}, $msg") }
                    val list = trips
                    when {
                        list == null -> Hint("טוען...")
                        list.isEmpty() -> Hint("עדיין אין נסיעות מוקלטות. הנסיעה הבאה תישמר כאן.")
                        else -> list.forEach { t ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(t.title, fontSize = 20.sp)
                                    Text(t.details, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                OutlinedButton(enabled = perms.location && !trip.simulating, onClick = {
                                    TripService.start(context, action = TripService.ACTION_SIMULATE, simFile = t.file.absolutePath)
                                }) { Text("הרץ כסימולציה") }
                            }
                        }
                    }
                    ButtonRow {
                        OutlinedButton(onClick = {
                            try {
                                gpxPicker.launch(arrayOf("*/*"))
                            } catch (e: ActivityNotFoundException) {
                                exportMessage = "אין במערכת מסך לבחירת קבצים"
                            }
                        }) { Text("הוסף נסיעה מקובץ GPX") }
                    }
                }

                Section("לוג") {
                    var exported by remember { mutableStateOf<String?>(null) }
                    ButtonRow {
                        Button(onClick = { exported = AppLog.exportToDownloads(context) ?: "השמירה נכשלה, ראה בלוג" }) {
                            Text("שמור לוג בתיקיית ההורדות")
                        }
                    }
                    exported?.let { Line("נשמר: $it") }
                    logLines.takeLast(80).reversed().forEach {
                        Text(it, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        FilledTonalButton(onClick = onBack) { Text("→ חזרה", fontSize = 18.sp) }
        Text(title, fontSize = 30.sp, fontWeight = FontWeight.Bold)
    }
}

/** השלט של "היום": מסגרת לבנה בתוך הרקע, כמו שלט דרכים. */
@Composable
private fun TodaySign(prayer: PrayerState, now: Long, tripLine: String, mode: Int, onAskAgain: (() -> Unit)?) {
    val (symbol, bg, fg) = signStyle(prayer, LocalRoad.current)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .padding(7.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(3.dp, fg, RoundedCornerShape(14.dp))
                .padding(horizontal = 24.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Box(modifier = Modifier.size(84.dp).border(3.dp, fg, CircleShape), contentAlignment = Alignment.Center) {
                    Text(symbol, fontSize = 44.sp, fontWeight = FontWeight.Bold, color = fg)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(prayerText(prayer, now, mode), fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, color = fg)
                    Text(tripLine, fontSize = 20.sp, color = fg.copy(alpha = 0.88f))
                }
            }
            if (onAskAgain != null) {
                OutlinedButton(
                    onClick = onAskAgain,
                    border = BorderStroke(2.dp, fg),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = fg),
                ) { Text(if (AlertMode.of(mode) == AlertMode.FULL) "לשאול שוב היום" else "להזכיר שוב היום", fontSize = 18.sp) }
            }
        }
    }
}

/** פס בצבע אזהרה: מה חסר, וכפתור לתיקון. */
@Composable
private fun Banner(title: String, text: String?, action: String, onAction: () -> Unit) {
    val road = LocalRoad.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(road.warnContainer)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(road.lampWarn))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = road.onWarnContainer)
            if (text != null) Text(text, fontSize = 17.sp, color = road.onWarnContainer)
        }
        Button(onClick = onAction) { Text(action, fontSize = 18.sp) }
    }
}

private enum class LampState { ON, WARN, OFF }

/** נורת מצב, כמו בלוח השעונים: ירוקה (תקין), כתומה (צריך תשומת לב), אפורה (מידע). */
@Composable
private fun Lamp(state: LampState, text: String) {
    val road = LocalRoad.current
    val color = when (state) {
        LampState.ON -> road.lampOn
        LampState.WARN -> road.lampWarn
        LampState.OFF -> road.lampOff
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(color))
        Text(text, fontSize = 19.sp)
    }
}

/** משטח של קבוצת שורות. */
@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    val road = LocalRoad.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, road.line, RoundedCornerShape(16.dp))
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp))
        Panel(content)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, fontSize = 20.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** בחירה אחת מתוך כמה אפשרויות, בשורת כפתורים. */
@Composable
private fun Choice(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Text(label, fontSize = 20.sp)
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEachIndexed { i, text ->
            if (i == selected) {
                Button(onClick = { onSelect(i) }) { Text(text) }
            } else {
                OutlinedButton(onClick = { onSelect(i) }) { Text(text) }
            }
        }
    }
}

@Composable
private fun PermRow(label: String, granted: Boolean, onGrant: () -> Unit) {
    val road = LocalRoad.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(if (granted) road.lampOn else road.lampWarn))
        Text(label, fontSize = 20.sp, modifier = Modifier.weight(1f))
        if (granted) Text("פעיל", fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else Button(onClick = onGrant) { Text("אפשר", fontSize = 18.sp) }
    }
}

@Composable
private fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, fontSize = 20.sp, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = onMinus) { Text("−", fontSize = 22.sp) }
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, modifier = Modifier.width(110.dp))
        OutlinedButton(onClick = onPlus) { Text("+", fontSize = 22.sp) }
    }
}

@Composable
private fun ButtonRow(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Line(text: String) {
    Text(text, fontSize = 20.sp)
}

/** בהשמעת דוגמה: כפתורי ההגה עובדים כמו בהשמעה אמיתית (⏮ עצור, ⏭ הסתר), כדי לבדוק אותם בלי סימולציה. */
private object SampleWheel {
    private var started = false

    fun start(c: android.content.Context) {
        if (!Prefs.settings(c).wheelButtons || WheelButtons.active) return
        started = true
        WheelButtons.start(c, "דוגמה") { key ->
            val label = WheelMap.label(Phase.PLAYING, key) ?: return@start
            if (!BubbleOverlay.press(label, " בהגה")) AppLog.log("הגה", "אין עכשיו כפתור \"$label\" בבועה")
        }
    }

    fun stop() {
        if (!started) return
        started = false
        // לא סוגרים אם בינתיים התחילה שאלה אמיתית
        if (!WheelMap.listening(StatusStore.prayer.value.phase)) WheelButtons.stop()
    }
}

/** זמן אחד בהגדרות: הפעלה, כמה דקות לפני, ושיטה (אם יש). */
@Composable
private fun ZmanRow(
    title: String, on: Boolean, lead: Int, onToggle: (Boolean) -> Unit, onLead: (Int) -> Unit,
    method: Int? = null, onMethod: ((Int) -> Unit)? = null,
) {
    SwitchRow(title, on, onToggle)
    if (on) {
        Stepper("להתריע לפני", if (lead == 0) "בזמן" else "$lead דק'",
            onMinus = { onLead((lead - 5).coerceAtLeast(0)) },
            onPlus = { onLead((lead + 5).coerceAtMost(180)) })
        if (method != null && onMethod != null) {
            Choice("שיטה", Zmanim.Method.entries.map { it.label }, method.coerceIn(0, Zmanim.Method.entries.size - 1), onMethod)
        }
    }
}

/** במסך הראשי: זמני היום לפי המיקום, כדי להשוות ללוח. זמן שההתראה שלו כבויה מוצג דהוי. */
@Composable
private fun TodayZmanim(z: ZmanSettings, now: Long) {
    val context = LocalContext.current
    val minute = now / 60_000
    val loc = remember(minute / 5) { ZmanPlace.location(context) }
    val date = ZmanAlerts.dateOf(now)
    Panel {
        if (loc == null) {
            Text("זמני היום", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Hint("אין עדיין מיקום GPS.")
            return@Panel
        }
        val (lat, lon) = loc
        val place = remember(minute / 5) { ZmanPlace.name(context, lat, lon) }
        val jlm = place == "ירושלים"
        val times = remember(date, z, jlm, (lat * 100).toInt(), (lon * 100).toInt()) { ZmanAlerts.times(date, lat, lon, z, jlm) }
        Text("זמני היום" + (place?.let { " · $it" } ?: ""), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        HebrewCalendar.erevName(date)?.let { Text(it, fontSize = 18.sp, fontWeight = FontWeight.Medium) }
        times.forEach { t ->
            val on = ZmanAlerts.enabled(t.kind, z)
            val passed = t.timeMs < now
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.kind.title + (t.method?.let { " (${it.label})" } ?: ""),
                    fontSize = 18.sp,
                    modifier = Modifier.weight(1f),
                    color = if (on && !passed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    ZmanAlerts.display(t), fontSize = 18.sp, fontWeight = FontWeight.Medium,
                    color = if (on && !passed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Hint("זריחה ושקיעה מישוריות. זמן שעבר או שההתראה שלו כבויה מוצג באפור.")
    }
}
