package dev.eve.assistant.exec

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.Settings
import android.view.KeyEvent
import eve.core.Action
import eve.core.DeviceOp
import eve.core.QuickReply.Result
import eve.core.Volume
import eve.core.VolumeStream

/** 손전등·볼륨·방해 금지·미디어를 안드로이드 API로 직접 조작한다. */
class DeviceController(private val context: Context) {
    private val audio get() = context.getSystemService(AudioManager::class.java)

    fun run(a: Action.DeviceControl): String = when (a.op) {
        DeviceOp.FLASHLIGHT_ON -> torch(true)
        DeviceOp.FLASHLIGHT_OFF -> torch(false)
        DeviceOp.VOLUME_UP, DeviceOp.VOLUME_DOWN, DeviceOp.VOLUME_SET, DeviceOp.VOLUME_MUTE -> volume(a)
        DeviceOp.DND_ON -> dnd(true)
        DeviceOp.DND_OFF -> dnd(false)
        DeviceOp.MEDIA_PLAY -> media(KeyEvent.KEYCODE_MEDIA_PLAY, a.op)
        DeviceOp.MEDIA_PAUSE -> media(KeyEvent.KEYCODE_MEDIA_PAUSE, a.op)
        DeviceOp.MEDIA_NEXT -> media(KeyEvent.KEYCODE_MEDIA_NEXT, a.op)
        DeviceOp.MEDIA_PREVIOUS -> media(KeyEvent.KEYCODE_MEDIA_PREVIOUS, a.op)
    }

    private fun torch(on: Boolean): String {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = runCatching {
            cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        }.getOrNull() ?: return "이 폰은 손전등을 못 써요"
        return runCatching { cm.setTorchMode(id, on) }
            .fold({ Result.device(if (on) DeviceOp.FLASHLIGHT_ON else DeviceOp.FLASHLIGHT_OFF) }, { "손전등을 조작하지 못했어요(카메라 사용 중일 수 있음)" })
    }

    private fun volume(a: Action.DeviceControl): String {
        val stream = if (a.stream == VolumeStream.RING) AudioManager.STREAM_RING else AudioManager.STREAM_MUSIC
        val am = audio
        val max = am.getStreamMaxVolume(stream)
        val cur = am.getStreamVolume(stream)
        val target = when (a.op) {
            DeviceOp.VOLUME_UP -> cur + Volume.step(max)
            DeviceOp.VOLUME_DOWN -> cur - Volume.step(max)
            DeviceOp.VOLUME_SET -> Volume.toIndex(a.value ?: 0, max)
            else -> 0
        }.coerceIn(0, max)
        return try {
            am.setStreamVolume(stream, target, 0)
            Result.volume(a.stream, Volume.toPercent(am.getStreamVolume(stream), max))
        } catch (_: SecurityException) {
            "방해 금지 중이라 벨소리 볼륨을 못 바꿔요"
        }
    }

    private fun dnd(on: Boolean): String {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return "설정에서 빌레의 방해 금지 접근을 허용해 주세요"
        }
        nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
        return Result.device(if (on) DeviceOp.DND_ON else DeviceOp.DND_OFF)
    }

    private fun media(code: Int, op: DeviceOp): String {
        val am = audio
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return Result.device(op)
    }
}
