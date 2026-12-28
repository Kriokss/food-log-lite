package app.foodlog

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Raise after an important change to the texts, so the app asks again. */
private const val TERMS_VERSION = 1

private enum class LegalText(val title: Int, val file: Int) {
    TERMS(R.string.legal_terms, R.raw.terms),
    PRIVACY(R.string.legal_privacy, R.raw.privacy),
    LICENSES(R.string.legal_licenses, R.raw.licenses),
}

/** Shows the app only after the user agreement is accepted. */
@Composable
fun AgreementGate(app: @Composable () -> Unit) {
    val prefs = LocalContext.current.getSharedPreferences("app", Context.MODE_PRIVATE)
    var accepted by remember { mutableStateOf(prefs.getInt("terms", 0) >= TERMS_VERSION) }
    if (accepted) app() else Agreement {
        prefs.edit().putInt("terms", TERMS_VERSION).apply()
        accepted = true
    }
}

@Composable
private fun Agreement(onAccept: () -> Unit) {
    var checked by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(20.dp), Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
            LanguageBar(showTitle = false)
            Text(stringResource(R.string.legal_title), fontSize = 24.sp, fontWeight = FontWeight.Medium)
            Card {
                listOf(R.string.legal_medical, R.string.legal_data, R.string.legal_google).forEach { Text(stringResource(it)) }
            }
            LegalButtons(listOf(LegalText.TERMS, LegalText.PRIVACY))
        }
        Row(
            Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) { checked = it }.padding(vertical = 8.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Checkbox(checked, null)
            Text(stringResource(R.string.legal_accept), Modifier.weight(1f))
        }
        Button(onAccept, Modifier.fillMaxWidth().height(52.dp), enabled = checked) { Text(stringResource(R.string.next), fontSize = 16.sp) }
    }
}

/** The card in Settings. */
@Composable
fun LegalCard() = Card {
    Text(stringResource(R.string.legal))
    LegalButtons(LegalText.entries)
    Text("© 2026 Kriokss", color = Palette.muted, fontSize = 13.sp)
}

@Composable
private fun LegalButtons(texts: List<LegalText>) {
    var open by rememberSaveable { mutableStateOf<LegalText?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        texts.forEach { text -> FilledTonalButton({ open = text }, Modifier.fillMaxWidth()) { Text(stringResource(text.title)) } }
    }
    open?.let { text -> Dialog({ open = null }, DialogProperties(usePlatformDefaultWidth = false)) { Document(text) { open = null } } }
}

/** Draws the few Markdown marks the legal texts use. */
@Composable
private fun Document(text: LegalText, onClose: () -> Unit) {
    val context = LocalContext.current
    val lines = remember(text, isTurkish()) {
        context.resources.openRawResource(text.file).bufferedReader().use { unwrapped(it.readLines()) }
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp)) {
            SelectionContainer(Modifier.weight(1f)) {
                LazyColumn(contentPadding = PaddingValues(vertical = 20.dp)) {
                    items(lines) { line ->
                        when {
                            line.startsWith("# ") -> Text(line.drop(2), fontSize = 24.sp, fontWeight = FontWeight.Medium)
                            line.startsWith("## ") -> Text(line.drop(3), Modifier.padding(top = 8.dp), fontSize = 18.sp, fontWeight = FontWeight.Medium)
                            line.startsWith("- ") -> Row(Modifier.padding(vertical = 3.dp), Arrangement.spacedBy(8.dp)) {
                                Text("•", color = Palette.muted)
                                Text(linked(line.drop(2)))
                            }
                            line.isBlank() -> Spacer(Modifier.height(10.dp))
                            else -> Text(linked(line))
                        }
                    }
                }
            }
            Button(onClose, Modifier.fillMaxWidth().padding(vertical = 12.dp).height(52.dp)) { Text(stringResource(R.string.close)) }
        }
    }
}

/** Licence texts between ``` marks are cut at 80 letters. Joins them, so they fit any screen. */
private fun unwrapped(lines: List<String>) = buildList<String> {
    var fenced = false
    var open = false
    for (line in lines) when {
        line.startsWith("```") -> { fenced = !fenced; open = false }
        fenced && line.isNotBlank() && open -> add(removeAt(lastIndex) + " " + line.trim())
        else -> { add(if (fenced) line.trim() else line); open = fenced && line.isNotBlank() }
    }
}

private val webAddress = Regex("https?://\\S+")

/** Makes web addresses tappable. */
private fun linked(line: String) = buildAnnotatedString {
    var from = 0
    for (match in webAddress.findAll(line)) {
        append(line.substring(from, match.range.first))
        withLink(LinkAnnotation.Url(match.value, TextLinkStyles(SpanStyle(Palette.accent)))) { append(match.value) }
        from = match.range.last + 1
    }
    append(line.substring(from))
}
