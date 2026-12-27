package app.foodlog

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate

private const val WELCOME = 0
private const val BODY = 1
private const val GOAL = 2
private const val RESULT = 3

/** Slides shown on first start, and again from Settings to redo the calculation. */
@Composable
fun Onboarding(
    start: Int, hasKey: Boolean, stepsOff: Boolean, onSteps: () -> Unit,
    onSkip: () -> Unit, onDone: (Profile, Double, String) -> Unit,
) {
    val saved = remember { Core.profile() }
    var male by rememberSaveable { mutableStateOf(saved.first?.male) }
    var year by rememberSaveable { mutableStateOf(saved.first?.birthYear?.toString() ?: "") }
    var height by rememberSaveable { mutableStateOf(saved.first?.height.field()) }
    var kg by rememberSaveable { mutableStateOf(saved.second.field()) }
    var activity by rememberSaveable { mutableIntStateOf(saved.first?.activity ?: 0) }
    var goal by rememberSaveable { mutableIntStateOf(saved.first?.goal ?: 0) }
    var key by remember { mutableStateOf("") }

    val pager = rememberPagerState(start) { 4 }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    fun go(page: Int) { focus.clearFocus(); scope.launch { pager.animateScrollToPage(page) } }

    val body = male?.let { m ->
        val y = year.toIntOrNull(); val h = parse(height); val w = parse(kg)
        if (y != null && h != null && w != null) Profile(m, y, h, activity, goal) to w else null
    }
    // The check itself lives in Rust, so a wrong number gives the reason to show.
    val plan = remember(body, isTurkish()) { body?.let { runCatching { Core.plan(it.first, it.second, LocalDate.now().year) } } }
    val ready = plan?.isSuccess == true
    val page = pager.currentPage

    BackHandler(page > start) { go(page - 1) }

    Column(Modifier.fillMaxSize().padding(bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Dots(page, Modifier.weight(1f))
            TextButton(onSkip) { Text(stringResource(if (start == WELCOME) R.string.skip else R.string.cancel)) }
        }
        // Swiping only works once the numbers are valid, otherwise the result slide would be empty.
        HorizontalPager(pager, Modifier.weight(1f).fadeBottom(), userScrollEnabled = ready, beyondViewportPageCount = 1) { p ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = FADE + 8.dp),
                Arrangement.spacedBy(16.dp),
            ) {
                when (p) {
                    WELCOME -> Welcome(page == WELCOME)
                    BODY -> {
                        Title(R.string.body_title, R.string.body_why)
                        Text(stringResource(R.string.sex), color = Palette.muted)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Choice(stringResource(R.string.female), null, male == false, Modifier.weight(1f)) { male = false }
                            Choice(stringResource(R.string.male), null, male == true, Modifier.weight(1f)) { male = true }
                        }
                        BodyField(R.string.birth_year, year, ImeAction.Next) { year = it.filter(Char::isDigit).take(4) }
                        BodyField(R.string.height, height, ImeAction.Next) { height = it }
                        BodyField(R.string.weight_kg, kg, ImeAction.Done) { kg = it }
                        // Only complain once every box is filled in.
                        val problem = plan?.exceptionOrNull()?.message?.takeIf { year.length == 4 }
                        AnimatedVisibility(problem != null) { Text(problem ?: "", color = Palette.over) }
                    }
                    GOAL -> {
                        Title(R.string.goal_title, null)
                        listOf(R.string.goal_lose, R.string.goal_keep, R.string.goal_gain).forEachIndexed { i, t ->
                            Choice(stringResource(t), null, goal == i) { goal = i }
                        }
                        Title(R.string.activity_title, R.string.activity_why)
                        listOf(
                            R.string.activity_sit to R.string.activity_sit_info, R.string.activity_stand to R.string.activity_stand_info,
                            R.string.activity_work to R.string.activity_work_info,
                        ).forEachIndexed { i, (t, info) -> Choice(stringResource(t), stringResource(info), activity == i) { activity = i } }
                    }
                    RESULT -> plan?.getOrNull()?.let { Result(it, page == RESULT, hasKey, key, { key = it }, stepsOff, onSteps) }
                }
            }
        }
        Row(Modifier.padding(horizontal = 20.dp).padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            if (page > start) TextButton({ go(page - 1) }, Modifier.height(52.dp)) { Text(stringResource(R.string.back)) }
            Button(
                { if (page == RESULT) body?.let { onDone(it.first, it.second, key) } else go(page + 1) },
                Modifier.weight(1f).height(52.dp), enabled = page == WELCOME || ready,
            ) { Text(stringResource(if (page == RESULT) R.string.start else R.string.next), fontSize = 16.sp) }
        }
    }
}

private val FADE = 32.dp

/** Lets the content fade out above the button instead of being cut off by it. */
private fun Modifier.fadeBottom() = drawWithContent {
    drawContent()
    val height = FADE.toPx()
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Palette.background), size.height - height, size.height), Offset(0f, size.height - height), Size(size.width, height))
}

@Composable
private fun Dots(page: Int, modifier: Modifier) = Row(modifier, Arrangement.spacedBy(6.dp)) {
    repeat(4) {
        val width by animateDpAsState(if (it == page) 24.dp else 8.dp, label = "dot")
        val color by animateColorAsState(if (it <= page) Palette.accent else Palette.raised, label = "dot")
        Box(Modifier.size(width, 8.dp).clip(CircleShape).background(color))
    }
}

@Composable
private fun Title(title: Int, why: Int?) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(stringResource(title), fontSize = 24.sp, fontWeight = FontWeight.Medium)
    why?.let { Text(stringResource(it), color = Palette.muted) }
}

@Composable
private fun Welcome(visible: Boolean) {
    LanguageBar(showTitle = false)
    // A sample day, drawn by the same code as the home screen.
    val meals = listOf(420.0, 610.0, 380.0, 120.0)
    Card {
        CalorieArc(if (visible) meals else List(4) { 0.0 }, 2000.0, 2000.0 - meals.sum(), Modifier.padding(vertical = 8.dp))
    }
    Title(R.string.welcome_title, null)
    listOf(R.string.welcome_photo, R.string.welcome_steps, R.string.welcome_private).forEachIndexed { i, text ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Sits next to the first line of the text.
            Box(Modifier.padding(top = 6.dp).size(10.dp).clip(CircleShape).background(Palette.meals[i]))
            Text(stringResource(text))
        }
    }
}

@Composable
private fun BodyField(label: Int, value: String, action: ImeAction, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) }, singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = action),
)

@Composable
private fun Choice(title: String, info: String?, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val border by animateColorAsState(if (selected) Palette.accent else Palette.raised, label = "border")
    val fill by animateColorAsState(if (selected) Palette.raised else Palette.card, label = "fill")
    Surface(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).selectable(selected, role = Role.RadioButton, onClick = onClick),
        RoundedCornerShape(16.dp), fill, border = BorderStroke(1.5.dp, border),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(title, color = if (selected) Palette.accent else Palette.text)
            info?.let { Text(it, color = Palette.muted, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun Result(plan: Plan, visible: Boolean, hasKey: Boolean, key: String, onKey: (String) -> Unit, stepsOff: Boolean, onSteps: () -> Unit) {
    Title(R.string.result_title, null)
    Card {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.result_target), color = Palette.muted)
            Text(counting(if (visible) plan.goals.target ?: 0.0 else 0.0), fontSize = 52.sp, lineHeight = 60.sp, fontWeight = FontWeight.Medium, color = Palette.accent)
            Text(stringResource(R.string.kcal), color = Palette.muted)
        }
        Text(
            stringResource(R.string.result_burn, (plan.goals.maintenance ?: 0.0).whole()),
            Modifier.fillMaxWidth(), color = Palette.muted, textAlign = TextAlign.Center,
        )
        plan.note?.let { Text(stringResource(if (it == "young") R.string.note_young else R.string.note_light), color = Palette.carbs) }
        Text(stringResource(R.string.disclaimer), color = Palette.muted, fontSize = 12.sp)
    }
    if (stepsOff) Card {
        Text(stringResource(R.string.health_why), color = Palette.muted)
        FilledTonalButton(onSteps, Modifier.fillMaxWidth()) { Text(stringResource(R.string.health_count)) }
    }
    if (!hasKey) Card { KeyField(false, key, onKey) }
}
