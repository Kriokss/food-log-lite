package app.foodlog

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

@Composable
private fun shortDate(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("d MMM", LocalConfiguration.current.locales[0]))

@Composable
fun ProgressScreen(days: Int, onDays: (Int) -> Unit, load: @Composable (List<LocalDate>) -> Progress, onDay: (LocalDate) -> Unit, onWeight: () -> Unit) {
    val today = LocalDate.now()
    val dates = List(days) { today.minusDays(days - 1L - it) }
    val p = load(dates)
    Page(stringResource(R.string.progress)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(7, 30).forEachIndexed { i, n ->
                SegmentedButton(days == n, { onDays(n) }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(stringResource(R.string.last_days, n)) }
            }
        }
        Card {
            Text(stringResource(R.string.calories_title), color = Palette.muted)
            if (p.logged == 0) Text(stringResource(R.string.progress_empty), Modifier.padding(vertical = 24.dp))
            else Bars(dates, p, onDay)
        }
        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
            Stat(stringResource(R.string.average), p.average?.let { stringResource(R.string.kcal_value, it.whole()) }, Modifier.weight(1f))
            Stat(stringResource(R.string.average_protein), p.averageProtein?.let { stringResource(R.string.g, it.whole()) }, Modifier.weight(1f))
        }
        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
            Stat(stringResource(R.string.streak), pluralStringResource(R.plurals.days, p.streak, p.streak), Modifier.weight(1f))
            Stat(stringResource(R.string.logged), stringResource(R.string.of_days, p.logged, days), Modifier.weight(1f))
        }
        Card(Modifier.animateContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.weight_title), color = Palette.muted)
                    p.weights.lastOrNull()?.let { last ->
                        Text(stringResource(R.string.kg, last.kg.short()), fontSize = 24.sp, fontWeight = FontWeight.Medium)
                        val change = last.kg - p.weights.first().kg
                        if (p.weights.size > 1) Text(
                            stringResource(R.string.weight_change, (if (change > 0) "+" else "") + change.short(), shortDate(LocalDate.parse(p.weights.first().date))),
                            color = Palette.muted, fontSize = 13.sp,
                        )
                    }
                }
                FilledTonalButton(onWeight) { Text(stringResource(R.string.weight_add)) }
            }
            if (p.weights.size > 1) WeightLine(p.weights)
            else Text(stringResource(R.string.weight_empty), color = Palette.muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Stat(label: String, value: String?, modifier: Modifier) =
    Surface(modifier.fillMaxHeight(), RoundedCornerShape(20.dp), Palette.card) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
            Text(value ?: "–", fontSize = 20.sp, fontWeight = FontWeight.Medium)
            Text(label, color = Palette.muted, fontSize = 13.sp)
        }
    }

/** One bar per day with the target as a dashed line. Tapping a bar opens that day. */
@Composable
private fun Bars(dates: List<LocalDate>, p: Progress, onDay: (LocalDate) -> Unit) {
    val top = maxOf(p.kcal.max(), p.target ?: 0.0) * 1.08
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val grow by animateFloatAsState(if (shown) 1f else 0f, tween(600), label = "bars")
    Row(
        Modifier.fillMaxWidth().height(150.dp).drawWithContent {
            drawContent()
            p.target?.let {
                val y = size.height * (1 - it / top).toFloat()
                drawLine(Palette.muted, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)))
            }
        },
        Arrangement.spacedBy(if (dates.size > 7) 3.dp else 10.dp), Alignment.Bottom,
    ) {
        dates.forEachIndexed { i, d ->
            val kcal = p.kcal[i]
            val over = p.target != null && kcal > p.target
            val label = shortDate(d) + ": " + stringResource(R.string.kcal_value, kcal.whole())
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp)).clickable { onDay(d) }.semantics { contentDescription = label },
                Alignment.BottomCenter,
            ) {
                Box(
                    Modifier.fillMaxWidth().fillMaxHeight(if (kcal > 0) ((kcal / top).toFloat() * grow).coerceIn(0.02f, 1f) else 0.02f)
                        .clip(RoundedCornerShape(6.dp)).background(if (kcal <= 0) Palette.raised else if (over) Palette.over else Palette.accent),
                )
            }
        }
    }
    Row {
        if (dates.size <= 7) dates.forEach {
            Text(it.dayOfMonth.toString(), Modifier.weight(1f), color = Palette.muted, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        } else {
            Text(shortDate(dates.first()), Modifier.weight(1f), color = Palette.muted, fontSize = 12.sp)
            Text(shortDate(dates.last()), color = Palette.muted, fontSize = 12.sp)
        }
    }
    p.target?.let { Text(stringResource(R.string.dashed_target, it.whole()), color = Palette.muted, fontSize = 12.sp) }
}

@Composable
private fun WeightLine(weights: List<Weight>) {
    val days = weights.map { LocalDate.parse(it.date) }
    val span = ChronoUnit.DAYS.between(days.first(), days.last()).coerceAtLeast(1).toFloat()
    val low = weights.minOf { it.kg }
    val range = (weights.maxOf { it.kg } - low).coerceAtLeast(1.0)
    Canvas(Modifier.fillMaxWidth().height(90.dp).padding(6.dp)) {
        val points = weights.mapIndexed { i, w ->
            Offset(size.width * ChronoUnit.DAYS.between(days.first(), days[i]) / span, size.height * (1 - (w.kg - low) / range).toFloat())
        }
        val path = Path().apply { points.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
        drawPath(path, Palette.protein, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        points.forEach { drawCircle(Palette.protein, 4.dp.toPx(), it) }
    }
}

@Composable
fun WeightDialog(current: Double?, onDismiss: () -> Unit, onSave: (Double) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismiss,
        confirmButton = { TextButton({ parse(text)?.let(onSave) }, enabled = parse(text) != null) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.weight_today), fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(stringResource(R.string.weight_kg), text) { text = it }
                current?.let { Text(stringResource(R.string.weight_last, it.short()), color = Palette.muted, fontSize = 13.sp) }
            }
        },
    )
}
