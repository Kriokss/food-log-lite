package app.foodlog

import android.content.Context
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions

/** The lite edition leaves Health Connect out. Steps still come from [Steps]. */
object Health {
    val permissions = emptyArray<String>()
    fun request() = RequestMultiplePermissions()
    suspend fun sync(c: Context, date: String) = HealthState.MISSING
}
