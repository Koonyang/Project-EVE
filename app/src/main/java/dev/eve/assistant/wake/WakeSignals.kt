package dev.eve.assistant.wake

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import eve.core.DeviceState
import eve.core.DropDetector
import eve.core.ScreenTimeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val DROP_REPORT_LATENCY_US = 5_000_000

/** 언제 들을지 정하는 데 쓰는 폰 상황(화면, 충전, 이어폰, 낙하, 와이파이)을 지켜본다. 바뀌면 메인 스레드에서 onChange. */
internal class WakeSignals(private val context: Context, private val scope: CoroutineScope, private val onChange: () -> Unit) {
    var screenOn = context.getSystemService(PowerManager::class.java).isInteractive
        private set
    val timeline = ScreenTimeline(screenOn, SystemClock.elapsedRealtime())
    private var charging = context.getSystemService(BatteryManager::class.java).isCharging
    private var headset = false
    private var lastDropAt: Long? = null
    private val dropDetector = DropDetector()
    private var dropSensorOn = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn = intent.action == Intent.ACTION_SCREEN_ON
            timeline.update(screenOn, SystemClock.elapsedRealtime())
            onChange()
        }
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            charging = intent.action == Intent.ACTION_POWER_CONNECTED
            onChange()
        }
    }

    private val audioCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = refreshHeadset()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = refreshHeadset()
    }

    private val dropListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            if (dropDetector.feed(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000)) {
                Log.i("WakeService", "drop detected")
                lastDropAt = SystemClock.elapsedRealtime()
                onChange()
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = post()
        override fun onLost(network: Network) = post()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = post()
        private fun post() { scope.launch { onChange() } }
    }

    fun start() {
        context.registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        context.registerReceiver(powerReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        })
        context.getSystemService(AudioManager::class.java).registerAudioDeviceCallback(audioCallback, null)
        refreshHeadset(evaluate = false)
        context.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), netCallback,
        )
    }

    fun stop() {
        runCatching { context.unregisterReceiver(screenReceiver) }
        runCatching { context.unregisterReceiver(powerReceiver) }
        runCatching { context.getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(audioCallback) }
        watchDrop(false)
        runCatching { context.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) }
    }

    fun state() = DeviceState(
        now = SystemClock.elapsedRealtime(),
        screenOn = screenOn,
        ssid = currentSsid(context),
        wifiConnected = wifiConnected(),
        charging = charging,
        headset = headset,
        lastDropAt = lastDropAt,
    )

    private fun refreshHeadset(evaluate: Boolean = true) {
        val types = buildSet {
            addAll(listOf(
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_USB_HEADSET,
            ))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        headset = context.getSystemService(AudioManager::class.java)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
        if (evaluate) onChange()
    }

    /** 낙하 감지가 켜져 있을 때만 가속도 센서를 쓴다(배터리). */
    fun watchDrop(on: Boolean) {
        if (on == dropSensorOn) return
        val sm = context.getSystemService(SensorManager::class.java) ?: return
        if (on) {
            // 값은 센서 쪽에 모았다가 몇 초마다 한꺼번에 받는다. 매번 받으면 초당 50번 깨어나 폰이 잠들지 못한다.
            // 화면이 꺼져도 깨워서 받는 센서가 있으면 그걸 쓴다.
            val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true)
                ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            dropSensorOn = sm.registerListener(
                dropListener, sensor, SensorManager.SENSOR_DELAY_GAME, DROP_REPORT_LATENCY_US,
            )
        } else {
            sm.unregisterListener(dropListener)
            dropSensorOn = false
        }
    }

    private fun wifiConnected(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }
}
