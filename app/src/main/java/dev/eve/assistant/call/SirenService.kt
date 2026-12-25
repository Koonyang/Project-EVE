package dev.eve.assistant.call

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.CallLog
import android.util.Log
import androidx.core.content.edit
import dev.eve.assistant.R
import eve.core.call.MissedCallRelay
import eve.core.call.Siren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val TAG = "Siren"

/** 볼륨·방해 금지를 올렸다 되돌리기. 원래 값은 저장해 둬서 앱이 죽어도 되돌릴 수 있다. */
object SirenSound {
    private const val VOLUME = "volume"
    private const val FILTER = "filter"
    private fun prefs(c: Context) = c.getSharedPreferences("siren", Context.MODE_PRIVATE)
    private fun notifications(c: Context) = c.getSystemService(NotificationManager::class.java)
    private fun audio(c: Context) = c.getSystemService(AudioManager::class.java)

    fun canLiftDnd(c: Context) = notifications(c).isNotificationPolicyAccessGranted

    fun raise(c: Context) {
        restore(c)
        val nm = notifications(c)
        val am = audio(c)
        val filter = nm.currentInterruptionFilter
        // 안드로이드 15부터는 사용자가 켠 방해 금지를 앱이 풀 수 없다.
        val lift = Build.VERSION.SDK_INT < 35 && canLiftDnd(c) &&
            filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        prefs(c).edit(commit = true) {
            putInt(VOLUME, am.getStreamVolume(AudioManager.STREAM_ALARM))
            if (lift) putInt(FILTER, filter)
        }
        quietly { if (lift) nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL) }
        quietly { am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }
    }

    fun restore(c: Context) {
        val p = prefs(c)
        if (!p.contains(VOLUME)) return
        quietly { audio(c).setStreamVolume(AudioManager.STREAM_ALARM, p.getInt(VOLUME, 0), 0) }
        if (p.contains(FILTER)) quietly { notifications(c).setInterruptionFilter(p.getInt(FILTER, 0)) }
        p.edit { clear() }
    }
}

private inline fun quietly(block: () -> Unit) {
    try { block() } catch (e: RuntimeException) { Log.w(TAG, e.javaClass.simpleName) }
}

/** 부재중이 쌓였을 때 폰 스피커로 최대 볼륨 사이렌을 울린다. */
class SirenService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { stopSelf() }
    private var track: AudioTrack? = null
    private var raised = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        try {
            startForeground(NOTIFICATION_ID, notification(intent?.getStringExtra(CALLER)),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "foreground: ${e.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }
        // 통화 중(카톡 통화 포함)이면 귀에 대고 울리지 않게 그만둔다.
        val mode = getSystemService(AudioManager::class.java).mode
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
            stopSelf()
            return START_NOT_STICKY
        }
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, Siren.MAX_MS)
        if (!raised) {
            raised = true
            SirenSound.raise(this)
            vibrate()
            quietly { play() }
            state.value = true
        }
        return START_NOT_STICKY
    }

    private fun play() {
        val wave = Siren.wave()
        track = AudioTrack.Builder()
            .setAudioAttributes(ALARM)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(Siren.SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(wave.size * 2)
            .build().apply {
                write(wave, 0, wave.size)
                setLoopPoints(0, wave.size, -1)
                // 이어폰을 끼고 있어도 귀가 아니라 폰에서 울리게.
                getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { preferredDevice = it }
                play()
            }
    }

    @Suppress("DEPRECATION")
    private fun vibrate() = quietly {
        getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 300), 0), ALARM)
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeout)
        if (raised) {
            track?.let { t -> quietly { t.stop() }; t.release() }
            quietly { getSystemService(Vibrator::class.java)?.cancel() }
            SirenSound.restore(this)
            state.value = false
        }
        super.onDestroy()
    }

    private fun notification(caller: String?): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "비상 사이렌", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            })
        val stop = PendingIntent.getService(this, 0,
            Intent(this, SirenService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val off = Notification.Action.Builder(null, "끄기", stop).build()
        fun builder(title: String) = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_working)
            .setContentTitle(title).setCategory(Notification.CATEGORY_ALARM).setOngoing(true).addAction(off)
            .setDeleteIntent(stop) // 안드로이드 14부터는 밀어서 지울 수 있다
        if (caller == null) return builder("비상 사이렌을 시험하고 있어요").setVisibility(Notification.VISIBILITY_PUBLIC).build()
        return builder("$caller 님이 급하게 찾고 있어요")
            .setContentText("부재중 전화가 ${MissedCallRelay.MISSES}번 이상 왔어요. 바로 전화해 주세요.")
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(Intent.ACTION_VIEW, CallLog.Calls.CONTENT_URI),
                PendingIntent.FLAG_IMMUTABLE))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(builder("급한 부재중 전화가 있어요").build())
            .build()
    }

    companion object {
        private const val ACTION_STOP = "dev.eve.assistant.SIREN_STOP"
        private const val CALLER = "caller"
        private const val CHANNEL = "siren"
        private const val NOTIFICATION_ID = 7301
        private val ALARM = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        private val state = MutableStateFlow(false)
        val ringing: StateFlow<Boolean> = state

        /** [caller]가 없으면 시험. */
        fun start(context: Context, caller: String?) {
            val intent = Intent(context, SirenService::class.java).putExtra(CALLER, caller)
            try {
                context.startForegroundService(intent)
            } catch (_: IllegalStateException) {
                // 앱이 뒤에 있으면 서비스를 바로 못 켠다. 정확한 알람은 켤 수 있다.
                quietly {
                    val pi = PendingIntent.getForegroundService(context, 1, intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    context.getSystemService(AlarmManager::class.java)
                        .setAlarmClock(AlarmManager.AlarmClockInfo(System.currentTimeMillis() + 500, null), pi)
                }
            }
        }

        fun stop(context: Context) {
            PendingIntent.getForegroundService(context, 1, Intent(context, SirenService::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
                ?.let { context.getSystemService(AlarmManager::class.java).cancel(it) }
            context.stopService(Intent(context, SirenService::class.java))
        }
    }
}
