package dev.eve.assistant.wake

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import eve.core.normalizeSsid

/** 현재 연결된 와이파이 이름. 위치 권한이 없거나 연결이 없으면 null. */
@Suppress("DEPRECATION")
fun currentSsid(context: Context): String? {
    if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
        return null
    }
    val wifi = context.applicationContext.getSystemService(WifiManager::class.java) ?: return null
    return normalizeSsid(wifi.connectionInfo?.ssid)
}
