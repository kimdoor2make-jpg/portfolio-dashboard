package com.malmemo.app

import android.app.AlarmManager
import android.app.Application
import android.database.sqlite.SQLiteDatabase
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.io.File

/** 연동 파일을 흉내 내는 가짜: 내용을 글자로 들고 있고, 몇 번 썼는지 센다. */
class FakeFile(var text: String = "") : FileSync.Io {
    var writes = 0
    override fun read() = text
    override fun write(text: String) {
        this.text = text
        writes++
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FileSyncTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val alarms: AlarmManager = app.getSystemService(AlarmManager::class.java)
    private val now = System.currentTimeMillis()
    private val tomorrow = now + 24 * 3_600_000L

    private fun memo(uid: String, text: String, updatedAt: Long, eventAt: Long? = null) = Memo(
        text = text, createdAt = now, category = Category.NOTE, eventAt = eventAt, uid = uid, updatedAt = updatedAt,
    )

    @Before
    fun setUp() = ShadowAlarmManager.setCanScheduleExactAlarms(true)

    @After
    fun tearDown() = MemoDb.closeForTest()

    @Test
    fun mergesBothWaysAndCarriesDeletes() {
        val db = MemoDb.get(app)
        db.insert(memo("a", "폰에서 쓴 메모", updatedAt = 100))
        db.insert(memo("c", "둘 다 있는 메모 (폰이 최신)", updatedAt = 300))

        // 컴퓨터가 써 둔 연동 파일: 새 일정 b, 그리고 c 의 옛 내용
        val file = FakeFile(
            FileSync.toJson(
                listOf(
                    memo("b", "컴퓨터에서 쓴 일정", updatedAt = 200, eventAt = tomorrow),
                    memo("c", "둘 다 있는 메모 (옛 내용)", updatedAt = 250),
                )
            )
        )
        assertTrue(FileSync.sync(app, file).contains("컴퓨터에서 온 변경 1건"))

        // 받기: b 가 들어오고 알람이 걸린다. c 는 폰의 최신 내용이 유지된다.
        val texts = db.all().associate { it.uid to it.text }
        assertEquals(setOf("a", "b", "c"), texts.keys)
        assertEquals("둘 다 있는 메모 (폰이 최신)", texts["c"])
        assertEquals(tomorrow, alarms.nextAlarmClock?.triggerTime)

        // 보내기: 파일에는 이제 셋 다 있고 c 는 최신 내용이다.
        val inFile = FileSync.fromJson(file.text).associateBy { it.uid }
        assertEquals(setOf("a", "b", "c"), inFile.keys)
        assertEquals("둘 다 있는 메모 (폰이 최신)", inFile.getValue("c").text)

        // 바뀐 게 없으면 파일을 다시 쓰지 않는다.
        val writes = file.writes
        assertTrue(FileSync.sync(app, file).contains("변경 없음"))
        assertEquals(writes, file.writes)

        // 컴퓨터에서 b 의 시간을 고치면 폰의 알람도 따라 바뀐다.
        file.text = FileSync.toJson(inFile.values.map { if (it.uid == "b") it.copy(eventAt = tomorrow + 3_600_000L, updatedAt = 400) else it })
        FileSync.sync(app, file)
        assertEquals(tomorrow + 3_600_000L, alarms.nextAlarmClock?.triggerTime)

        // 컴퓨터에서 b 를 지우면 폰에서도 사라지고 알람이 꺼진다.
        file.text = FileSync.toJson(FileSync.fromJson(file.text).map { if (it.uid == "b") FileSync.tombstone(it, 500) else it })
        FileSync.sync(app, file)
        assertEquals(setOf("a", "c"), db.all().map { it.uid }.toSet())
        assertNull(alarms.nextAlarmClock)

        // 폰에서 a 를 지우면 지움 표시가 파일로 나간다.
        db.update(FileSync.tombstone(db.all().first { it.uid == "a" }, 600))
        assertTrue(FileSync.sync(app, file).contains("보냄"))
        val a = FileSync.fromJson(file.text).first { it.uid == "a" }
        assertTrue(a.deleted)
        assertEquals("", a.text)
    }

    @Test
    fun neverOverwritesAnUnreadableFile() {
        MemoDb.get(app).insert(memo("a", "폰 메모", updatedAt = 1))
        for (broken in listOf("{ 반쯤 올라온 파일", """{"app":"other","memos":[]}""")) {
            val file = FakeFile(broken)
            assertTrue(FileSync.sync(app, file).startsWith("연동 실패"))
            assertEquals(0, file.writes)
            assertEquals(broken, file.text)
        }
        // 새로 만든 빈 파일에는 폰의 기록을 채운다.
        val empty = FakeFile("")
        FileSync.sync(app, empty)
        assertEquals(listOf("a"), FileSync.fromJson(empty.text).map { it.uid })
    }

    @Test
    fun readsTheSameFileFormatAsTheDesktopApp() {
        // 컴퓨터 앱의 테스트(desktop/test-ui.js)도 같은 견본 파일을 읽는다.
        val memos = FileSync.fromJson(File("../fixtures/sync-sample.json").readText())
        assertEquals(3, memos.size)
        val weekly = memos.first { it.uid == "sample-1" }
        assertEquals(Category.WORK, weekly.category)
        assertEquals(Repeat.WEEKLY, weekly.repeat)
        assertEquals(1797814800000L, weekly.eventAt)
        assertNull(memos.first { it.uid == "sample-2" }.eventAt)
        assertTrue(memos.first { it.uid == "sample-3" }.deleted)
        // 다시 써도 내용이 그대로다.
        assertEquals(memos, FileSync.fromJson(FileSync.toJson(memos)))
    }

    @Test
    fun keepsRecordsWhenUpgradingFromTheFirstVersion() {
        // 맨 처음 배포한 앱(DB 1판)이 만든 파일을 그대로 만든다.
        val path = app.getDatabasePath("memos.db").apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
            old.execSQL(
                """CREATE TABLE memos (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL,
                   created_at INTEGER NOT NULL, category TEXT NOT NULL, event_at INTEGER,
                   all_day INTEGER NOT NULL DEFAULT 0, alarm_on INTEGER NOT NULL DEFAULT 1)"""
            )
            old.execSQL("INSERT INTO memos (text, created_at, category, event_at) VALUES ('옛 기록 1', 1000, 'HEALTH', 5000)")
            old.execSQL("INSERT INTO memos (text, created_at, category) VALUES ('옛 기록 2', 2000, 'NOTE')")
            old.version = 1
        }

        val memos = MemoDb.get(app).all()
        assertEquals(listOf("옛 기록 2", "옛 기록 1"), memos.map { it.text })
        val first = memos.last()
        assertEquals(Category.HEALTH, first.category)
        assertEquals(5000L, first.eventAt)
        assertEquals(Repeat.NONE, first.repeat)
        assertEquals(1000L, first.updatedAt)
        assertFalse(first.deleted)
        // 기록마다 서로 다른 고유 이름이 붙는다.
        assertNotNull(first.uid.takeIf { it.isNotEmpty() })
        assertEquals(2, memos.map { it.uid }.toSet().size)
    }
}
