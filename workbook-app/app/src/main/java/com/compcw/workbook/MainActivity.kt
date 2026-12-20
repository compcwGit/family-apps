package com.compcw.workbook

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(applicationContext)
        setContent { MaterialTheme { App(store) } }
    }
}

sealed interface HomeRow {
    data class Header(val folder: String, val count: Int) : HomeRow
    data class Item(val lesson: Lesson, val index: Int) : HomeRow
}

sealed interface Screen {
    data object Home : Screen
    data class Viewer(val lesson: Lesson) : Screen
    data object Parent : Screen
}

@Composable
fun App(store: Store) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var refresh by remember { mutableIntStateOf(0) }
    var update by remember { mutableStateOf<Updater.Info?>(null) }
    var updateMsg by remember { mutableStateOf("") }
    val appCtx = LocalContext.current
    val scope = rememberCoroutineScope()

    // 앱을 열 때마다 드라이브 폴더에서 새 PDF를 가져온다(실패해도 무시).
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { store.sync() } }
        refresh++
        // 새 버전이 있는지 확인(인터넷이 없으면 조용히 넘어감)
        update = withContext(Dispatchers.IO) { runCatching { Updater.check() }.getOrNull() }
    }

    when (val s = screen) {
        is Screen.Home -> HomeScreen(
            store = store,
            refresh = refresh,
            update = update,
            updateMsg = updateMsg,
            onUpdate = {
                val info = update
                if (info != null) scope.launch {
                    updateMsg = "새 버전을 받는 중…"
                    val f = withContext(Dispatchers.IO) { runCatching { Updater.download(appCtx, info) }.getOrNull() }
                    updateMsg = if (f == null) "받기에 실패했어요. 잠시 뒤 다시 해 보세요."
                    else if (Updater.install(appCtx, f)) "" else "'이 앱의 설치 허용'을 켠 뒤 다시 눌러 주세요."
                }
            },
            onOpen = { screen = Screen.Viewer(it) },
            onParent = { screen = Screen.Parent },
        )
        is Screen.Viewer -> {
            BackHandler { screen = Screen.Home }
            ViewerScreen(
                store = store,
                lesson = s.lesson,
                onExit = { screen = Screen.Home },
                onFinished = { refresh++; screen = Screen.Home },
            )
        }
        is Screen.Parent -> {
            BackHandler { refresh++; screen = Screen.Home }
            ParentScreen(
                store = store,
                onBack = { refresh++; screen = Screen.Home },
            )
        }
    }
}

@Composable
fun HomeScreen(
    store: Store,
    refresh: Int,
    update: Updater.Info?,
    updateMsg: String,
    onUpdate: () -> Unit,
    onOpen: (Lesson) -> Unit,
    onParent: () -> Unit,
) {
    var updatePin by remember { mutableStateOf(false) }
    var pinDialog by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var collapsed by remember { mutableStateOf(setOf<String>()) }
    val lessons by produceState(emptyList<Lesson>(), refresh) {
        value = withContext(Dispatchers.IO) { store.lessons() }
    }
    // 학습 완료(다 했어요를 누른 것)와 학습 대기중으로 나눈다. 잠금 없이 모두 열 수 있다.
    val pending = remember(lessons, refresh) { lessons.filter { !store.isDone(it.id) } }
    val finished = remember(lessons, refresh) { lessons.filter { store.isDone(it.id) } }

    Column(Modifier.fillMaxSize().background(Color(0xFFFFF8E1)).padding(24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("📚 공부하기", fontSize = 34.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { pinDialog = true }) { Text("⚙ 부모님", fontSize = 16.sp) }
        }
        if (update != null) {
            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("🔄 새 버전이 있어요 (부모님이 눌러 주세요)", fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Button(onClick = { updatePin = true }) { Text("업데이트") }
                }
            }
        }
        if (updateMsg.isNotEmpty()) Text(updateMsg, fontSize = 14.sp)
        Spacer(Modifier.height(12.dp))

        if (lessons.isEmpty()) {
            Text(
                "아직 공부할 워크북이 없어요.\n'⚙ 부모님'에서 드라이브 폴더를 골라 주세요.",
                fontSize = 22.sp,
            )
        } else {
            val next = pending.firstOrNull()
            if (next != null) {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(28.dp)) {
                        Text("다음에 할 공부", fontSize = 18.sp)
                        Text(next.title, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                        Text("${next.pageCount}쪽", fontSize = 20.sp)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { onOpen(next) }) { Text("시작하기", fontSize = 24.sp) }
                    }
                }
            } else {
                Text("🎉 모든 공부를 다 했어요!", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))

            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("학습 대기중 (${pending.size})", fontSize = 18.sp) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("학습 완료 (${finished.size})", fontSize = 18.sp) })
            }
            val shown = if (tab == 0) pending else finished
            if (shown.isEmpty()) {
                Text(
                    if (tab == 0) "대기 중인 공부가 없어요." else "아직 끝낸 공부가 없어요.",
                    fontSize = 18.sp,
                    modifier = Modifier.padding(16.dp),
                )
            }
            // 폴더 머리글을 누르면 그 폴더의 목록을 접거나 펼친다.
            val rows = remember(shown, collapsed) {
                val out = ArrayList<HomeRow>()
                var last: String? = null
                for ((i, l) in shown.withIndex()) {
                    if (l.folder.isNotEmpty() && l.folder != last) {
                        out.add(HomeRow.Header(l.folder, shown.count { it.folder == l.folder }))
                    }
                    last = l.folder
                    if (l.folder.isEmpty() || l.folder !in collapsed) out.add(HomeRow.Item(l, i))
                }
                out
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(rows) { r ->
                    when (r) {
                        is HomeRow.Header -> {
                            val closed = r.folder in collapsed
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                                    .clickable { collapsed = if (closed) collapsed - r.folder else collapsed + r.folder }
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(if (closed) "▶" else "▼", fontSize = 16.sp, modifier = Modifier.padding(end = 8.dp))
                                Text("📁 ${r.folder}", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Text("${r.count}개", fontSize = 14.sp, color = Color.Gray)
                            }
                        }
                        is HomeRow.Item -> Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clickable { onOpen(r.lesson) }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(r.lesson.title, fontSize = 20.sp, modifier = Modifier.weight(1f))
                            Text("${r.lesson.pageCount}쪽", fontSize = 16.sp, color = Color.Gray, modifier = Modifier.padding(end = 12.dp))
                            Text(if (tab == 1) "⭐" else if (r.index == 0) "👉" else "📖", fontSize = 24.sp)
                        }
                    }
                }
            }
        }
    }

    if (updatePin) {
        PinDialog(
            firstTime = store.pin.isEmpty(),
            check = { it == store.pin },
            onSetPin = { store.pin = it },
            onOk = { updatePin = false; onUpdate() },
            onCancel = { updatePin = false },
        )
    }

    if (pinDialog) {
        PinDialog(
            firstTime = store.pin.isEmpty(),
            check = { it == store.pin },
            onSetPin = { store.pin = it },
            onOk = { pinDialog = false; onParent() },
            onCancel = { pinDialog = false },
        )
    }
}

@Composable
fun PinDialog(
    firstTime: Boolean,
    check: (String) -> Boolean,
    onSetPin: (String) -> Unit,
    onOk: () -> Unit,
    onCancel: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (firstTime) "새 PIN 만들기 (4자리 숫자)" else "부모님 PIN 입력") },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) { text = it; error = false } },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
                if (error) Text("PIN이 맞지 않아요", color = Color.Red)
            }
        },
        confirmButton = {
            Button(onClick = {
                if (firstTime) {
                    if (text.length == 4) { onSetPin(text); onOk() } else error = true
                } else {
                    if (check(text)) onOk() else error = true
                }
            }) { Text("확인") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("취소") } },
    )
}

@Composable
fun ParentScreen(
    store: Store,
    onBack: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var books by remember { mutableStateOf(store.bookNames()) }
    var perDay by remember { mutableStateOf(books.associateWith { store.perDay(it) }) }
    var confirmReset by remember { mutableStateOf(false) }
    var newPin by remember { mutableStateOf("") }
    var deleteBook by remember { mutableStateOf<String?>(null) }
    var deleteFolder by remember { mutableStateOf<String?>(null) }
    var deletedCount by remember { mutableIntStateOf(store.deletedCount()) }

    fun reloadBooks() {
        books = store.bookNames()
        perDay = books.associateWith { store.perDay(it) }
        deletedCount = store.deletedCount()
    }

    fun doSync() {
        scope.launch {
            status = "가져오는 중…"
            val n = withContext(Dispatchers.IO) { runCatching { store.sync() }.getOrElse { -1 } }
            reloadBooks()
            status = if (n < 0) "가져오기에 실패했어요. 폴더를 다시 골라 주세요." else "새로 가져온 파일 ${n}개 (전체 ${books.size}권)"
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            store.treeUri = uri.toString()
            doSync()
        }
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFFFAFAFA)).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 돌아가기", fontSize = 18.sp) }
            Text("부모님 설정", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }

        Text("앱 버전 ${BuildConfig.VERSION_CODE}", fontSize = 14.sp, color = Color.Gray)
        Text("1. 워크북 폴더", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(if (store.treeUri == null) "아직 폴더를 고르지 않았어요." else "폴더 선택됨 (앱을 열 때마다 새 PDF를 자동으로 가져와요)")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { picker.launch(null) }) { Text("폴더 고르기") }
            Button(onClick = { doSync() }, enabled = store.treeUri != null) { Text("지금 가져오기") }
        }
        if (status.isNotEmpty()) Text(status)

        Text("2. 책별 하루 분량 (0 = 한 권을 하루에)", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        if (books.isEmpty()) Text("가져온 PDF가 없어요.")
        var lastFolder: String? = null
        for (b in books) {
            val folder = b.substringBeforeLast('/', "")
            if (folder != lastFolder) {
                lastFolder = folder
                if (folder.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("📁 $folder", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { deleteFolder = folder }) { Text("폴더 삭제", color = Color.Red) }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(b.substringAfterLast('/').removeSuffix(".pdf"), fontSize = 18.sp)
                    Text("전체 ${store.pageCount(b)}쪽", fontSize = 14.sp, color = Color.Gray)
                }
                val n = perDay[b] ?: 0
                TextButton(onClick = { if (n > 0) { store.setPerDay(b, n - 1); perDay = perDay + (b to (n - 1)) } }) { Text("−", fontSize = 28.sp) }
                Text(if (n == 0) "한 권" else "${n}쪽", fontSize = 20.sp, modifier = Modifier.padding(horizontal = 8.dp))
                TextButton(onClick = { store.setPerDay(b, n + 1); perDay = perDay + (b to (n + 1)) }) { Text("+", fontSize = 28.sp) }
                TextButton(onClick = { deleteBook = b }) { Text("삭제", color = Color.Red) }
            }
        }
        if (deletedCount > 0) {
            Button(onClick = { store.restoreDeleted(); reloadBooks(); doSync() }) { Text("지운 워크북 ${deletedCount}개 다시 가져오기") }
        }
        Text("순서는 폴더 없는 책 → 폴더별(이름순) → 파일 이름순이에요. 순서를 바꾸려면 폴더·파일 이름 앞에 01_, 02_ 를 붙이세요.", fontSize = 14.sp, color = Color.Gray)

        Text("3. 완료 기록", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Button(onClick = { confirmReset = true }) { Text("완료 기록 모두 지우기") }

        Text("4. PIN 바꾸기", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = newPin,
                onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) newPin = it },
                singleLine = true,
                label = { Text("새 PIN 4자리") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            )
            Button(onClick = { if (newPin.length == 4) { store.pin = newPin; newPin = ""; status = "PIN을 바꿨어요." } }) { Text("변경") }
        }
    }

    val delBook = deleteBook
    if (delBook != null) {
        AlertDialog(
            onDismissRequest = { deleteBook = null },
            title = { Text("이 워크북을 지울까요?") },
            text = { Text("${delBook.substringAfterLast('/').removeSuffix(".pdf")}\n\n이 앱에서만 지워져요(드라이브 원본은 그대로). 아이가 쓴 필기와 완료 기록도 함께 지워지고, 지운 뒤에는 다시 가져오지 않아요.") },
            confirmButton = { Button(onClick = { store.deleteBook(delBook); deleteBook = null; reloadBooks() }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { deleteBook = null }) { Text("취소") } },
        )
    }
    val delFolder = deleteFolder
    if (delFolder != null) {
        AlertDialog(
            onDismissRequest = { deleteFolder = null },
            title = { Text("폴더 전체를 지울까요?") },
            text = { Text("📁 $delFolder 안의 워크북 전부가 이 앱에서 지워져요(드라이브 원본은 그대로). 필기와 완료 기록도 함께 지워지고, 지운 뒤에는 다시 가져오지 않아요.") },
            confirmButton = { Button(onClick = { store.deleteFolder(delFolder); deleteFolder = null; reloadBooks() }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { deleteFolder = null }) { Text("취소") } },
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("완료 기록을 모두 지울까요?") },
            text = { Text("완료 기록(⭐)이 모두 지워지고 모든 공부가 다시 '학습 대기중'이 돼요. 아이가 쓴 필기는 그대로 남아요.") },
            confirmButton = { Button(onClick = { store.resetProgress(); confirmReset = false; status = "완료 기록을 지웠어요." }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("취소") } },
        )
    }
}
