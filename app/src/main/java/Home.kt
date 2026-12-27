package app.foodlog

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

val mealNames = listOf(R.string.breakfast, R.string.lunch, R.string.dinner, R.string.snacks)

fun Double.short(): String = if (abs(this - roundToInt()) < 0.05) roundToInt().toString() else "%.1f".format(this)
fun Double.whole() = roundToInt().toString()

/** Runs from the old number to the new one, starting at zero when [fromZero]. */
@Composable
fun animated(value: Double, fromZero: Boolean = true): Float {
    var started by remember { mutableStateOf(!fromZero) }
    LaunchedEffect(Unit) { started = true }
    return animateFloatAsState(if (started) value.toFloat() else 0f, tween(700), label = "number").value
}

@Composable
fun counting(value: Double, fromZero: Boolean = true) = animated(value, fromZero).toDouble().whole()

@Composable
fun HomeScreen(
    day: Day, yesterday: Day, date: LocalDate, scroll: ScrollState, fresh: Boolean, totals: @Composable (List<LocalDate>) -> List<Double>,
    onDate: (LocalDate) -> Unit, onPickDate: () -> Unit, onAdd: (Int?) -> Unit, onOpen: (Entry) -> Unit, onSettings: () -> Unit,
    onExercise: () -> Unit, onCamera: () -> Unit, onType: () -> Unit, onRepeat: (Int, List<Food>) -> Unit,
) {
    val current by rememberUpdatedState(date)
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll)
            // Swiping sideways goes to the next or previous day.
            .pointerInput(Unit) {
                var moved = 0f
                detectHorizontalDragGestures(
                    onDragStart = { moved = 0f },
                    onDragEnd = { if (abs(moved) > 72.dp.toPx()) onDate(current.plusDays(if (moved < 0) 1 else -1)) },
                ) { _, by -> moved += by }
            }
            .padding(horizontal = 12.dp).padding(bottom = 24.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Header(date, onPickDate, onSettings)
        Card {
            WeekStrip(date, day.goals.target, totals, onDate)
            CalorieArc(day.meals.map { it.kcal }, day.goals.target?.let { it + day.exercise.total }, day.remaining, fromZero = fresh)
            if (day.goals.target == null) Text(
                stringResource(R.string.set_target), Modifier.fillMaxWidth(), color = Palette.muted, fontSize = 13.sp, textAlign = TextAlign.Center,
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Pill(stringResource(R.string.target), day.goals.target?.whole() ?: stringResource(R.string.set), Modifier.weight(1f), onSettings)
                Text("−", color = Palette.muted, modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp))
                Pill(stringResource(R.string.diet), counting(day.kcal, fresh), Modifier.weight(1f))
                Text("+", color = Palette.muted, modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp))
                Pill(stringResource(R.string.exercise), counting(day.exercise.total, fresh), Modifier.weight(1f), onExercise)
            }
        }
        AnimatedVisibility(day.kcal == 0.0 && day.meals.all { it.entries.isEmpty() }) {
            Card {
                Text(stringResource(if (date == LocalDate.now()) R.string.empty_today else R.string.empty_day), fontSize = 18.sp)
                Text(stringResource(R.string.empty_hint), color = Palette.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onCamera, Modifier.weight(1f)) { Text(stringResource(R.string.add_camera)) }
                    FilledTonalButton(onType, Modifier.weight(1f)) { Text(stringResource(R.string.add_type)) }
                }
            }
        }
        // Nothing to compare yet on an empty day.
        AnimatedVisibility(day.kcal > 0) {
            Card {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MacroBar(R.string.carbs_short, day.grams.carbs, day.macroTargets?.carbs, day.percent.carbs, Palette.carbs, Modifier.weight(1f))
                    MacroBar(R.string.protein_short, day.grams.protein, day.macroTargets?.protein, day.percent.protein, Palette.protein, Modifier.weight(1f))
                    MacroBar(R.string.fat_short, day.grams.fat, day.macroTargets?.fat, day.percent.fat, Palette.fat, Modifier.weight(1f))
                }
                day.fatToProtein?.let { Line(R.string.fat_to_protein, stringResource(R.string.g, "%.2f".format(it))) }
                val deficit = day.deficit
                if (deficit == null) Text(stringResource(R.string.set_burned), color = Palette.muted, fontSize = 13.sp)
                else Line(
                    if (deficit >= 0) R.string.deficit else R.string.surplus, stringResource(R.string.kcal_value, abs(deficit).whole()),
                    if (deficit >= 0) Palette.accent else Palette.over,
                )
            }
        }
        AnimatedContent(
            Triple(date, day.meals, yesterday.meals), contentKey = { it.first }, label = "day",
            transitionSpec = {
                val way = if (targetState.first > initialState.first) 1 else -1
                (slideInHorizontally(tween(260)) { it / 3 * way } + fadeIn(tween(260))) togetherWith (slideOutHorizontally(tween(200)) { -it / 3 * way } + fadeOut(tween(160)))
            },
        ) { (_, meals, before) ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                meals.forEachIndexed { i, meal -> MealCard(i, meal, before[i], { onAdd(i) }, onOpen) { onRepeat(i, before[i].entries.map { it.food }) } }
            }
        }
    }
}

@Composable
private fun Header(date: LocalDate, onPickDate: () -> Unit, onSettings: () -> Unit) {
    val format = DateTimeFormatter.ofPattern("d MMMM yyyy", LocalConfiguration.current.locales[0])
    Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(
            Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).clickable(onClick = onPickDate).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.app_name), fontSize = 20.sp)
            Text(date.format(format) + "  ▾", color = Palette.muted, fontSize = 13.sp)
        }
        TextButton(onSettings, Modifier.align(Alignment.CenterEnd)) { Text(stringResource(R.string.settings)) }
    }
}

/** The last seven days, or the week ending on [date] when looking further back or ahead. */
@Composable
private fun WeekStrip(date: LocalDate, target: Double?, totals: @Composable (List<LocalDate>) -> List<Double>, onDate: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    val last = if (date > today || date <= today.minusDays(7)) date else today
    val days = List(7) { last.minusDays(6L - it) }
    val eaten = totals(days)
    Row {
        days.forEachIndexed { i, d ->
            val selected = d == date
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (selected) Palette.raised else Color.Transparent)
                    .clickable { onDate(d) }.padding(vertical = 8.dp),
                Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
            ) {
                Text(d.dayOfMonth.toString(), color = if (selected) Palette.accent else Palette.muted)
                Canvas(Modifier.size(24.dp)) {
                    val width = 5.dp.toPx()
                    val area = Size(size.width - width, size.height - width)
                    val at = Offset(width / 2, width / 2)
                    drawArc(if (selected) Palette.card else Palette.raised, 0f, 360f, false, at, area, style = Stroke(width))
                    // Without a target there is no fraction to show, so just mark days with food.
                    val part = if (target != null) eaten[i] / target else if (eaten[i] > 0) 1.0 else 0.0
                    if (part > 0) drawArc(if (target != null && part > 1) Palette.over else Palette.accent, -90f, 360f * part.coerceAtMost(1.0).toFloat(), false, at, area, style = Stroke(width))
                }
            }
        }
    }
}

/**
 * [meals] = calories per meal, [budget] = calories allowed today, [left] = what remains of them.
 * Without a budget the arc is full and only shows how the meals compare.
 */
@Composable
fun CalorieArc(meals: List<Double>, budget: Double?, left: Double?, modifier: Modifier = Modifier, fromZero: Boolean = true) {
    val over = left != null && left < 0
    val parts = meals.map { animated(it, fromZero) }
    val eaten = parts.sum()
    BoxWithConstraints(modifier.fillMaxWidth(), Alignment.BottomCenter) {
        // The text grows and shrinks with the arc, not with the phone's text size, so it always fits inside.
        val scale = (maxWidth * 0.82f / 280.dp).coerceAtMost(1.15f)
        @Composable fun size(dp: Float) = with(LocalDensity.current) { (dp * scale).dp.toSp() }
        Canvas(Modifier.fillMaxWidth(0.82f).aspectRatio(1.85f)) {
            val width = 14.dp.toPx()
            val area = Size(size.width - width, (size.width - width))
            val at = Offset(width / 2, width / 2)
            val style = Stroke(width, cap = StrokeCap.Round)
            drawArc(Palette.raised, 180f, 180f, false, at, area, style = style)
            if (eaten > 0.5f) {
                // Longest arc first, so each earlier meal sits on top with a round end.
                val filled = if (budget == null) 180f else 180f * (eaten / budget.toFloat()).coerceAtMost(1f)
                var sum = eaten
                parts.indices.reversed().forEach { i ->
                    if (parts[i] > 0.5f) drawArc(Palette.meals[i], 180f, filled * (sum / eaten).coerceIn(0f, 1f), false, at, area, style = style)
                    sum -= parts[i]
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(if (left == null) R.string.eaten_big else if (over) R.string.over else R.string.remaining), color = Palette.muted, fontSize = size(15f), lineHeight = size(20f))
            Text(counting(abs(left ?: meals.sum()), fromZero), fontSize = size(48f), lineHeight = size(54f), fontWeight = FontWeight.Medium, color = if (over) Palette.over else Palette.accent)
            Text(stringResource(R.string.kcal), color = Palette.muted, fontSize = size(15f), lineHeight = size(20f))
        }
    }
}

@Composable
private fun Pill(label: String, value: String, modifier: Modifier, onClick: (() -> Unit)? = null) =
    Column(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Text(label, color = Palette.muted, fontSize = 13.sp, maxLines = 1)
        Text(
            value, textAlign = TextAlign.Center, maxLines = 1,
            color = if (onClick != null) Palette.accent else Palette.text,
            modifier = Modifier.fillMaxWidth().clip(CircleShape).background(Palette.raised)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 8.dp),
        )
    }

@Composable
private fun MacroBar(label: Int, grams: Double, target: Double?, percent: Double, color: Color, modifier: Modifier) =
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        Text(stringResource(label), color = Palette.muted, fontSize = 13.sp, maxLines = 1)
        // With a target the bar shows progress towards it, otherwise the share of calories.
        val part = if (target != null) grams / target else percent / 100
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Palette.raised)) {
            Box(Modifier.fillMaxWidth(animated(part.coerceIn(0.0, 1.0))).fillMaxHeight().clip(CircleShape).background(color))
        }
        Text(
            if (target != null) stringResource(R.string.of_g, grams.whole(), target.whole()) else stringResource(R.string.g, grams.whole()),
            fontSize = 14.sp, maxLines = 1,
        )
        Text(stringResource(R.string.percent, percent.roundToInt()), color = Palette.muted, fontSize = 12.sp)
    }

@Composable
private fun Line(label: Int, value: String, color: Color = Palette.text) = Row {
    Text(stringResource(label), color = Palette.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
    Text(value, color = color, fontSize = 14.sp)
}

@Composable
private fun MealCard(index: Int, meal: Meal, before: Meal, onAdd: () -> Unit, onOpen: (Entry) -> Unit, onRepeat: () -> Unit) = Card(Modifier.animateContentSize()) {
    val name = stringResource(mealNames[index])
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, fontSize = 18.sp)
                Box(Modifier.size(10.dp).clip(CircleShape).background(Palette.meals[index]))
            }
            meal.target?.let { Text(stringResource(R.string.meal_target, it.whole()), color = Palette.muted, fontSize = 13.sp) }
        }
        Text(stringResource(R.string.kcal_value, meal.kcal.whole()), color = if (meal.kcal > 0) Palette.text else Palette.muted)
        val add = stringResource(R.string.add_food) + ": " + name
        Spacer(Modifier.width(8.dp))
        IconButton(onAdd, Modifier.size(40.dp).semantics { contentDescription = add }) { Text("+", color = Palette.accent, fontSize = 24.sp) }
    }
    if (meal.entries.isNotEmpty()) Column {
        meal.entries.forEach { FoodRow(it.food) { onOpen(it) } }
    } else if (before.entries.isNotEmpty()) TextButton(onRepeat, contentPadding = PaddingValues(0.dp)) {
        Text(stringResource(R.string.repeat, before.entries.joinToString { it.food.name }, before.kcal.whole()), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun FoodRow(food: Food, onClick: () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(food.name)
        Text(food.summary(), color = Palette.muted, fontSize = 13.sp)
    }

@Composable
fun Food.summary() = (grams?.let { stringResource(R.string.grams, it.short()) } ?: "") +
    stringResource(R.string.summary, kcal.whole(), protein.short(), carbs.short(), fat.short())

/** Bottom bar: the two main screens with the add button between them. */
@Composable
fun BottomBar(onProgress: Boolean, onHome: () -> Unit, onAdd: () -> Unit, onOpenProgress: () -> Unit) =
    Row(Modifier.fillMaxWidth().background(Palette.background).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Tab(R.drawable.ic_today, R.string.day, !onProgress, onHome)
        val add = stringResource(R.string.add_food)
        FloatingActionButton(onAdd, Modifier.semantics { contentDescription = add }, CircleShape, Palette.accent, Palette.onAccent) { Text("+", fontSize = 32.sp) }
        Tab(R.drawable.ic_progress, R.string.progress, onProgress, onOpenProgress)
    }

@Composable
private fun RowScope.Tab(icon: Int, label: Int, selected: Boolean, onClick: () -> Unit) {
    val color by animateColorAsState(if (selected) Palette.accent else Palette.muted, label = "tab")
    Column(
        Modifier.weight(1f).padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp)).selectable(selected, role = Role.Tab, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(icon), null, tint = color)
        Text(stringResource(label), color = color, fontSize = 12.sp)
    }
}
