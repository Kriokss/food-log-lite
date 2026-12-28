package app.foodlog

import android.app.DatePickerDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Language.apply(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        Core.open(this)
        setContent { AppTheme { Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding()) { AgreementGate { App() } } } } }
    }
}

private sealed interface Screen {
    data object Home : Screen
    data object Progress : Screen
    data object Settings : Screen
    data class Onboarding(val start: Int) : Screen
    /** Manual entry (id == null) or editing a logged food. */
    data class Edit(val id: Long?, val food: Food?) : Screen
    /** AI results waiting for the user's OK. */
    data class Review(val result: AiResult) : Screen
    data class EditAi(val result: AiResult, val index: Int) : Screen
}

// One fixed file, so the photo survives HyperOS killing the app while the camera is open.
private fun photoFile(c: Context) = File(c.cacheDir, "photo/photo.jpg").also { it.parentFile?.mkdirs() }

/** Shrinks the photo and turns it upright. Not with ImageDecoder: on Android 9 it fails on some sizes ("invalid scale"). */
private suspend fun loadPhoto(c: Context, uri: Uri): Bitmap = withContext(Dispatchers.IO) {
    fun <T> read(block: (InputStream) -> T): T = (c.contentResolver.openInputStream(uri) ?: throw IOException("Can't open the photo")).use(block)
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    read { BitmapFactory.decodeStream(it, null, options) }
    val longest = maxOf(options.outWidth, options.outHeight)
    options.inJustDecodeBounds = false
    options.inSampleSize = Integer.highestOneBit((longest / 1600).coerceAtLeast(1))
    val photo = read { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("Can't read the photo")
    val turn = try {
        read { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL // some formats carry no such data
    }
    val matrix = Matrix().apply {
        val scale = (1600f / maxOf(photo.width, photo.height)).coerceAtMost(1f)
        // Never thinner than one pixel
        setScale(maxOf(scale, 1f / photo.width), maxOf(scale, 1f / photo.height))
        when (turn) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
        }
    }
    Bitmap.createBitmap(photo, 0, 0, photo.width, photo.height, matrix, true)
}

/** Base64 JPEG. Re-encoding also drops the photo's location data. */
private suspend fun Bitmap.encoded(): String = withContext(Dispatchers.Default) {
    val jpeg = ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, 85, it) }
    Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP)
}

/** Text to show, with an optional button that does something about it. */
private class Message(val text: String, val action: Int? = null, val onAction: () -> Unit = {})

private fun mealForNow() = when (LocalTime.now().hour) {
    in 4..10 -> 0
    in 11..15 -> 1
    in 17..22 -> 2
    else -> 3
}

@Composable
fun isTurkish() = LocalConfiguration.current.locales[0].language == "tr"

@Composable
private fun App() {
    val context = LocalContext.current
    val turkish = isTurkish()
    remember(turkish) { Core.setLanguage(turkish) }
    val scope = rememberCoroutineScope()
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var meal by rememberSaveable { mutableIntStateOf(0) }
    val prefs = remember { context.getSharedPreferences("app", Context.MODE_PRIVATE) }
    var screen by remember { mutableStateOf(if (prefs.getBoolean("onboarded", false)) Screen.Home else Screen.Onboarding(0)) }
    var adding by remember { mutableStateOf(false) }
    var exercise by remember { mutableStateOf(false) }
    var weighing by remember { mutableStateOf(false) }
    var range by rememberSaveable { mutableIntStateOf(7) }
    var version by remember { mutableIntStateOf(0) }
    var health by remember { mutableStateOf(HealthState.DISCONNECTED) }
    var healthCheck by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<Message?>(null) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var asking by remember { mutableStateOf(false) }
    // The numbers count up from zero only the first time the home screen shows.
    var fresh by remember { mutableStateOf(true) }
    val scroll = rememberScrollState()
    val snackbar = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current
    val focus = LocalFocusManager.current

    fun home() { version++; focus.clearFocus(); screen = Screen.Home }
    fun attempt(block: () -> Unit) = try { block() } catch (e: Exception) { message = Message(e.message ?: e.toString()) }
    fun undoable(text: String, undo: () -> Unit) {
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar(text, context.getString(R.string.undo), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) attempt { undo(); version++ }
        }
    }
    fun addAll(foods: List<Food>, toMeal: Int) = attempt {
        val ids = Core.saveAll(date, toMeal, foods)
        home()
        undoable(foods.singleOrNull()?.let { context.getString(R.string.added_one, it.name) } ?: context.getString(R.string.added_many, foods.size)) { ids.forEach(Core::delete) }
    }
    /** [picture] is shown while waiting. */
    fun askAi(picture: (suspend () -> Bitmap)? = null, request: suspend (Bitmap?) -> AiRequest) {
        if (job?.isActive == true) return
        focus.clearFocus()
        asking = true
        job = scope.launch {
            try {
                photo = picture?.invoke()
                screen = Screen.Review(Ai.ask(context, request(photo)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("FoodLog", "AI request failed", e)
                message = Message(e.message ?: e.toString(), R.string.retry) { askAi(picture, request) }
            } finally {
                asking = false
            }
        }
    }
    /** Without a key the photo would be for nothing, so say so before opening the camera. */
    fun withKey(block: () -> Unit) {
        if (Ai.hasKey(context)) attempt(block) else message = Message(context.getString(R.string.no_key), R.string.settings) { screen = Screen.Settings }
    }

    fun askPhoto(uri: Uri) = askAi({ loadPhoto(context, uri) }) { Core.photoRequest(it!!.encoded()) }
    val camera = rememberLauncherForActivityResult(TakePicture()) { ok -> if (ok) askPhoto(Uri.fromFile(photoFile(context))) }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) askPhoto(uri) }
    fun takePhoto() = withKey { camera.launch(FileProvider.getUriForFile(context, context.packageName + ".files", photoFile(context))) }
    val export = rememberLauncherForActivityResult(CreateDocument("text/csv")) { uri ->
        if (uri != null) attempt {
            // The mark at the start makes Excel read Turkish letters correctly.
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(("\uFEFF" + Core.csv()).toByteArray()) }
            scope.launch { snackbar.showSnackbar(context.getString(R.string.exported)) }
        }
    }

    val healthPermission = rememberLauncherForActivityResult(Health.request()) { granted ->
        healthCheck++
        // Android stops showing the prompt after two refusals, so point to the settings page instead.
        if (granted.isEmpty()) message = Message(context.getString(R.string.health_denied))
    }
    val stepPermission = rememberLauncherForActivityResult(RequestPermission()) { ok ->
        healthCheck++
        if (!ok) message = Message(context.getString(R.string.health_denied))
    }
    LaunchedEffect(Unit) {
        Update.daily(context) { new ->
            message = Message(context.getString(R.string.update_news, new.version), R.string.update_now) { screen = Screen.Settings; Update.download(context, new) }
        }
    }
    var today by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    // Keeps the exercise number current while the app is on screen, and moves on to the new day after midnight.
    LaunchedEffect(date, healthCheck) {
        (context as ComponentActivity).repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now = LocalDate.now().toString()
                if (now != today) {
                    if (date == today && screen == Screen.Home) date = now
                    today = now
                }
                Steps.read(context)
                health = Health.sync(context, date)
                version++
                delay(15_000)
            }
        }
    }

    fun back() {
        focus.clearFocus()
        screen = when (val s = screen) {
            is Screen.EditAi -> Screen.Review(s.result)
            is Screen.Onboarding -> Screen.Settings
            else -> Screen.Home
        }
    }
    BackHandler(screen != Screen.Home && screen != Screen.Onboarding(0)) { back() }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            AnimatedContent(
                screen, Modifier.weight(1f), label = "screen",
                contentKey = { if (it is Screen.EditAi) it.index else if (it is Screen.Edit) it.id ?: "new" else it::class },
                transitionSpec = {
                    fun depth(s: Screen) = when (s) { Screen.Home -> 0; Screen.Progress -> 1; is Screen.EditAi, is Screen.Onboarding -> 3; else -> 2 }
                    val way = if (depth(targetState) >= depth(initialState)) 1 else -1
                    (slideInHorizontally(tween(280)) { it / 5 * way } + fadeIn(tween(280))) togetherWith (slideOutHorizontally(tween(220)) { -it / 5 * way } + fadeOut(tween(160)))
                },
            ) { s ->
                key(s::class) {
                    when (s) {
                        Screen.Home -> {
                            HomeScreen(
                                day = remember(date, version) { Core.day(date) },
                                yesterday = remember(date, version) { Core.day(LocalDate.parse(date).minusDays(1).toString()) },
                                date = LocalDate.parse(date), scroll = scroll, fresh = fresh,
                                totals = { dates -> remember(dates, version) { Core.totals(dates.map { it.toString() }) } },
                                onDate = { date = it.toString() },
                                onPickDate = {
                                    val d = LocalDate.parse(date)
                                    DatePickerDialog(context, { _, y, m, day -> date = LocalDate.of(y, m + 1, day).toString() }, d.year, d.monthValue - 1, d.dayOfMonth).show()
                                },
                                onAdd = { meal = it ?: mealForNow(); Ai.warmUp(); adding = true },
                                onOpen = { meal = it.meal; screen = Screen.Edit(it.id, it.food) },
                                onSettings = { screen = Screen.Settings },
                                onExercise = { exercise = true },
                                onCamera = { meal = mealForNow(); Ai.warmUp(); takePhoto() },
                                onType = { meal = mealForNow(); Ai.warmUp(); screen = Screen.Edit(null, null) },
                                onRepeat = { i, foods -> addAll(foods, i) },
                            )
                            DisposableEffect(Unit) { onDispose { fresh = false } }
                        }
                        Screen.Progress -> ProgressScreen(
                            range, { range = it },
                            load = { dates -> remember(dates, version) { Core.progress(dates.map { it.toString() }) } },
                            onDay = { date = it.toString(); screen = Screen.Home },
                            onWeight = { weighing = true },
                        )
                        is Screen.Onboarding -> Onboarding(
                            s.start, Ai.hasKey(context),
                            stepsOff = remember(healthCheck) { Steps.supported(context) && !Steps.allowed(context) },
                            onSteps = { stepPermission.launch(Steps.PERMISSION) },
                            onSkip = { prefs.edit().putBoolean("onboarded", true).apply(); if (s.start == 0) home() else back() },
                        ) { profile, kg, key ->
                            attempt {
                                val now = LocalDate.now()
                                Core.savePlan(profile, kg, now.toString(), now.year)
                                if (key.isNotBlank()) Ai.setKey(context, key)
                                prefs.edit().putBoolean("onboarded", true).apply()
                                home()
                            }
                        }
                        Screen.Settings -> SettingsScreen(
                            remember { Core.day(date).goals }, Ai.hasKey(context),
                            onPlan = { screen = Screen.Onboarding(1) },
                            onExport = { attempt { export.launch(context.getString(R.string.export_file)) } },
                            onCancel = { back() },
                        ) { goals, key -> attempt { Core.setGoals(goals); if (key.isNotBlank()) Ai.setKey(context, key); home() } }
                        is Screen.Edit -> FoodForm(
                            food = s.food,
                            meal = meal,
                            onMeal = { meal = it },
                            onSave = { f -> if (s.id == null) addAll(listOf(f), meal) else attempt { Core.save(s.id, date, meal, f); home() } },
                            onCancel = { back() },
                            onDelete = s.id?.let { id -> {
                                attempt {
                                    // The log keeps its own copy to undo with, not the changes typed in the form.
                                    val old = Core.day(date).meals.flatMap { it.entries }.first { it.id == id }
                                    val day = date
                                    Core.delete(id)
                                    home()
                                    undoable(context.getString(R.string.deleted, old.food.name)) { Core.save(null, day, old.meal, old.food) }
                                }
                            } },
                            onEstimate = if (s.id == null) { name, grams -> withKey { askAi { Core.textRequest(name, grams) } } } else null,
                        )
                        is Screen.Review -> ReviewScreen(
                            s.result, photo, meal, { meal = it },
                            onEdit = { screen = Screen.EditAi(s.result, it) },
                            onAdd = { addAll(s.result.items, meal) },
                            onCancel = { back() },
                        )
                        is Screen.EditAi -> {
                            fun review(items: List<Food>) {
                                focus.clearFocus()
                                screen = if (items.isEmpty()) Screen.Home else Screen.Review(s.result.copy(items = items))
                            }
                            FoodForm(
                                food = s.result.items[s.index],
                                meal = null,
                                onMeal = {},
                                onSave = { f -> review(s.result.items.mapIndexed { i, old -> if (i == s.index) f else old }) },
                                onCancel = { back() },
                                onDelete = { review(s.result.items.filterIndexed { i, _ -> i != s.index }) },
                                onEstimate = null,
                            )
                        }
                    }
                }
            }
            val main = screen == Screen.Home || screen == Screen.Progress
            AnimatedVisibility(main, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                BottomBar(screen == Screen.Progress, { screen = Screen.Home }, { meal = mealForNow(); Ai.warmUp(); adding = true }, { screen = Screen.Progress })
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp)) {
            Snackbar(it, containerColor = Palette.raised, contentColor = Palette.text, actionColor = Palette.accent)
        }
        AnimatedVisibility(asking, enter = fadeIn(), exit = fadeOut()) { AskingScreen(photo) { job?.cancel() } }
    }

    if (adding) AddSheet(
        meal, { meal = it },
        onDismiss = { adding = false },
        onType = { adding = false; screen = Screen.Edit(null, null) },
        onCamera = { adding = false; takePhoto() },
        onGallery = { adding = false; withKey { gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) } },
        onKnown = { adding = false; addAll(listOf(it), meal) },
    )
    if (weighing) WeightDialog(remember { Core.profile().second }, { weighing = false }) { attempt { Core.setWeight(LocalDate.now().toString(), it); weighing = false; version++ } }
    if (exercise) ExerciseDialog(
        remember(version) { Core.day(date).exercise }, health,
        countable = Steps.supported(context) && !Steps.allowed(context),
        onCount = { stepPermission.launch(Steps.PERMISSION) },
        onConnect = { attempt { healthPermission.launch(Health.permissions) } },
        onDismiss = { exercise = false },
    ) {
        exercise = false
        attempt { Core.setExercise(date, it); version++ }
    }
    message?.let { m ->
        AlertDialog(
            { message = null },
            confirmButton = {
                TextButton({ message = null; if (m.action != null) m.onAction() }) { Text(stringResource(m.action ?: R.string.ok)) }
            },
            dismissButton = m.action?.let { { TextButton({ message = null }) { Text(stringResource(R.string.cancel)) } } },
            text = { Text(m.text) },
        )
    }
}
