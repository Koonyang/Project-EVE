package dev.eve.assistant.exec

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.telephony.SmsManager
import eve.core.Action
import eve.core.QuickReply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 알람·타이머·연락처·문자·전화·기기 조작. */
class PhoneHandler(private val context: Context, private val launcher: Launcher, private val contacts: Contacts) {
    private val device = DeviceController(context)

    suspend fun run(action: Action.Phone): String = when (action) {
        is Action.SetAlarm -> {
            val i = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, action.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, action.minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            action.label?.let { i.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            action.days?.let { i.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(it)) }
            launcher.start(i, launches = false) ?: QuickReply.Result.alarm(action)
        }

        is Action.SetTimer -> {
            val i = Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, action.seconds)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            action.label?.let { i.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            launcher.start(i, launches = false) ?: QuickReply.Result.timer(action)
        }

        is Action.FindContact -> context.missing(Manifest.permission.READ_CONTACTS) ?: contacts.find(action.name)

        is Action.SendSms -> context.missing(Manifest.permission.SEND_SMS) ?: run {
            val who = contacts.describe(action.to)
            withContext(Dispatchers.IO) {
                val sms = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java)
                else @Suppress("DEPRECATION") SmsManager.getDefault()
                sms.sendMultipartTextMessage(action.to, null, sms.divideMessage(action.body), null, null)
            }
            "문자 전송함: $who"
        }

        is Action.Call -> context.missing(Manifest.permission.CALL_PHONE) ?: run {
            val who = contacts.describe(action.to)
            launcher.start(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", action.to, null)), launches = true)
                ?: "전화 거는 중: $who"
        }

        is Action.DeviceControl -> device.run(action)
    }
}
