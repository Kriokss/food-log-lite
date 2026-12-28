package app.foodlog

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class Release(val version: String, val url: String, val size: Long, val sha256: String)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Latest : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val part: Float) : UpdateState
    /** Downloaded and checked, waiting for Android's install screen. */
    data class Ready(val release: Release, val file: File) : UpdateState
    /** [release] is null when even the check failed. */
    data class Failed(val release: Release?) : UpdateState
}

/** Looks for a newer version on the app's GitHub page and installs it. Android accepts it only if it is signed with the same key. */
object Update {
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    // Outlives the Settings screen, so a download goes on while the app is used.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set

    fun installed(c: Context): String = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"
    private fun numbers(version: String) = version.trimStart('v').substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }

    /** 1.10 is newer than 1.9. */
    private fun newer(version: String, than: String): Boolean {
        val a = numbers(version)
        val b = numbers(than)
        for (i in 0 until maxOf(a.size, b.size)) (a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }).let { if (it != 0) return it > 0 }
        return false
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 20_000
        setRequestProperty("User-Agent", "FoodLog/1.0 (Android)")
        if (responseCode != 200) throw IOException("GitHub answered $responseCode")
    }

    /** The newest release, or null when this version is the newest. */
    private suspend fun find(c: Context): Release? = withContext(Dispatchers.IO) {
        val installed = installed(c)
        val lite = installed.endsWith("-lite")
        val repo = if (lite) "food-log-lite" else "food-log"
        val apk = if (lite) "foodlog-lite.apk" else "foodlog.apk"
        val json = JSONObject(open("https://api.github.com/repos/Kriokss/$repo/releases/latest").inputStream.use { it.readBytes().decodeToString() })
        val version = json.getString("tag_name").trimStart('v')
        if (!newer(version, installed)) return@withContext null
        val assets = json.getJSONArray("assets")
        val asset = (0 until assets.length()).map(assets::getJSONObject).first { it.getString("name") == apk }
        val digest = asset.getString("digest")
        if (!digest.startsWith("sha256:")) throw IOException("No checksum")
        // Built here instead of taken from the reply, so it can only ever point to this page.
        Release(version, "https://github.com/Kriokss/$repo/releases/download/v$version/$apk", asset.getLong("size"), digest.removePrefix("sha256:"))
    }

    private fun folder(c: Context) = File(c.cacheDir, "update")
    private fun prefs(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun check(context: Context) {
        val c = context.applicationContext
        if (state is UpdateState.Checking || state is UpdateState.Downloading || state is UpdateState.Ready) return
        state = UpdateState.Checking
        scope.launch {
            state = try {
                val found = find(c)
                prefs(c).edit().putLong("update_checked", System.currentTimeMillis()).apply()
                if (found == null) UpdateState.Latest else UpdateState.Available(found)
            } catch (e: Exception) {
                Log.w("FoodLog", "Update check failed", e)
                UpdateState.Failed(null)
            }
        }
    }

    /** Once a day when the app opens. Tells about each version once and stays quiet when there is no internet. */
    suspend fun daily(context: Context, onFound: (Release) -> Unit) {
        val c = context.applicationContext
        val prefs = prefs(c)
        // The file of an update that is already installed is no longer needed.
        withContext(Dispatchers.IO) { folder(c).listFiles()?.filter { !newer(it.nameWithoutExtension, installed(c)) }?.forEach { it.delete() } }
        val since = System.currentTimeMillis() - prefs.getLong("update_checked", 0)
        if (state != UpdateState.Idle || since in 0 until DAY_MS) return
        val found = try {
            find(c)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        prefs.edit().putLong("update_checked", System.currentTimeMillis()).apply()
        if (found == null || state != UpdateState.Idle) return
        state = UpdateState.Available(found)
        if (prefs.getString("update_told", null) != found.version) {
            prefs.edit().putString("update_told", found.version).apply()
            onFound(found)
        }
    }

    fun download(context: Context, release: Release) {
        val c = context.applicationContext
        if (state is UpdateState.Downloading) return
        state = UpdateState.Downloading(release, 0f)
        scope.launch {
            state = try {
                val file = File(folder(c), "${release.version}.apk")
                withContext(Dispatchers.IO) {
                    if (!file.exists() || sha256(file) != release.sha256) fetch(release, file)
                }
                UpdateState.Ready(release, file)
            } catch (e: Exception) {
                Log.w("FoodLog", "Update download failed", e)
                UpdateState.Failed(release)
            }
            (state as? UpdateState.Ready)?.let { install(c, it.file) }
        }
    }

    private suspend fun fetch(release: Release, file: File) {
        val part = File(file.parentFile!!.apply { mkdirs() }, "download.part")
        open(release.url).inputStream.use { from ->
            part.outputStream().use { to ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                var shown = 0
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    to.write(buffer, 0, n)
                    done += n
                    val percent = (done * 100 / release.size).toInt()
                    if (percent != shown) {
                        shown = percent
                        withContext(Dispatchers.Main) { state = UpdateState.Downloading(release, percent.coerceAtMost(100) / 100f) }
                    }
                }
            }
        }
        if (sha256(part) != release.sha256) {
            part.delete()
            throw IOException("The download is damaged")
        }
        if (!part.renameTo(file)) throw IOException("Can't save the download")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /** Opens Android's own install screen, which asks before anything is installed. */
    fun install(context: Context, file: File) {
        if (!file.exists()) { state = UpdateState.Idle; return check(context) }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        } catch (e: Exception) {
            Log.w("FoodLog", "Can't open the installer", e)
        }
    }
}

@Composable
fun UpdateCard() = Card {
    val context = LocalContext.current
    LaunchedEffect(Unit) { if (Update.state == UpdateState.Idle) Update.check(context) }
    val state = Update.state
    Text(stringResource(R.string.update_title))
    Text(
        when (state) {
            UpdateState.Idle, UpdateState.Checking -> stringResource(R.string.update_checking)
            UpdateState.Latest -> stringResource(R.string.update_latest)
            is UpdateState.Available -> stringResource(R.string.update_found, state.release.version, state.release.size / 1_000_000.0)
            is UpdateState.Downloading -> stringResource(R.string.update_downloading, state.release.version)
            is UpdateState.Ready -> stringResource(R.string.update_ready, state.release.version)
            is UpdateState.Failed -> stringResource(R.string.update_failed)
        } + "\n" + stringResource(R.string.update_installed, Update.installed(context).substringBefore('-')),
        color = Palette.muted, fontSize = 13.sp,
    )
    if (state is UpdateState.Downloading) LinearProgressIndicator({ state.part }, Modifier.fillMaxWidth(), trackColor = Palette.raised)
    else FilledTonalButton(
        {
            when (state) {
                is UpdateState.Available -> Update.download(context, state.release)
                is UpdateState.Ready -> Update.install(context, state.file)
                is UpdateState.Failed -> state.release?.let { Update.download(context, it) } ?: Update.check(context)
                else -> Update.check(context)
            }
        },
        Modifier.fillMaxWidth(), enabled = state != UpdateState.Checking,
    ) {
        Text(stringResource(when (state) {
            is UpdateState.Available -> R.string.update_now
            is UpdateState.Ready -> R.string.update_install
            is UpdateState.Failed -> R.string.retry
            else -> R.string.update_check
        }))
    }
}
