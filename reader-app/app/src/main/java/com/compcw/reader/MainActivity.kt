package com.compcw.reader

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { App() } }
    }
}

@Composable
private fun App() {
    val ctx = LocalContext.current
    val lib = remember { Library(ctx.applicationContext) }
    var open by remember { mutableStateOf<Session?>(null) }
    val s = open
    if (s == null) {
        Shelf(lib) { b ->
            try {
                open = Session(ctx, lib, b, lib.open(b), lib.look())
            } catch (e: Exception) {
                Toast.makeText(ctx, "책을 열 수 없어요. 다시 가져와 주세요.", Toast.LENGTH_LONG).show()
            }
        }
    } else {
        ReaderScreen(s) { open = null } // 닫기는 화면이 사라질 때 ReaderScreen 이 한다
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Shelf(lib: Library, onOpen: (Book) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var books by remember { mutableStateOf(lib.books()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var update by remember { mutableStateOf<Updater.Info?>(null) }

    val hour = LocalTime.now().hour
    var look by remember { mutableStateOf(lib.look()) }
    var hidden by remember { mutableStateOf(lib.hidden()) }
    var manage by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Book?>(null) }
    val th = Theme.of(look.theme)
    val bg = Color(look.tint(th.bg, hour))
    val fg = Color(look.tint(th.fg, hour))
    val dim = Color(look.tint(th.dim, hour))
    val box = Color(look.tint(th.box, hour))

    LaunchedEffect(look.theme) {
        val w = (ctx as ComponentActivity).window
        @Suppress("DEPRECATION")
        w.statusBarColor = bg.toArgb()
        @Suppress("DEPRECATION")
        w.navigationBarColor = bg.toArgb()
        WindowCompat.getInsetsController(w, w.decorView).apply {
            isAppearanceLightStatusBars = !th.night
            isAppearanceLightNavigationBars = !th.night
        }
    }

    /** auto: 앱을 열 때 저절로 하는 확인. 인터넷이 없으면 조용히 넘어간다. */
    fun run(auto: Boolean, work: ((String) -> Unit) -> SyncResult) {
        if (busy) return
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { work { m -> scope.launch { status = m } } } }
            books = lib.books()
            hidden = lib.hidden()
            busy = false
            status = r.fold(
                { x ->
                    val parts = ArrayList<String>()
                    if (x.added > 0) parts.add("새 책 ${x.added}권")
                    if (x.updated > 0) parts.add("바뀐 책 ${x.updated}권")
                    if (x.failed.isNotEmpty()) parts.add("못 가져온 책: ${x.failed.joinToString()}")
                    when {
                        parts.isNotEmpty() -> parts.joinToString(" · ")
                        auto -> ""
                        books.isEmpty() -> "이 폴더에서 책을 찾지 못했어요."
                        else -> "새로 가져올 책이 없어요."
                    }
                },
                { e ->
                    when {
                        e is SecurityException -> "폴더 연결이 풀렸어요. ‘폴더 고르기’로 다시 골라 주세요."
                        auto -> "지금은 드라이브에 연결할 수 없어요. 저장된 책은 그대로 읽을 수 있어요."
                        else -> "가져오지 못했어요. 인터넷과 드라이브 앱을 확인해 주세요."
                    }
                },
            )
        }
    }

    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            lib.treeUri = uri.toString()
            run(false) { lib.sync(it) }
        }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { l: List<Uri> ->
        if (l.isNotEmpty()) run(false) { lib.addFiles(l, it) }
    }

    val saveTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            status = withContext(Dispatchers.IO) { runCatching { lib.backup(uri) } }
                .fold({ "백업했어요." }, { "백업하지 못했어요. 저장할 곳을 바꿔 다시 해 보세요." })
        }
    }
    val readFrom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            status = withContext(Dispatchers.IO) { runCatching { lib.restore(uri) } }
                .fold({ "되돌렸어요. 책 ${it.books}권의 기록, 형광펜 ${it.notes}개를 더했어요." }, { "우리집 서재의 백업 파일이 아니거나 깨진 파일이에요. 바뀐 것은 없어요." })
            look = lib.look()
            books = lib.books()
            hidden = lib.hidden()
        }
    }

    fun putAway(b: Book, erase: Boolean) {
        lib.hide(b, erase)
        books = lib.books()
        hidden = lib.hidden()
        picked = null
        status = if (erase) "‘${b.title}’ 을(를) 태블릿에서 지웠어요." else "‘${b.title}’ 을(를) 숨겼어요."
    }

    picked?.let { b -> BookDialog(b, box, fg, dim, { putAway(b, false) }, { putAway(b, true) }) { picked = null } }
    if (manage) {
        ManageDialog(
            hidden, box, fg, dim,
            backup = {
                manage = false
                saveTo.launch("우리집서재_백업_${LocalDate.now()}.json")
            },
            restore = {
                manage = false
                readFrom.launch(arrayOf("*/*"))
            },
            show = { h ->
                lib.unhide(h.id)
                books = lib.books()
                hidden = lib.hidden()
                if (h.erased) {
                    manage = false
                    if (lib.treeUri != null) run(false) { lib.sync(it) } else status = "‘파일로 추가’에서 책 파일을 다시 골라 주세요."
                }
            },
            close = { manage = false },
        )
    }

    LaunchedEffect(Unit) {
        if (lib.treeUri != null) run(true) { lib.sync(it) }
        update = withContext(Dispatchers.IO) { runCatching { Updater.check() }.getOrNull() }
    }

    val last = books.mapNotNull { b -> lib.place(b.id)?.let { b to it } }.maxByOrNull { it.second.time }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        modifier = Modifier.fillMaxSize().background(bg),
        contentPadding = PaddingValues(28.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("우리집 서재", color = fg, fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (lib.treeUri != null) Pill(if (busy) "가져오는 중…" else "새 책 확인", fg) { run(false) { lib.sync(it) } }
                    Pill("폴더 고르기", fg) { if (!busy) folder.launch(null) }
                    Pill("파일로 추가", fg) { if (!busy) files.launch(arrayOf("*/*")) }
                    Pill("관리", fg) { if (!busy) manage = true }
                }
                if (status.isNotEmpty()) Text(status, color = dim, fontSize = 15.sp)
                update?.let { u ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(box).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("새 버전이 나왔어요 (${u.code})", color = fg, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        Pill("업데이트", fg) {
                            scope.launch {
                                status = "새 버전을 받는 중…"
                                status = runCatching {
                                    val f = withContext(Dispatchers.IO) { Updater.download(ctx, u) }
                                    if (Updater.install(ctx, f)) "" else "이 앱의 ‘알 수 없는 앱 설치’를 허용한 뒤 다시 눌러 주세요."
                                }.getOrDefault("새 버전을 받지 못했어요.")
                            }
                        }
                    }
                }
                if (books.isEmpty() && hidden.isEmpty() && !busy) {
                    Text(
                        "‘폴더 고르기’를 눌러 구글 드라이브의 전자책_아카이브 폴더를 골라 주세요.\n" +
                            "한 번 가져온 책은 태블릿에 저장되어 인터넷 없이도 읽을 수 있어요.\n" +
                            "폴더가 골라지지 않으면 ‘파일로 추가’에서 책 파일을 직접 고르세요.",
                        color = fg, fontSize = 17.sp, lineHeight = 28.sp, modifier = Modifier.padding(top = 24.dp),
                    )
                }
                if (last != null) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(box).clickable { onOpen(last.first) }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Cover(lib, last.first, fg, box, Modifier.width(72.dp))
                        Column(Modifier.weight(1f).padding(start = 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("이어 읽기", color = dim, fontSize = 14.sp)
                            Text(last.first.title, color = fg, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Progress(last.second.percent, fg)
                        }
                    }
                }
            }
        }
        items(books, key = { it.id }) { b ->
            Column(Modifier.clickable { onOpen(b) }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Cover(lib, b, fg, box, Modifier.fillMaxWidth())
                Row {
                    Text(
                        b.title, color = fg, fontSize = 15.sp, lineHeight = 21.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).clickable { if (!busy) picked = b }
                            .semantics { contentDescription = "${b.title} 책 관리" },
                        contentAlignment = Alignment.TopCenter,
                    ) { Text("⋯", color = dim, fontSize = 20.sp) }
                }
                Progress(lib.place(b.id)?.percent ?: 0, fg)
            }
        }
    }
}

@Composable
private fun Progress(p: Int, fg: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(fg.copy(alpha = .15f))) {
            Box(Modifier.fillMaxWidth(p / 100f).height(4.dp).background(fg.copy(alpha = .65f)))
        }
        Text(if (p == 0) "  새 책" else "  $p%", color = fg.copy(alpha = .75f), fontSize = 13.sp)
    }
}

@Composable
private fun Cover(lib: Library, b: Book, fg: Color, box: Color, modifier: Modifier) {
    val img by produceState<ImageBitmap?>(null, b.id, b.stamp) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(lib.coverFile(b).path)?.asImageBitmap() }
    }
    Box(modifier.aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(box), contentAlignment = Alignment.Center) {
        val i = img
        if (i != null) Image(i, b.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(b.title, color = fg, fontSize = 14.sp, modifier = Modifier.padding(12.dp))
    }
}
