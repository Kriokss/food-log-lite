package app.foodlog

import android.app.Activity
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

fun parse(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()
fun Double?.field() = this?.let { if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString() } ?: ""

@Composable
fun Page(title: String, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), Arrangement.spacedBy(12.dp)) {
        Text(title, fontSize = 20.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
        content()
    }

@Composable
fun NumberField(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
    isError = value.isNotBlank() && parse(value) == null,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
)

@Composable
private fun MealPicker(meal: Int, onMeal: (Int) -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        mealNames.forEachIndexed { i, name -> FilterChip(meal == i, { onMeal(i) }, { Text(stringResource(name)) }) }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(meal: Int, onMeal: (Int) -> Unit, onDismiss: () -> Unit, onType: () -> Unit, onCamera: () -> Unit, onGallery: () -> Unit, onKnown: (Food) -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.add_food), fontSize = 20.sp)
            MealPicker(meal, onMeal)
            Button(onCamera, Modifier.fillMaxWidth()) { Text(stringResource(R.string.add_camera)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onGallery, Modifier.weight(1f)) { Text(stringResource(R.string.add_gallery)) }
                FilledTonalButton(onType, Modifier.weight(1f)) { Text(stringResource(R.string.add_type)) }
            }
            val known = remember { Core.known("", 5) }
            if (known.isNotEmpty()) {
                Text(stringResource(R.string.known), color = Palette.muted, fontSize = 13.sp)
                Column { known.forEach { f -> KnownRow(f) { onKnown(f) } } }
            }
        }
    }

/** A food eaten before. One tap uses it with the same portion. */
@Composable
private fun KnownRow(food: Food, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(food.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            (food.grams?.let { stringResource(R.string.grams, it.short()) } ?: "") + stringResource(R.string.kcal_value, food.kcal.whole()),
            Modifier.padding(start = 12.dp), color = Palette.muted, fontSize = 13.sp,
        )
    }

@Composable
fun ExerciseDialog(current: Exercise, health: HealthState, countable: Boolean, onCount: () -> Unit, onConnect: () -> Unit, onDismiss: () -> Unit, onSave: (Double) -> Unit) {
    var text by remember { mutableStateOf(if (current.manual > 0) current.manual.field() else "") }
    AlertDialog(
        onDismiss,
        confirmButton = { TextButton({ onSave(parse(text) ?: 0.0) }, enabled = text.isBlank() || parse(text) != null) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.exercise_title), fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (countable) {
                    Text(stringResource(R.string.health_why), color = Palette.muted)
                    Button(onCount, Modifier.fillMaxWidth()) { Text(stringResource(R.string.health_count)) }
                } else {
                    Text(stringResource(R.string.health_steps, (current.steps ?: 0.0).short()), color = Palette.accent, fontSize = 20.sp)
                    Text(
                        stringResource(if (current.estimated || current.synced == 0.0) R.string.health_estimate else R.string.health_kcal, current.synced.short()),
                        color = Palette.muted,
                    )
                    Text(stringResource(R.string.health_twice), color = Palette.muted, fontSize = 13.sp)
                }
                if (health == HealthState.DISCONNECTED) TextButton(onConnect) { Text(stringResource(R.string.health_connect)) }
                NumberField(stringResource(R.string.exercise_manual), text) { text = it }
            }
        },
    )
}

/** Changing the weight of an existing food rescales everything else. */
@Composable
fun FoodForm(
    food: Food?, meal: Int?, onMeal: (Int) -> Unit, onSave: (Food) -> Unit, onCancel: () -> Unit,
    onDelete: (() -> Unit)?, onEstimate: ((String, Double?) -> Unit)?,
) {
    var name by remember { mutableStateOf(food?.name ?: "") }
    var grams by remember { mutableStateOf(food?.grams.field()) }
    var kcal by remember { mutableStateOf(food?.kcal.field()) }
    var protein by remember { mutableStateOf(food?.protein.field()) }
    var carbs by remember { mutableStateOf(food?.carbs.field()) }
    var fat by remember { mutableStateOf(food?.fat.field()) }
    var times by remember { mutableStateOf<Double?>(null) }
    var picked by remember { mutableStateOf(false) }
    // Fills in every number at once. [base] is what the weight and the portion buttons start from.
    var base by remember { mutableStateOf(food) }
    fun show(f: Food) {
        kcal = f.kcal.field(); protein = f.protein.field(); carbs = f.carbs.field(); fat = f.fat.field()
    }
    val optional = listOf(grams, protein, carbs, fat)
    val valid = name.isNotBlank() && parse(kcal) != null && optional.all { it.isBlank() || parse(it) != null }

    Page(food?.name ?: stringResource(R.string.add_food)) {
        meal?.let { MealPicker(it, onMeal) }
        Card {
            OutlinedTextField(name, { name = it; picked = false }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.food)) }, singleLine = true)
            // Typing a name offers foods eaten before, which saves asking the AI again.
            val known = remember(name, picked) { if (food == null && !picked && name.trim().length >= 2) Core.known(name, 4) else emptyList() }
            AnimatedVisibility(known.isNotEmpty()) {
                Column { known.forEach { f -> KnownRow(f) { name = f.name; grams = f.grams.field(); show(f); base = f; times = null; picked = true } } }
            }
            base?.let { b ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.5 to "½", 1.0 to "1", 1.5 to "1½", 2.0 to "2").forEach { (n, label) ->
                        FilterChip(times == n, { times = n; Core.portion(b, n).let { grams = it.grams.field(); show(it) } }, { Text("$label×") })
                    }
                }
            }
            NumberField(stringResource(R.string.weight), grams) { text ->
                grams = text
                val g = parse(text)
                times = null
                base?.let { if (it.grams != null && g != null && g > 0) show(Core.scale(it, g)) }
            }
            onEstimate?.let {
                FilledTonalButton({ it(name, parse(grams)) }, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { Text(stringResource(R.string.estimate)) }
            }
            NumberField(stringResource(R.string.calories), kcal) { kcal = it }
            NumberField(stringResource(R.string.protein), protein) { protein = it }
            NumberField(stringResource(R.string.carbs), carbs) { carbs = it }
            NumberField(stringResource(R.string.fat), fat) { fat = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(modifier = Modifier.weight(1f), onClick = {
                onSave(Food(name, parse(grams), parse(kcal) ?: 0.0, parse(protein) ?: 0.0, parse(carbs) ?: 0.0, parse(fat) ?: 0.0))
            }, enabled = valid) { Text(stringResource(R.string.save)) }
            TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
            onDelete?.let { TextButton(it, colors = ButtonDefaults.textButtonColors(contentColor = Palette.over)) { Text(stringResource(R.string.delete)) } }
        }
    }
}

/** The photo the estimate is about, cropped to leave room for the list. Tapping shows all of it. */
@Composable
private fun Photo(photo: Bitmap) {
    var whole by rememberSaveable { mutableStateOf(false) }
    val image = remember(photo) { photo.asImageBitmap() }
    Image(
        image, stringResource(R.string.photo),
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { whole = !whole }.animateContentSize()
            .then(if (whole) Modifier.aspectRatio(photo.width.toFloat() / photo.height) else Modifier.height(200.dp)),
        contentScale = ContentScale.Crop,
    )
}

@Composable
fun ReviewScreen(result: AiResult, photo: Bitmap?, meal: Int, onMeal: (Int) -> Unit, onEdit: (Int) -> Unit, onAdd: () -> Unit, onCancel: () -> Unit) {
    val foods = result.items
    val total = Food(stringResource(R.string.total), null, foods.sumOf { it.kcal }, foods.sumOf { it.protein }, foods.sumOf { it.carbs }, foods.sumOf { it.fat })
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            Page(stringResource(R.string.ai_estimate)) {
                photo?.let { Photo(it) }
                MealPicker(meal, onMeal)
                Card {
                    Text(stringResource(R.string.tap_to_fix), color = Palette.muted, fontSize = 13.sp)
                    if (result.skipped.isNotEmpty()) Text(stringResource(R.string.skipped, result.skipped.joinToString()), color = Palette.over)
                    result.notes.forEach { Text(it, color = Palette.muted, fontSize = 13.sp) }
                    if (result.cutOff) Text(stringResource(R.string.cut_off), color = Palette.over)
                    Column { foods.forEachIndexed { i, f -> FoodRow(f) { onEdit(i) } } }
                }
            }
        }
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
            Text(total.name + ": " + total.summary())
            if (total.protein > 0) Text(
                stringResource(R.string.fat_to_protein) + ": " + stringResource(R.string.g, "%.2f".format(total.fat / total.protein)),
                color = Palette.muted, fontSize = 13.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onAdd, Modifier.weight(1f).height(52.dp)) { Text(stringResource(R.string.add_to_log), fontSize = 16.sp) }
                TextButton(onCancel, Modifier.height(52.dp)) { Text(stringResource(R.string.discard)) }
            }
        }
    }
}

@Composable
fun SettingsScreen(goals: Goals, hasKey: Boolean, onPlan: () -> Unit, onExport: () -> Unit, onCancel: () -> Unit, onSave: (Goals, String) -> Unit) {
    var maintenance by remember { mutableStateOf(goals.maintenance.field()) }
    var target by remember { mutableStateOf(goals.target.field()) }
    var key by remember { mutableStateOf("") }
    Page(stringResource(R.string.settings)) {
        UpdateCard()
        Card { LanguageBar() }
        Card {
            Text(stringResource(R.string.goals))
            FilledTonalButton(onPlan, Modifier.fillMaxWidth()) { Text(stringResource(R.string.calculate)) }
            NumberField(stringResource(R.string.eat_per_day), target) { target = it }
            NumberField(stringResource(R.string.burn_per_day), maintenance) { maintenance = it }
            // Typos here quietly break the deficit, so point them out.
            val low = listOf(maintenance, target).mapNotNull(::parse).any { it < 1000 }
            Text(
                stringResource(if (low) R.string.goals_low else R.string.health_twice),
                color = if (low) Palette.carbs else Palette.muted, fontSize = 13.sp,
            )
        }
        Card { KeyField(hasKey, key) { key = it } }
        Card {
            Text(stringResource(R.string.export_info), color = Palette.muted, fontSize = 13.sp)
            FilledTonalButton(onExport, Modifier.fillMaxWidth()) { Text(stringResource(R.string.export)) }
        }
        LegalCard()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                { onSave(Goals(parse(maintenance), parse(target)), key) },
                enabled = listOf(maintenance, target).all { it.isBlank() || parse(it) != null },
            ) { Text(stringResource(R.string.save)) }
            TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
        }
        Text(stringResource(R.string.disclaimer), Modifier.padding(4.dp), color = Palette.muted, fontSize = 12.sp)
    }
}

@Composable
fun KeyField(hasKey: Boolean, key: String, onKey: (String) -> Unit) {
    val links = LocalUriHandler.current
    var shown by remember { mutableStateOf(false) }
    Text(stringResource(R.string.key_info), color = Palette.muted, fontSize = 13.sp)
    OutlinedTextField(
        key, onKey, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(stringResource(if (hasKey) R.string.key_saved else R.string.key)) },
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton({ shown = !shown }) {
                Icon(painterResource(if (shown) R.drawable.ic_hide else R.drawable.ic_show), stringResource(if (shown) R.string.key_hide else R.string.key_show))
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    if (!hasKey) TextButton({ runCatching { links.openUri("https://aistudio.google.com/apikey") } }) { Text(stringResource(R.string.key_get)) }
}

/** Covers the screen while the AI works, so the wait shows what is going on. */
@Composable
fun AskingScreen(photo: Bitmap?, onCancel: () -> Unit) {
    BackHandler(onBack = onCancel)
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); seconds++ } }
    val move by rememberInfiniteTransition(label = "scan").animateFloat(0f, 1f, infiniteRepeatable(tween(1_300), RepeatMode.Reverse), label = "scan")
    Column(
        // Takes all touches, so nothing underneath can be pressed.
        Modifier.fillMaxSize().background(Palette.background).clickable(remember { MutableInteractionSource() }, null) {}.padding(24.dp),
        Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        val shape = RoundedCornerShape(24.dp)
        if (photo != null) Image(
            photo.asImageBitmap(), null,
            Modifier.weight(1f, fill = false).clip(shape).drawWithContent {
                drawContent()
                val band = size.height * 0.25f
                val y = (size.height + band) * move - band
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.accent.copy(alpha = 0.45f)), y, y + band), Offset(0f, y), Size(size.width, band))
            },
            contentScale = ContentScale.Fit,
        ) else CircularProgressIndicator()
        // The app really does start more models after a few seconds.
        Crossfade(if (seconds < 9) R.string.asking else if (seconds < 20) R.string.asking_slow else R.string.asking_long, label = "status") {
            Text(stringResource(it), Modifier.fillMaxWidth(), fontSize = 18.sp, textAlign = TextAlign.Center)
        }
        TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
fun LanguageBar(showTitle: Boolean = true) {
    val activity = LocalContext.current as Activity
    val turkish = isTurkish()
    if (showTitle) Text(stringResource(R.string.language))
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf("en" to "English", "tr" to "Türkçe").forEachIndexed { i, (tag, label) ->
            SegmentedButton(
                selected = turkish == (tag == "tr"),
                onClick = { if (turkish != (tag == "tr")) Language.set(activity, tag) },
                shape = SegmentedButtonDefaults.itemShape(i, 2),
            ) { Text(label) }
        }
    }
}
