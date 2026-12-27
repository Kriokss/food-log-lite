package app.foodlog

import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/** Reads steps and burned calories from Health Connect. Never writes, and nothing leaves the phone. */
object Health {
    private val active = HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class)
    private val steps = HealthPermission.getReadPermission(StepsRecord::class)
    val permissions = setOf(active, steps)
    fun request() = PermissionController.createRequestPermissionResultContract()

    /** Copies the day's totals into the food log. Keeps the last reading if Health Connect can't answer. */
    suspend fun sync(c: Context, date: String): HealthState {
        if (HealthConnectClient.getSdkStatus(c) != HealthConnectClient.SDK_AVAILABLE) return HealthState.MISSING
        try {
            val client = HealthConnectClient.getOrCreate(c)
            val granted = client.permissionController.getGrantedPermissions()
            val metrics = buildSet<AggregateMetric<*>> {
                if (active in granted) add(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)
                if (steps in granted) add(StepsRecord.COUNT_TOTAL)
            }
            if (metrics.isEmpty()) return HealthState.DISCONNECTED
            val day = LocalDate.parse(date)
            if (day <= LocalDate.now()) {
                val range = TimeRangeFilter.between(day.atStartOfDay(), day.plusDays(1).atStartOfDay())
                val r = client.aggregate(AggregateRequest(metrics, range))
                Core.setSynced(date, r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories, r[StepsRecord.COUNT_TOTAL]?.toDouble())
            }
            return HealthState.CONNECTED
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Too many reads, or a day older than Health Connect shares (30 days).
            Log.w("FoodLog", "Health Connect read failed", e)
            return HealthState.CONNECTED
        }
    }
}

/** Android opens this from the permission screen to show how health data is used. */
class HealthPrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize()) {
                    Text(stringResource(R.string.health_privacy), Modifier.safeDrawingPadding().padding(20.dp))
                }
            }
        }
    }
}
