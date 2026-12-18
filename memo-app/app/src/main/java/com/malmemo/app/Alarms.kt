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
import com.malmemo.core.Repeat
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
    private const val EXTRA_OCCURRENCE = "occurrence"

    /** 다음에 울릴 알람: 울리는 시각(triggerAt)과 그 알람이 알리는 일정 회차(occurrence). */
    data class Next(val triggerAt: Long, val occurrence: Long)

    /**
     * 이 메모의 다음 알람. 울릴 일이 없으면 null.
     * afterOccurrence 를 주면 그 회차보다 뒤의 회차만 본다(방금 울린 반복 일정의 다음 회차를 걸 때).
     */
    fun next(memo: Memo, leadMinutes: Int, now: Long, afterOccurrence: Long? = null): Next? {
        if (memo.eventAt == null || !memo.alarmOn || memo.deleted) return null
        val zone = ZoneId.systemDefault()
        var after = afterOccurrence ?: if (memo.allDay) startOfDay(now) - 1 else now - 1
        repeat(3) {
            val occurrence = memo.occurrenceAfter(after) ?: return null
            val trigger = if (memo.allDay) {
                Instant.ofEpochMilli(occurrence).atZone(zone).toLocalDate()
                    .atTime(ALL_DAY_ALARM_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
            } else {
                val early = occurrence - leadMinutes * 60_000L
                // 미리 알릴 시각은 지났지만 일정은 아직 남았으면 정시에 알린다.
                if (early > now) early else occurrence
            }
            if (trigger > now) return Next(trigger, occurrence)
            after = occurrence
        }
        return null
    }

    fun schedule(context: Context, memo: Memo, afterOccurrence: Long? = null) {
        cancel(context, memo.id)
        val next = next(memo, Settings.leadMinutes(context), System.currentTimeMillis(), afterOccurrence) ?: return
        val at = next.triggerAt
        val alarms = context.getSystemService(AlarmManager::class.java)
        val fire = firePendingIntent(context, memo.id, next.occurrence)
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

    fun occurrence(intent: Intent): Long? = intent.getLongExtra(EXTRA_OCCURRENCE, -1).takeIf { it >= 0 }

    private fun firePendingIntent(context: Context, memoId: Long, occurrence: Long? = null): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).putExtra(EXTRA_ID, memoId)
        if (occurrence != null) intent.putExtra(EXTRA_OCCURRENCE, occurrence)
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

    fun show(context: Context, memo: Memo, occurrence: Long? = null) {
        ensureChannel(context)
        val eventAt = occurrence ?: memo.eventAt ?: return
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(formatSchedule(eventAt, memo.allDay, memo.repeat))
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

/** 알람 시각이 되면 알림을 띄우고, 반복 일정이면 다음 회차 알람을 건다. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val memo = MemoDb.get(context).get(AlarmScheduler.memoId(intent)) ?: return
        if (memo.deleted || !memo.alarmOn || memo.eventAt == null) return
        val occurrence = AlarmScheduler.occurrence(intent) ?: memo.eventAt
        Notifications.show(context, memo, occurrence)
        if (memo.repeat != Repeat.NONE) AlarmScheduler.schedule(context, memo, afterOccurrence = occurrence)
    }
}

/** 재부팅·시간 변경·앱 업데이트 뒤에는 시스템 알람이 사라지므로 다시 건다. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AlarmScheduler.rescheduleAll(context)
    }
}
