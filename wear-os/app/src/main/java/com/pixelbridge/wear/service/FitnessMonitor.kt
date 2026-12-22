package com.pixelbridge.wear.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.health.services.client.HealthServices
import androidx.health.services.client.PassiveListenerCallback
import androidx.health.services.client.data.*
import com.pixelbridge.wear.data.BridgeStore
import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow

class FitnessMonitor(private val context: Context) {
    companion object { val status = MutableStateFlow("Off") }
    private val client by lazy { HealthServices.getClient(context).passiveMonitoringClient }
    private var registered = false
    private var day: LocalDate? = null
    private var steps = -1
    private var distance = -1
    private var time = 0L

    fun permitted() = context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) ==
        PackageManager.PERMISSION_GRANTED && BridgeStore.preferences.value.fitnessEnabled

    fun refresh() {
        if (!permitted()) {
            stop()
            if (BridgeStore.preferences.value.fitnessEnabled) status.value = "Activity permission needed"
            return
        }
        if (registered) return
        registered = true
        try {
            val config = PassiveListenerConfig.Builder()
                .setDataTypes(setOf(DataType.STEPS_DAILY, DataType.DISTANCE_DAILY)).build()
            client.setPassiveListenerCallback(config, context.mainExecutor, object : PassiveListenerCallback {
                override fun onRegistered() { if (registered) status.value = "Waiting for activity" }
                override fun onPermissionLost() { stop(); status.value = "Permission lost" }
                override fun onRegistrationFailed(throwable: Throwable) {
                    registered = false
                    status.value = "Health Services unavailable"
                }
                override fun onNewDataPointsReceived(dataPoints: DataPointContainer) {
                    if (!registered || !permitted()) return
                    val boot = Instant.now().minusMillis(SystemClock.elapsedRealtime())
                    val today = LocalDate.now()
                    if (day != today) { day = today; steps = -1; distance = -1; time = 0 }
                    fun todaySample(end: Instant): Boolean {
                        if (end.atZone(ZoneId.systemDefault()).toLocalDate() != today) return false
                        time = maxOf(time, end.epochSecond)
                        return true
                    }
                    dataPoints.getData(DataType.STEPS_DAILY).forEach {
                        if (todaySample(it.getEndInstant(boot))) steps = maxOf(steps, it.value.toInt())
                    }
                    dataPoints.getData(DataType.DISTANCE_DAILY).forEach {
                        if (todaySample(it.getEndInstant(boot))) distance = maxOf(distance, it.value.toInt())
                    }
                    if (time > 0) status.value = if (steps >= 0) "$steps steps today" else "$distance m today"
                }
            })
        } catch (error: LinkageError) {
            // Includes ExceptionInInitializerError and subsequent NoClassDefFoundError.
            registrationFailed(error)
        } catch (error: Exception) {
            registrationFailed(error)
        }
    }

    private fun registrationFailed(error: Throwable) {
        registered = false
        status.value = "Health Services unavailable"
        BridgeStore.addLog("Fitness unavailable: ${error.javaClass.simpleName}")
    }

    fun sample(): ByteArray? {
        if (!registered || !permitted() || day != LocalDate.now() || time == 0L) return null
        return com.pixelbridge.wear.ble.BridgeFrameCodec.fitnessPayload(time, steps, distance)
    }

    fun stop() {
        if (registered) runCatching { client.clearPassiveListenerCallbackAsync() }
        registered = false
        day = null
        time = 0
        status.value = "Off"
    }
}
