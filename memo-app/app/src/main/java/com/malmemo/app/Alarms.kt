package com.malmemo.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Instant
import java.time.ZoneId

/** 설정값(미리 알림 시간). */
object Settings {
    val leadOptions = listOf(0 to "정시에", 10 to "10분 전", 30 to "30분 전", 60 to "1시간 전")

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun leadMinutes(context: Context): Int = prefs(context).getInt("lead_min", 0)

    fun setLeadMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt("lead_min", minutes).apply()
    }
}

object AlarmScheduler {
    /** 하루 종일 일정은 그 날 이 시각에 알린다. */
    const val ALL_DAY_ALARM_HOUR = 9
    private const val EXTRA_ID = "memo_id"

    /** 이 메모의 알람이 울릴 시각. 울릴 일이 없으면 null. */
    fun triggerAt(memo: Memo, leadMinutes: Int, now: Long): Long? {
        val eventAt = memo.eventAt ?: return null
        if (!memo.alarmOn) return null
        if (memo.allDay) {
            val zone = ZoneId.systemDefault()
            val at = Instant.ofEpochMilli(eventAt).atZone(zone).toLocalDate()
                .atTime(ALL_DAY_ALARM_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
            return if (at > now) at else null
        }
        val early = eventAt - leadMinutes * 60_000L
        return when {
            early > now -> early
            eventAt > now -> eventAt // 미리 알릴 시각은 지났지만 일정은 아직 남았을 때
            else -> null
        }
    }

    fun schedule(context: Context, memo: Memo) {
        cancel(context, memo.id)
        val at = triggerAt(memo, Settings.leadMinutes(context), System.currentTimeMillis()) ?: return
        val alarms = context.getSystemService(AlarmManager::class.java)
        val fire = firePendingIntent(context, memo.id)
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            // 절전(Doze) 중에도 정확한 시각에 울린다.
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at, openAppPendingIntent(context)), fire)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, fire)
        }
    }

    fun cancel(context: Context, memoId: Long) {
        context.getSystemService(AlarmManager::class.java).cancel(firePendingIntent(context, memoId))
    }

    fun rescheduleAll(context: Context) {
        MemoDb.get(context).all().forEach { if (it.eventAt != null) schedule(context, it) }
    }

    fun memoId(intent: Intent): Long = intent.getLongExtra(EXTRA_ID, -1)

    private fun firePendingIntent(context: Context, memoId: Long): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).putExtra(EXTRA_ID, memoId)
        return PendingIntent.getBroadcast(
            context, memoId.toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun openAppPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

object Notifications {
    const val CHANNEL_ID = "schedule_alarm"

    fun ensureChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL_ID, "일정 알람", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "메모에서 찾아낸 일정을 시간에 맞춰 알려 줍니다"
            enableVibration(true)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun show(context: Context, memo: Memo) {
        ensureChannel(context)
        val eventAt = memo.eventAt ?: return
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(formatEvent(eventAt, memo.allDay))
            .setContentText(memo.text)
            .setStyle(Notification.BigTextStyle().bigText(memo.text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setWhen(eventAt)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(AlarmScheduler.openAppPendingIntent(context))
            .build()
        // 알림 권한이 꺼져 있으면 시스템이 조용히 무시한다.
        context.getSystemService(NotificationManager::class.java).notify(memo.id.toInt(), notification)
    }
}

/** 알람 시각이 되면 알림을 띄운다. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val memo = MemoDb.get(context).get(AlarmScheduler.memoId(intent)) ?: return
        if (memo.alarmOn && memo.eventAt != null) Notifications.show(context, memo)
    }
}

/** 재부팅·시간 변경·앱 업데이트 뒤에는 시스템 알람이 사라지므로 다시 건다. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AlarmScheduler.rescheduleAll(context)
    }
}
