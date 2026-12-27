package app.foodlog

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.google.android.gms.fitness.FitnessLocal
import com.google.android.gms.fitness.data.LocalDataType
import com.google.android.gms.fitness.data.LocalField
import com.google.android.gms.fitness.request.LocalDataReadRequest
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Counts steps while the app is closed, without a permanent service or notification.
 * Main source: the step recorder in Google Play services, which knows the steps of each day.
 * Backup: the step sensor itself. The chip keeps counting, so reading it on every visit is enough
 * to get the total, but Android refuses to read it from the background.
 */
object Steps {
    const val PERMISSION = Manifest.permission.ACTIVITY_RECOGNITION

    private fun sensor(c: Context) = c.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    fun supported(c: Context) = sensor(c) != null
    /** Android 9 and older count steps without asking. */
    fun allowed(c: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || c.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Brings the food log's step counts up to date. */
    suspend fun read(c: Context) {
        if (!allowed(c)) return
        readSensor(c)
        try {
            readRecorder(c)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FoodLog", "Step recorder not available", e)
        }
    }

    private suspend fun readSensor(c: Context) {
        val sensor = sensor(c) ?: return
        val manager = c.getSystemService(SensorManager::class.java)
        val value = withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine<Double> { cont ->
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) {
                        manager.unregisterListener(this)
                        if (cont.isActive) cont.resume(e.values[0].toDouble())
                    }
                    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
                }
                cont.invokeOnCancellation { manager.unregisterListener(listener) }
                manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
        if (value == null) {
            Log.w("FoodLog", "Step sensor gave no reading")
            return
        }
        val today = LocalDate.now()
        Core.countSteps(
            Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, 0), value, today.toString(),
            System.currentTimeMillis(), today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        )
    }

    /**
     * Copies the last days from Google Play services' step recorder, which runs in the background
     * on the phone without an account. Asks it to record first if it isn't doing so yet.
     */
    private suspend fun readRecorder(c: Context) {
        val client = FitnessLocal.getLocalRecordingClient(c)
        val prefs = c.getSharedPreferences("steps", Context.MODE_PRIVATE)
        val zone = ZoneId.systemDefault()
        val start = LocalDate.now().minusDays(8).atStartOfDay(zone)
        val request = LocalDataReadRequest.Builder()
            .aggregate(LocalDataType.TYPE_STEP_COUNT_DELTA)
            .bucketByTime(1, TimeUnit.DAYS)
            .setTimeRange(start.toEpochSecond(), Instant.now().epochSecond, TimeUnit.SECONDS)
            .build()
        // Read before renewing: renewing may drop what was recorded so far.
        if (prefs.contains("since")) client.readData(request).await().buckets.forEach { bucket ->
            val steps = bucket.dataSets.flatMap { it.dataPoints }.sumOf { it.getValue(LocalField.FIELD_STEPS).asInt() }
            val day = Instant.ofEpochSecond(bucket.getStartTime(TimeUnit.SECONDS)).atZone(zone).toLocalDate()
            if (steps > 0) Core.setRecorded(day.toString(), steps)
        }
        if (System.currentTimeMillis() - prefs.getLong("since", 0) > TimeUnit.DAYS.toMillis(5)) {
            client.subscribe(LocalDataType.TYPE_STEP_COUNT_DELTA).await()
            prefs.edit().putLong("since", System.currentTimeMillis()).apply()
            Log.i("FoodLog", "Background step recording is on")
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
    }
}
