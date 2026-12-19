@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.malmemo.app

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.malmemo.core.Category
import com.malmemo.core.MemoAnalyzer
import com.malmemo.core.Repeat
import java.time.LocalDate
import java.time.LocalTime

class MainActivity : ComponentActivity() {
    private val vm: MemoViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Notifications.ensureChannel(this)
        setContent {
            MemoTheme { MemoApp(vm) }
        }
    }

    override fun onResume() {
        super.onResume()
        // 앱으로 돌아올 때마다 컴퓨터에서 바뀐 내용을 받아 온다.
        vm.syncFile()
    }
}

@Composable
fun MemoTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

private fun categoryColor(category: Category): Color = when (category) {
    Category.WORK -> Color(0xFF3F6FD9)
    Category.APPOINTMENT -> Color(0xFF8E5BD6)
    Category.TODO -> Color(0xFF1E9E8A)
    Category.SHOPPING -> Color(0xFFE08A1E)
    Category.MONEY -> Color(0xFF4C9F38)
    Category.HEALTH -> Color(0xFFD9534F)
    Category.STUDY -> Color(0xFF2A9BC7)
    Category.IDEA -> Color(0xFFC9A400)
    Category.NOTE -> Color(0xFF7A7F87)
}

@Composable
fun MemoApp(vm: MemoViewModel) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<Memo?>(null) }

    val notificationPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("말메모") },
                    actions = { SettingsMenu(vm) },
                )
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("기록") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("일정") })
                }
            }
        },
        bottomBar = { InputBar(onSave = vm::add) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (tab == 0) Timeline(vm.memos) { editing = it }
            else ScheduleList(vm.memos) { editing = it }
        }
    }

    editing?.let { memo ->
        EditDialog(
            memo = memo,
            onDismiss = { editing = null },
            onSave = { vm.update(it); editing = null },
            onDelete = { vm.delete(memo); editing = null },
        )
    }
}

/** 설정 메뉴: 알람을 얼마나 미리 울릴지, 캘린더 연동을 켤지. */
@Composable
private fun SettingsMenu(vm: MemoViewModel) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    // null 이 아니면 캘린더 고르기 창을 띄운다.
    var calendars by remember { mutableStateOf<List<CalendarInfo>?>(null) }
    val calendarPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.values.all { it }) {
                calendars = CalendarSync.writableCalendars(context)
            } else {
                Toast.makeText(context, "캘린더 권한을 허용해야 연동할 수 있습니다.", Toast.LENGTH_LONG).show()
            }
        }

    var showFileSync by remember { mutableStateOf(false) }
    var showCalendarStatus by remember { mutableStateOf(false) }
    val createSyncFile =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) vm.enableFileSync(uri)
        }
    val openSyncFile =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) vm.enableFileSync(uri)
        }

    IconButton(onClick = { open = true }) {
        Icon(Icons.Filled.MoreVert, contentDescription = "설정")
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        Text(
            "알람 울리는 때",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Settings.leadOptions.forEach { (minutes, label) ->
            DropdownMenuItem(
                text = { Text(label) },
                onClick = { vm.changeLeadMinutes(minutes); open = false },
                trailingIcon = {
                    if (minutes == vm.leadMinutes) Icon(Icons.Filled.Check, contentDescription = "선택됨")
                },
            )
        }
        HorizontalDivider()
        val calendarName = vm.calendarName
        DropdownMenuItem(
            text = {
                Column {
                    Text("캘린더 연동")
                    Text(
                        calendarName ?: "꺼짐 · 눌러서 켜기",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            onClick = {
                open = false
                when {
                    calendarName != null -> showCalendarStatus = true
                    CalendarSync.hasPermission(context) -> calendars = CalendarSync.writableCalendars(context)
                    else -> calendarPermission.launch(CalendarSync.permissions)
                }
            },
            trailingIcon = {
                if (calendarName != null) Icon(Icons.Filled.Check, contentDescription = "켜짐")
            },
        )
        DropdownMenuItem(
            text = {
                Column {
                    Text("컴퓨터와 연동")
                    Text(
                        vm.syncFileName ?: "꺼짐 · 눌러서 켜기",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            onClick = { open = false; showFileSync = true },
            trailingIcon = {
                if (vm.syncFileName != null) Icon(Icons.Filled.Check, contentDescription = "켜짐")
            },
        )
    }

    if (showFileSync) {
        val fileName = vm.syncFileName
        AlertDialog(
            onDismissRequest = { showFileSync = false },
            title = { Text("컴퓨터와 연동") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "컴퓨터용 말메모와 같은 연동 파일 하나를 함께 쓰면 기록이 서로 맞춰집니다. " +
                            "구글 드라이브처럼 컴퓨터에서도 보이는 곳에 파일을 두세요. " +
                            "이 앱은 인터넷을 쓰지 않고, 파일을 올리고 내리는 일은 드라이브 앱이 합니다."
                    )
                    if (fileName == null) {
                        OutlinedButton(onClick = { createSyncFile.launch("malmemo-sync.json") }) { Text("새 연동 파일 만들기") }
                        OutlinedButton(onClick = { openSyncFile.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }) {
                            Text("컴퓨터에서 만든 연동 파일 고르기")
                        }
                    } else {
                        Text("연동 파일: $fileName", color = MaterialTheme.colorScheme.primary)
                        vm.syncMessage?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
                        OutlinedButton(onClick = { vm.syncFile() }) { Text("지금 연동") }
                        TextButton(onClick = { vm.disableFileSync() }) {
                            Text("연동 끊기", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showFileSync = false }) { Text("닫기") } },
        )
    }

    if (showCalendarStatus) {
        CalendarStatusDialog(
            vm = vm,
            onPickAnother = { showCalendarStatus = false; calendars = CalendarSync.writableCalendars(context) },
            onDismiss = { showCalendarStatus = false },
        )
    }

    calendars?.let { list ->
        AlertDialog(
            onDismissRequest = { calendars = null },
            title = { Text(if (list.isEmpty()) "캘린더가 없습니다" else "일정을 넣을 캘린더") },
            text = {
                if (list.isEmpty()) {
                    Text("일정을 써 넣을 수 있는 캘린더를 찾지 못했습니다. 휴대폰 설정에서 구글 계정을 추가하고 캘린더 동기화를 켠 뒤 다시 시도해 주세요.")
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        list.forEach { calendar ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        vm.enableCalendar(calendar)
                                        calendars = null
                                        Toast.makeText(
                                            context, "이제 일정이 '${calendar.name}' 캘린더에 자동으로 들어갑니다.", Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                    .padding(vertical = 10.dp),
                            ) {
                                Text(calendar.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    if (calendar.isGoogle) "구글 · ${calendar.account}"
                                    else "구글 아님 (구글 캘린더에 안 나타남) · ${calendar.account}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { calendars = null }) { Text("닫기") } },
        )
    }
}

/** 캘린더 연동이 실제로 되고 있는지 보여 주는 창. 캘린더를 직접 들여다본 결과를 적는다. */
@Composable
private fun CalendarStatusDialog(vm: MemoViewModel, onPickAnother: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var status by remember { mutableStateOf(vm.calendarStatus()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("캘린더 연동") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val calendar = status.calendar
                if (calendar != null) {
                    Text(
                        "${calendar.name}\n" + (if (calendar.isGoogle) "구글 · " else "구글 아님 · ") + calendar.account,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                status.warnings.forEach { Text("⚠ $it", color = MaterialTheme.colorScheme.error) }
                status.lastError?.let { Text("⚠ 마지막으로 넣다가 실패했습니다: $it", color = MaterialTheme.colorScheme.error) }
                Text("휴대폰 캘린더에 들어간 일정: ${status.inCalendar}건")
                if (calendar?.isGoogle == true) {
                    Text("그중 구글에 올라간 일정: ${status.uploaded}건")
                    if (status.uploaded < status.inCalendar) {
                        Text(
                            "아직 올라가지 않은 ${status.inCalendar - status.uploaded}건은 휴대폰이 인터넷에 연결되면 올라갑니다. " +
                                "'지금 동기화'를 누르고 잠시 뒤 이 창을 다시 열어 보세요.",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                if (status.missing > 0) Text("캘린더에서 사라진 일정: ${status.missing}건 ('지금 동기화'로 다시 넣습니다)")
                if (status.notInserted > 0) Text("아직 넣지 못한 일정: ${status.notInserted}건 ('지금 동기화'로 넣습니다)")
                OutlinedButton(onClick = {
                    vm.resyncCalendar()
                    status = vm.calendarStatus()
                    Toast.makeText(context, "빠진 일정을 넣고 동기화를 요청했습니다.", Toast.LENGTH_SHORT).show()
                }) { Text("지금 동기화") }
                OutlinedButton(onClick = onPickAnother) { Text("다른 캘린더 고르기") }
                TextButton(onClick = {
                    vm.disableCalendar()
                    onDismiss()
                    Toast.makeText(context, "캘린더 연동을 껐습니다. 이미 들어간 일정은 캘린더에 남습니다.", Toast.LENGTH_LONG).show()
                }) { Text("연동 끄기", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

// ---------------------------------------------------------------- 기록 탭

/** 모든 기록을 쓴 날짜별로 묶어 최신순으로 보여 준다. */
@Composable
private fun Timeline(memos: List<Memo>, onClick: (Memo) -> Unit) {
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val categories = remember(memos) { Category.entries.filter { c -> memos.any { it.category == c } } }
    val shown = remember(memos, filter) {
        if (filter == null) memos else memos.filter { it.category.name == filter }
    }
    val groups = remember(shown) {
        shown.groupBy { toLocalDateTime(it.createdAt).toLocalDate() }.toSortedMap(reverseOrder())
    }

    if (memos.isEmpty()) {
        EmptyHint("아직 기록이 없습니다.\n아래에 글로 쓰거나 마이크를 눌러 말해 보세요.\n\n예) 내일 오후 3시에 치과 예약")
        return
    }
    Column {
        if (categories.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("전체") })
                }
                items(categories) { c ->
                    FilterChip(
                        selected = filter == c.name,
                        onClick = { filter = if (filter == c.name) null else c.name },
                        label = { Text(c.label) },
                    )
                }
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            groups.forEach { (date, list) ->
                item(key = "day-$date") { DayHeader(formatDay(date), null) }
                items(list, key = { it.id }) { memo -> MemoCard(memo, onClick = { onClick(memo) }) }
            }
        }
    }
}

// ---------------------------------------------------------------- 일정 탭

/** 메모에서 찾아낸 일정을 일정 날짜별로 보여 준다. 다가오는 일정이 위, 지난 일정이 아래. */
@Composable
private fun ScheduleList(memos: List<Memo>, onClick: (Memo) -> Unit) {
    val now = System.currentTimeMillis()
    val today = LocalDate.now()
    // 반복 일정은 다가오는 회차의 날짜에 놓는다.
    val events = memos.mapNotNull { m -> m.displayEventAt(now)?.let { m to it } }
    val (upcoming, past) = events.partition { (m, _) -> m.isUpcoming(now) }
    val upcomingGroups = upcoming.sortedBy { it.second }
        .groupBy({ toLocalDateTime(it.second).toLocalDate() }, { it.first })

    if (events.isEmpty()) {
        EmptyHint("아직 일정이 없습니다.\n날짜나 시간이 들어간 문장을 기록하면\n여기에 일정이 자동으로 생깁니다.")
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (upcoming.isEmpty()) {
            item(key = "none") {
                Text(
                    "다가오는 일정이 없습니다.",
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        upcomingGroups.forEach { (date, list) ->
            item(key = "day-$date") { DayHeader(formatDay(date, today), dDay(date, today)) }
            items(list, key = { it.id }) { memo -> MemoCard(memo, showCreated = false, onClick = { onClick(memo) }) }
        }
        if (past.isNotEmpty()) {
            item(key = "past") { DayHeader("지난 일정", null) }
            items(past.sortedByDescending { it.second }.map { it.first }, key = { it.id }) { memo ->
                Box(Modifier.alpha(0.55f)) {
                    MemoCard(memo, showCreated = false, onClick = { onClick(memo) })
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 공통 조각

@Composable
private fun EmptyHint(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DayHeader(title: String, badge: String?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (badge != null) {
            Text(badge, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun CategoryPill(category: Category) {
    Surface(color = categoryColor(category).copy(alpha = 0.2f), shape = RoundedCornerShape(50)) {
        Text(
            category.label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun MemoCard(memo: Memo, showCreated: Boolean = true, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(memo.text, style = MaterialTheme.typography.bodyLarge)
            memo.displayEventAt(System.currentTimeMillis())?.let { at ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "📅 " + formatSchedule(at, memo.allDay, memo.repeat) + if (memo.alarmOn) "  🔔" else "",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryPill(memo.category)
                Spacer(Modifier.weight(1f))
                if (showCreated) {
                    Text(
                        formatTime(memo.createdAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 입력 막대

/** 화면 아래 입력 막대: 글로 쓰거나 마이크로 말해서 기록한다. */
@Composable
private fun InputBar(onSave: (String) -> Unit) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var spokenBase by remember { mutableStateOf("") }
    val speech = remember { SpeechInput(context) }
    DisposableEffect(Unit) { onDispose { speech.destroy() } }

    // 듣는 동안에는 화면이 꺼지지 않게 한다.
    val view = LocalView.current
    DisposableEffect(listening) {
        view.keepScreenOn = listening
        onDispose { view.keepScreenOn = false }
    }
    // 앱이 화면에서 사라지면 마이크를 끈다. (뒤에서 몰래 듣지 않는다)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && listening) {
                listening = false
                speech.cancel()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun join(spoken: String): String =
        if (spokenBase.isBlank()) spoken else if (spoken.isBlank()) spokenBase else "$spokenBase $spoken"

    // 마이크는 한 번 켜면 다시 누를 때까지 켜져 있다. 말이 끊겨도 계속 듣고, 들은 말은 이어 붙인다.
    fun startListening() {
        spokenBase = text.trim()
        notice = null
        listening = true
        speech.start(
            onPartial = { text = join(it) },
            onSegment = { spokenBase = join(it); text = spokenBase },
            onStopped = { notice = it; listening = false },
        )
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startListening() else notice = "말로 입력하려면 마이크 권한을 허용해 주세요."
    }

    // 입력하는 동안 어떻게 분류되고 어떤 일정이 잡힐지 미리 보여 준다.
    val preview = remember(text) { if (text.isBlank()) null else MemoAnalyzer.analyze(text) }

    Surface(
        tonalElevation = 3.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                .padding(horizontal = 8.dp, vertical = 8.dp),
        ) {
            val status = when {
                notice != null && !listening -> notice
                preview != null -> "자동 분류: ${preview.category.label}" +
                    (preview.eventAt?.let { "  ·  📅 " + formatSchedule(it, preview.allDay, preview.repeat) + " 🔔" } ?: "")
                else -> null
            }
            if (listening) {
                Text(
                    "🔴 듣는 중 · 마이크를 다시 누를 때까지 계속 받아 적습니다",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 2.dp),
                )
            }
            if (status != null) {
                Text(
                    status,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (notice != null && !listening) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
                )
            }
            Row(verticalAlignment = Alignment.Bottom) {
                FilledTonalIconButton(
                    onClick = {
                        if (listening) {
                            // 누르는 즉시 꺼진 것으로 보여 준다. 말하던 토막은 마저 받아 적는다.
                            listening = false
                            speech.stop()
                        } else if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            startListening()
                        } else {
                            micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    colors = if (listening) IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ) else IconButtonDefaults.filledTonalIconButtonColors(),
                    modifier = Modifier.size(56.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_mic),
                        contentDescription = if (listening) "듣기 끝내기" else "말로 입력",
                        modifier = Modifier.size(28.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        notice = null
                        // 손으로 고친 내용 뒤에 이어서 받아 적는다. 꺼진 뒤라면 늦게 오는 결과는 버린다.
                        if (listening) spokenBase = it.trim() else speech.cancel()
                    },
                    placeholder = { Text("메모를 쓰거나 말해 보세요") },
                    modifier = Modifier.weight(1f),
                    maxLines = 5,
                )
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    enabled = text.isNotBlank(),
                    onClick = {
                        onSave(text)
                        text = ""
                        spokenBase = ""
                        notice = null
                        // 마이크가 켜져 있으면 그대로 두고 다음 기록을 이어서 받는다.
                        if (listening) speech.startFresh() else speech.cancel()
                    },
                    modifier = Modifier.size(56.dp),
                ) {
                    Icon(Icons.Filled.Check, contentDescription = "기록하기")
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 수정 창

/** 기록을 눌렀을 때: 내용·분류·일정·알람을 고치거나 지운다. */
@Composable
private fun EditDialog(memo: Memo, onDismiss: () -> Unit, onSave: (Memo) -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val initial = memo.eventAt?.let { toLocalDateTime(it) }
    var text by remember { mutableStateOf(memo.text) }
    var category by remember { mutableStateOf(memo.category) }
    var date by remember { mutableStateOf(initial?.toLocalDate()) }
    var time by remember { mutableStateOf(if (memo.allDay) null else initial?.toLocalTime()) }
    var alarmOn by remember { mutableStateOf(memo.alarmOn) }
    var repeat by remember { mutableStateOf(memo.repeat) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun eventMillis(): Long? = date?.let { d -> toMillis(time?.let { d.atTime(it) } ?: d.atStartOfDay()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("기록 수정") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 6,
                )
                TextButton(onClick = {
                    // 메모를 쓴 시점을 기준으로 다시 읽는다. ("내일" = 쓴 날의 다음 날)
                    val result = MemoAnalyzer.analyze(text, memo.createdAt)
                    category = result.category
                    val dt = result.eventAt?.let { toLocalDateTime(it) }
                    date = dt?.toLocalDate()
                    time = if (result.allDay) null else dt?.toLocalTime()
                    repeat = result.repeat
                }) { Text("문장을 다시 읽어 자동 분류") }

                Text("분류", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Category.entries.forEach { c ->
                        FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c.label) })
                    }
                }

                Text("일정", style = MaterialTheme.typography.labelLarge)
                Text(
                    eventMillis()?.let { formatSchedule(it, time == null, repeat) } ?: "일정 없음",
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        val d = date ?: LocalDate.now()
                        DatePickerDialog(
                            context,
                            { _, y, m, day -> date = LocalDate.of(y, m + 1, day) },
                            d.year, d.monthValue - 1, d.dayOfMonth,
                        ).show()
                    }) { Text("날짜") }
                    OutlinedButton(onClick = {
                        val t = time ?: LocalTime.of(9, 0)
                        TimePickerDialog(
                            context,
                            { _, h, min ->
                                time = LocalTime.of(h, min)
                                if (date == null) date = LocalDate.now()
                            },
                            t.hour, t.minute, false,
                        ).show()
                    }) { Text("시간") }
                    if (time != null) {
                        TextButton(onClick = { time = null }) { Text("하루 종일") }
                    }
                    if (date != null) {
                        TextButton(onClick = { date = null; time = null; repeat = Repeat.NONE }) { Text("일정 없애기") }
                    }
                }
                if (date != null) {
                    Text("반복", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Repeat.entries.forEach { r ->
                            FilterChip(selected = repeat == r, onClick = { repeat = r }, label = { Text(r.label) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("알람", modifier = Modifier.weight(1f))
                        Switch(checked = alarmOn, onCheckedChange = { alarmOn = it })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = {
                    onSave(
                        memo.copy(
                            text = text.trim(),
                            category = category,
                            eventAt = eventMillis(),
                            allDay = date != null && time == null,
                            alarmOn = alarmOn,
                            repeat = if (date == null) Repeat.NONE else repeat,
                        )
                    )
                },
            ) { Text("저장") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmDelete = true }) {
                    Text("삭제", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDismiss) { Text("취소") }
            }
        },
    )

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("이 기록을 지울까요?") },
            text = { Text("지운 기록은 되돌릴 수 없습니다.") },
            confirmButton = {
                TextButton(onClick = onDelete) { Text("삭제", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } },
        )
    }
}
