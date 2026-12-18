package com.malmemo.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import androidx.test.core.app.ApplicationProvider
import com.malmemo.core.Category
import com.malmemo.core.Repeat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.LocalDateTime

/** 휴대폰 캘린더 저장소를 흉내 내는 가짜. 넣기·고치기·지우기를 기억해 둔다. */
class FakeCalendarProvider : ContentProvider() {
    val events = LinkedHashMap<Long, ContentValues>()
    private var nextId = 100L

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, sel: String?, args: Array<String>?, sort: String?): Cursor {
        val row = mapOf<String, Any>(
            "_id" to 7L, "calendar_displayName" to "내 캘린더", "account_name" to "me@example.com",
            "account_type" to "com.google", "isPrimary" to 1,
        )
        return MatrixCursor(projection).apply { addRow(projection!!.map { row[it] }) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val id = nextId++
        events[id] = ContentValues(values)
        return ContentUris.withAppendedId(uri, id)
    }

    override fun update(uri: Uri, values: ContentValues?, sel: String?, args: Array<String>?): Int {
        val existing = events[ContentUris.parseId(uri)] ?: return 0
        existing.putAll(values)
        return 1
    }

    override fun delete(uri: Uri, sel: String?, args: Array<String>?): Int =
        if (events.remove(ContentUris.parseId(uri)) != null) 1 else 0

    override fun getType(uri: Uri): String? = null
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RepeatAndCalendarTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val alarms: AlarmManager = app.getSystemService(AlarmManager::class.java)

    // 다음 주 이맘때 10:00 에 시작하는 매주 반복 일정
    private val first: LocalDateTime = LocalDateTime.now().plusDays(7).withHour(10).withMinute(0).withSecond(0).withNano(0)

    private fun weekly() = Memo(
        text = "매주 주간 회의", createdAt = System.currentTimeMillis(), category = Category.WORK,
        eventAt = toMillis(first), repeat = Repeat.WEEKLY,
    )

    @Before
    fun setUp() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(app).grantPermissions(
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
    }

    @After
    fun tearDown() = MemoDb.closeForTest()

    @Test
    fun repeatingAlarmMovesToNextOccurrenceAfterFiring() {
        Settings.setLeadMinutes(app, 10)
        val db = MemoDb.get(app)
        val memo = weekly().let { it.copy(id = db.insert(it)) }
        AlarmScheduler.schedule(app, memo)

        // 첫 회차 10분 전에 알람이 걸린다.
        assertEquals(toMillis(first.minusMinutes(10)), alarms.nextAlarmClock?.triggerTime)

        // 알람이 울리면 알림이 뜨고, 같은 회차를 다시 알리지 않고 다음 주 회차로 넘어간다.
        val fired = shadowOf(shadowOf(alarms).nextScheduledAlarm!!.operation).savedIntent
        AlarmReceiver().onReceive(app, fired)
        assertEquals(1, shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.size)
        assertEquals(toMillis(first.plusWeeks(1).minusMinutes(10)), alarms.nextAlarmClock?.triggerTime)

        // 한 번 더 울려도 그다음 주로 이어진다.
        AlarmReceiver().onReceive(app, shadowOf(shadowOf(alarms).nextScheduledAlarm!!.operation).savedIntent)
        assertEquals(toMillis(first.plusWeeks(2).minusMinutes(10)), alarms.nextAlarmClock?.triggerTime)

        // 화면에는 다가오는 회차가 보이고, 지난 뒤에는 그다음 회차가 보인다.
        assertEquals(toMillis(first), memo.displayEventAt(System.currentTimeMillis()))
        assertEquals(toMillis(first.plusWeeks(1)), memo.displayEventAt(toMillis(first) + 60_000))
        assertTrue(memo.isUpcoming(toMillis(first.plusWeeks(30))))
    }

    @Test
    fun oneTimeAlarmDoesNotRepeat() {
        val db = MemoDb.get(app)
        val memo = weekly().copy(repeat = Repeat.NONE).let { it.copy(id = db.insert(it)) }
        AlarmScheduler.schedule(app, memo)
        val fired = shadowOf(shadowOf(alarms).nextScheduledAlarm!!.operation).savedIntent
        shadowOf(alarms).scheduledAlarms.clear()
        AlarmReceiver().onReceive(app, fired)
        assertNull(shadowOf(alarms).nextScheduledAlarm)
        assertFalse(memo.isUpcoming(toMillis(first) + 60_000))
    }

    @Test
    fun calendarSyncInsertsUpdatesAndDeletes() {
        val provider = Robolectric.buildContentProvider(FakeCalendarProvider::class.java)
            .create(CalendarContract.AUTHORITY).get()

        // 연동을 켜기 전에는 아무것도 넣지 않는다.
        assertNull(CalendarSync.sync(app, weekly()).calendarEventId)
        assertTrue(provider.events.isEmpty())

        val calendar = CalendarSync.writableCalendars(app).single()
        assertEquals(CalendarInfo(7, "내 캘린더", "me@example.com", true), calendar)
        CalendarSync.enable(app, calendar)
        assertEquals("내 캘린더", CalendarSync.calendarName(app))

        // 반복 일정이 반복 규칙과 함께 들어간다.
        var memo = CalendarSync.sync(app, weekly())
        val id = memo.calendarEventId
        assertNotNull(id)
        val event = provider.events.getValue(id!!)
        assertEquals(7L, event.getAsLong(Events.CALENDAR_ID))
        assertEquals("매주 주간 회의", event.getAsString(Events.TITLE))
        assertEquals(toMillis(first), event.getAsLong(Events.DTSTART))
        assertEquals("FREQ=WEEKLY", event.getAsString(Events.RRULE))
        assertEquals("PT1H", event.getAsString(Events.DURATION))
        assertFalse(event.containsKey(Events.DTEND))

        // 앱에서 고치면 같은 캘린더 일정이 고쳐진다(새로 생기지 않는다).
        memo = CalendarSync.sync(app, memo.copy(text = "주간 회의 (한 번만)", repeat = Repeat.NONE))
        assertEquals(id, memo.calendarEventId)
        assertEquals(1, provider.events.size)
        assertEquals("주간 회의 (한 번만)", event.getAsString(Events.TITLE))
        assertNull(event.getAsString(Events.RRULE))
        assertEquals(toMillis(first.plusHours(1)), event.getAsLong(Events.DTEND))

        // 캘린더 쪽에서 지워진 일정은 다시 넣는다.
        provider.events.clear()
        memo = CalendarSync.sync(app, memo)
        assertEquals(1, provider.events.size)

        // 앱에서 일정을 없애면 캘린더에서도 사라진다.
        memo = CalendarSync.sync(app, memo.copy(eventAt = null))
        assertNull(memo.calendarEventId)
        assertTrue(provider.events.isEmpty())

        // 기록을 통째로 지울 때도 마찬가지.
        memo = CalendarSync.sync(app, weekly().copy(allDay = true, eventAt = toMillis(first.toLocalDate().atStartOfDay())))
        val allDay = provider.events.getValue(memo.calendarEventId!!)
        assertEquals(1, allDay.getAsInteger(Events.ALL_DAY))
        assertEquals("UTC", allDay.getAsString(Events.EVENT_TIMEZONE))
        assertEquals("P1D", allDay.getAsString(Events.DURATION))
        CalendarSync.remove(app, memo)
        assertTrue(provider.events.isEmpty())
    }
}
