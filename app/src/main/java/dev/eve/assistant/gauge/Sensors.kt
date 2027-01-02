package dev.eve.assistant.gauge

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.LocationManager
import dev.eve.assistant.travel.hasLocation
import eve.core.gauge.Compass
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withTimeoutOrNull

/** 나침반 값 하나. [sure]가 아니면 보정이 필요하다. */
data class Heading(val degrees: Double, val trueNorth: Boolean, val sure: Boolean)

private fun sensorFlow(context: Context, type: Int): Flow<SensorEvent> = callbackFlow {
    val sm = context.getSystemService(SensorManager::class.java)
    val sensor = sm?.getDefaultSensor(type)
    if (sensor == null) { close(); return@callbackFlow }
    val l = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) { trySend(e) }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_UI)
    awaitClose { sm.unregisterListener(l) }
}

fun hasCompass(context: Context): Boolean = context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null

/** 듣는 동안만 센서를 켠다. 센서가 없으면 바로 끝난다. */
fun headings(context: Context): Flow<Heading> {
    val fix = declination(context)
    val matrix = FloatArray(9)
    return kotlinx.coroutines.flow.flow {
        sensorFlow(context, Sensor.TYPE_ROTATION_VECTOR).collect { e ->
            SensorManager.getRotationMatrixFromVector(matrix, e.values)
            emit(Heading(Compass.wrap(Compass.heading(matrix) + (fix ?: 0.0)), fix != null, e.accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM))
        }
    }
}

/** 중력이 섞인 가속도. */
fun gravity(context: Context): Flow<FloatArray> = kotlinx.coroutines.flow.flow { sensorFlow(context, Sensor.TYPE_ACCELEROMETER).collect { emit(it.values.copyOf(3)) } }

/** 잠깐 재서 평균. 센서가 켜진 직후의 튀는 값은 버린다. */
suspend fun headingNow(context: Context): Heading? {
    val got = ArrayList<Heading>()
    withTimeoutOrNull(MEASURE_MS) { headings(context).collect { got += it } }
    val use = got.drop(got.size / 2)
    return Compass.mean(use.map { it.degrees })?.let { Heading(it, use.last().trueNorth, use.last().sure) }
}

private const val MEASURE_MS = 900L

/** 자북과 진북의 차이. 이미 잡혀 있는 마지막 위치만 쓰고, 없으면 null. */
@SuppressLint("MissingPermission") // 바로 아래에서 확인한다.
private fun declination(context: Context): Double? {
    if (!hasLocation(context)) return null
    val lm = context.getSystemService(LocationManager::class.java) ?: return null
    val at = runCatching { lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time } }.getOrNull() ?: return null
    return GeomagneticField(at.latitude.toFloat(), at.longitude.toFloat(), at.altitude.toFloat(), System.currentTimeMillis()).declination.toDouble()
}
