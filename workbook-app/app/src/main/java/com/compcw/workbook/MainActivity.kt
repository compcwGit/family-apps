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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(applicationContext)
        setContent { MaterialTheme { App(store) } }
    }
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
    var unlockAll by remember { mutableStateOf(false) }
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
            unlockAll = unlockAll,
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
                unlockAll = unlockAll,
                onUnlockAll = { unlockAll = it },
                onBack = { refresh++; screen = Screen.Home },
            )
        }
    }
}

@Composable
fun HomeScreen(
    store: Store,
    refresh: Int,
    unlockAll: Boolean,
    update: Updater.Info?,
    updateMsg: String,
    onUpdate: () -> Unit,
    onOpen: (Lesson) -> Unit,
    onParent: () -> Unit,
) {
    var updatePin by remember { mutableStateOf(false) }
    val lessons by produceState(emptyList<Lesson>(), refresh) {
        value = withContext(Dispatchers.IO) { store.lessons() }
    }
    var pinDialog by remember { mutableStateOf(false) }
    val todayIdx = if (lessons.isEmpty()) 0 else
        (LocalDate.now().toEpochDay() - store.startDay).toInt().coerceIn(0, lessons.size - 1)
    val unlockedTo = if (unlockAll) lessons.size - 1 else todayIdx
    // 진행 표시용(완료 상태는 refresh 때마다 다시 읽는다)
    val doneKey = refresh

    Column(Modifier.fillMaxSize().background(Color(0xFFFFF8E1)).padding(24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("📚 오늘의 공부", fontSize = 34.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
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
            val today = lessons[todayIdx]
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(28.dp)) {
                    Text("오늘 할 공부", fontSize = 18.sp)
                    Text(today.title, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                    Text("${today.pageCount}쪽", fontSize = 20.sp)
                    Spacer(Modifier.height(12.dp))
                    val done = store.isDone(today.id) && doneKey >= 0
                    Button(onClick = { onOpen(today) }) {
                        Text(if (done) "⭐ 또 하기" else "시작하기", fontSize = 24.sp)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("나의 공부 기록", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                itemsIndexed(lessons) { i, l ->
                    val open = i <= unlockedTo
                    val done = store.isDone(l.id) && doneKey >= 0
                    val mark = when {
                        done -> "⭐"
                        !open -> "🔒"
                        i == todayIdx -> "👉"
                        else -> "📖"
                    }
                    Column {
                        if (l.folder.isNotEmpty() && (i == 0 || lessons[i - 1].folder != l.folder)) {
                            Text("📁 ${l.folder}", fontSize = 16.sp, color = Color.Gray, modifier = Modifier.padding(top = 10.dp, start = 8.dp))
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clickable(enabled = open) { onOpen(l) }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${i + 1}일째", fontSize = 18.sp, modifier = Modifier.padding(end = 16.dp))
                            Text(
                                l.title,
                                fontSize = 20.sp,
                                color = if (open) Color.Unspecified else Color.Gray,
                                modifier = Modifier.weight(1f),
                            )
                            Text(mark, fontSize = 24.sp)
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
    unlockAll: Boolean,
    onUnlockAll: (Boolean) -> Unit,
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

        Text("3. 진행", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = unlockAll, onCheckedChange = onUnlockAll)
            Text("  모든 공부 잠금 해제 (앱을 닫으면 다시 잠겨요)", fontSize = 16.sp)
        }
        Button(onClick = { confirmReset = true }) { Text("오늘부터 1일째로 다시 시작") }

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
            title = { Text("처음부터 다시 시작할까요?") },
            text = { Text("완료 기록(⭐)이 지워지고 오늘이 1일째가 돼요. 아이가 쓴 필기는 그대로 남아요.") },
            confirmButton = { Button(onClick = { store.resetProgress(); confirmReset = false; status = "1일째로 다시 시작했어요." }) { Text("다시 시작") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("취소") } },
        )
    }
}
