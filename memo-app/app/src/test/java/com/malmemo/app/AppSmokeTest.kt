package com.malmemo.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.malmemo.core.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/** 화면을 실제로 띄워 입력 → 자동 분류 → 일정 → 알람 → 알림까지 한 번에 확인한다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppSmokeTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @After
    fun tearDown() = MemoDb.closeForTest()

    @Test
    fun typedMemoBecomesScheduleWithAlarm() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        // 실제 기기에서는 USE_EXACT_ALARM 권한으로 자동 허용된다.
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val sentence = "내일 오후 3시에 치과 예약"

        rule.onNode(hasSetTextAction()).performTextInput(sentence)
        rule.onNodeWithContentDescription("기록하기").performClick()

        // 기록 탭에 문장과 자동 분류가 보인다.
        rule.onNodeWithText(sentence).assertIsDisplayed()
        rule.onNodeWithText("건강").assertIsDisplayed()

        // 한 곳(DB)에 저장되었고 일정이 잡혔다.
        val memo = MemoDb.get(app).all().single()
        assertEquals(Category.HEALTH, memo.category)
        assertNotNull(memo.eventAt)
        assertFalse(memo.allDay)

        // 일정 시각에 시스템 알람이 걸렸다.
        val alarms = app.getSystemService(AlarmManager::class.java)
        assertEquals(memo.eventAt, alarms.nextAlarmClock?.triggerTime)

        // 알람이 울리면 알림이 뜬다.
        AlarmReceiver().onReceive(app, Intent().putExtra("memo_id", memo.id))
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
        assertEquals(1, notifications.allNotifications.size)

        // 일정 탭에도 보인다.
        rule.onNodeWithText("일정").performClick()
        rule.onNodeWithText(sentence).assertIsDisplayed()
        rule.onNodeWithText("내일 · ", substring = true).assertExists()

        // 눌러서 삭제하면 기록과 알람이 함께 사라진다.
        rule.onNodeWithText(sentence).performClick()
        rule.onNodeWithText("삭제").performClick()
        rule.onAllNodesWithText("삭제").onLast().performClick() // "지울까요?" 확인 창
        assertEquals(0, MemoDb.get(app).all().size)
        assertNull(alarms.nextAlarmClock)
    }
}
