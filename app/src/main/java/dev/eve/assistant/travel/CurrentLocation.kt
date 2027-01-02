package dev.eve.assistant.travel

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import eve.core.travel.GeoPoint
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private const val FRESH_MS = 5 * 60_000L
private const val TIMEOUT_MS = 10_000L

fun hasLocation(context: Context): Boolean =
    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/** 지금 위치. freshMs(기본 5분) 안에 잡힌 게 있으면 그걸 쓴다. 저장하거나 기록하지 않는다. */
suspend fun currentLocation(context: Context, freshMs: Long = FRESH_MS): GeoPoint? =
    currentFix(context, freshMs)?.let { GeoPoint(it.latitude, it.longitude) }

@SuppressLint("MissingPermission") // 바로 아래에서 확인한다.
suspend fun currentFix(context: Context, freshMs: Long): Location? {
    if (!hasLocation(context)) return null
    val lm = context.getSystemService(LocationManager::class.java) ?: return null
    return try {
        val providers = lm.getProviders(true)
        val now = SystemClock.elapsedRealtimeNanos()
        val recent = providers.mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.elapsedRealtimeNanos }
            ?.takeIf { (now - it.elapsedRealtimeNanos) / 1_000_000 <= freshMs }
        recent ?: preferred(providers)?.let { p -> withTimeoutOrNull(TIMEOUT_MS) { lm.awaitLocation(context, p) } }
    } catch (e: SecurityException) {
        null // 확인한 뒤에 권한이 꺼진 경우
    }
}

/** 실내에서도 잡히는 쪽을 먼저. */
private fun preferred(enabled: List<String>): String? =
    listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { it in enabled }

@SuppressLint("MissingPermission")
private suspend fun LocationManager.awaitLocation(context: Context, provider: String): Location? = suspendCancellableCoroutine { cont ->
    if (Build.VERSION.SDK_INT >= 30) {
        val signal = CancellationSignal()
        cont.invokeOnCancellation { signal.cancel() }
        getCurrentLocation(provider, signal, context.mainExecutor) { if (cont.isActive) cont.resume(it) }
    } else {
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) { if (cont.isActive) cont.resume(location) }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) { if (cont.isActive) cont.resume(null) }
            @Deprecated("API 29 이하에서만 불린다")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        cont.invokeOnCancellation { removeUpdates(listener) }
        @Suppress("DEPRECATION") requestSingleUpdate(provider, listener, Looper.getMainLooper())
    }
}
