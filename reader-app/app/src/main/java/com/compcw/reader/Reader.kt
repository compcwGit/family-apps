package com.compcw.reader

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color as AColor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.time.LocalTime

/** 손으로 고른 글 */
data class Picked(val s: Int, val e: Int, val text: String)

/** 본문 검색 결과 한 줄 */
data class Found(val chapter: Int, val s: Int, val e: Int, val percent: Int, val before: String, val hit: String, val after: String)

private const val HOST = "book.local"

/** 책 한 권을 열어 둔 상태. 웹 화면(reader.js)과 앱 사이를 잇는다. */
class Session(ctx: Context, private val lib: Library, val book: Book, val source: BookSource, firstLook: Look) {
    var look by mutableStateOf(firstLook)
        private set
    var chapter by mutableIntStateOf(0)
        private set
    var page by mutableIntStateOf(0)
        private set
    var pages by mutableIntStateOf(1)
        private set
    var percent by mutableIntStateOf(0)
        private set
    var marks by mutableStateOf(lib.marks(book.id))
        private set
    var menu by mutableStateOf(false)
    var notes by mutableStateOf(lib.notes(book.id))
        private set
    var picked by mutableStateOf<Picked?>(null)
        private set
    /** 눌러서 열어 본 형광펜 */
    var opened by mutableStateOf<Long?>(null)
    var query by mutableStateOf("")
    var found by mutableStateOf<List<Found>>(emptyList())
        private set
    var finding by mutableStateOf(false)
        private set
    var searched by mutableStateOf(false)
        private set
    var needVoice by mutableStateOf(false)
    var turned by mutableIntStateOf(0) // 쪽을 옮길 때마다 늘어남(화면 꺼짐 방지용)
        private set
    var onMessage: (String) -> Unit = {}
    var onOutside: (Uri) -> Unit = {}

    private var speakWhenLoaded = false

    val speaker = Speaker(ctx, object : Speaker.Page {
        override fun sentences(from: Int, done: (List<Sentence>) -> Unit) {
            val w = web ?: return
            w.evaluateJavascript("JSON.stringify(Reader.sentences($from))") { r ->
                val a = runCatching { JSONArray(JSONTokener(r).nextValue() as String) }.getOrDefault(JSONArray())
                done((0 until a.length()).map { a.getJSONObject(it) }.map { Sentence(it.getInt("s"), it.getInt("e"), it.getString("t")) })
            }
        }
        override fun say(s: Sentence?) = js(if (s == null) "Reader.say()" else "Reader.say(${s.s},${s.e})")
        override fun follow(off: Int) = js("Reader.follow($off)")
        override fun nextChapter(): Boolean {
            if (chapter + 1 >= source.spine.size) return false
            load(chapter + 1, JSONObject())
            return true
        }
        override fun message(text: String) = onMessage(text)
        override fun needVoice() {
            needVoice = true
        }
        override fun rateChanged(rate: Int) {
            lib.speechRate = rate
        }
    }).apply { rate = lib.speechRate }

    private val ui = Handler(Looper.getMainLooper())
    private val total = source.weights.sum().toDouble()
    private var web: WebView? = null
    private var loaded = false
    private var off = 0
    private var end = 0
    private var snip = ""

    @Volatile private var pending = JSONObject()
    @Volatile private var lookNow = firstLook
    @Volatile private var noteJson = JSONArray()

    private fun hour() = LocalTime.now().hour
    private fun lookJson() = lookNow.page(source.isImage, hour())

    fun attach(w: WebView) {
        web = w
        val p = lib.place(book.id)
        load((p?.chapter ?: 0).coerceIn(source.spine.indices), JSONObject().put("off", p?.off ?: 0))
    }

    private fun load(ch: Int, pos: JSONObject) {
        if (ch == chapter && loaded) {
            js("Reader.place($pos)")
            return
        }
        pending = pos
        chapter = ch
        loaded = false
        picked = null
        noteJson = notesHere()
        if (speaker.playing) speakWhenLoaded = true
        web?.loadUrl("https://$HOST/" + Uri.encode(source.spine[ch], "/"))
    }

    private fun js(code: String) {
        web?.evaluateJavascript(code, null)
    }

    fun change(l: Look) {
        look = l
        lookNow = l
        lib.saveLook(l)
        if (loaded) js("Reader.apply(${lookJson()})")
    }

    fun refreshLight() {
        if (loaded) js("Reader.apply(${lookJson()})")
    }

    fun goToc(t: TocItem) = goPath(t.path, t.frag)

    private fun goPath(path: String, frag: String) {
        val i = source.spine.indexOf(path)
        if (i >= 0) load(i, if (frag.isEmpty()) JSONObject() else JSONObject().put("id", frag))
    }

    fun goMark(m: Mark) = load(m.chapter.coerceIn(source.spine.indices), JSONObject().put("off", m.off))

    fun goPercent(f: Float) {
        var left = f.toDouble().coerceIn(0.0, 0.9999) * total
        for ((i, w) in source.weights.withIndex()) {
            if (left < w) {
                load(i, JSONObject().put("frac", left / w))
                return
            }
            left -= w
        }
    }

    private fun here(m: Mark) = m.chapter == chapter && m.off >= off && (m.off < end || m.off == off)
    val marked: Boolean get() = page >= 0 && marks.any { here(it) }

    fun toggleMark() {
        marks = if (marks.any { here(it) }) {
            marks.filterNot { here(it) }
        } else {
            marks + Mark(chapter, off, percent, snip.ifEmpty { "${chapter + 1}번째 쪽" })
        }
        lib.saveMarks(book.id, marks)
    }

    fun removeMark(m: Mark) {
        marks = marks - m
        lib.saveMarks(book.id, marks)
    }

    // ---- 형광펜·메모 ----
    private fun notesHere(): JSONArray {
        val a = JSONArray()
        for (n in notes) {
            if (n.chapter != chapter) continue
            a.put(
                JSONObject().put("id", n.id).put("s", n.start).put("e", n.end).put("color", n.color)
                    .put("text", n.text).put("memo", n.memo.isNotEmpty()),
            )
        }
        return a
    }

    private fun setNotes(l: List<Note>) {
        notes = l.sortedWith(compareBy({ it.chapter }, { it.start }))
        lib.saveNotes(book.id, notes)
        noteJson = notesHere()
        js("Reader.notes($noteJson)")
    }

    /** 고른 글에 형광펜을 칠하고 그 번호를 돌려준다. */
    fun paint(color: Int): Long? {
        val p = picked ?: return null
        val n = Note(System.currentTimeMillis(), chapter, p.s, p.e, color, p.text, "", percent)
        setNotes(notes + n)
        unpick()
        return n.id
    }

    fun unpick() {
        picked = null
        js("Reader.unselect()")
    }

    fun note(id: Long) = notes.firstOrNull { it.id == id }
    fun edit(n: Note) = setNotes(notes.map { if (it.id == n.id) n else it })
    fun erase(n: Note) = setNotes(notes.filterNot { it.id == n.id })
    fun goNote(n: Note) = load(n.chapter.coerceIn(source.spine.indices), JSONObject().put("off", n.start))

    fun notesText(): String = notes.joinToString("\n\n", prefix = "《${book.title}》\n\n") {
        "“${it.text.tidy()}”" + if (it.memo.isEmpty()) "" else "\n→ ${it.memo}"
    }

    // ---- 본문 검색 ----
    fun find(q: String) {
        query = q
        found = emptyList()
        searched = false
        if (q.isBlank() || !loaded) return
        finding = true
        js("Reader.find(${JSONObject.quote(q)}, ${JSONArray(source.spine)})")
    }

    fun goFound(f: Found) =
        load(f.chapter, JSONObject().put("off", f.s).put("hit", JSONArray(listOf(f.s, f.e))))

    // ---- 듣기 ----
    fun listen() = speaker.start(off)
    fun toggleSpeech() = speaker.toggle(off)

    /** 지금 위치가 속한 목차 줄 번호. 없으면 -1 */
    fun tocNow(): Int = source.toc.indexOfLast {
        val i = source.spine.indexOf(it.path)
        i in 0..chapter && (i < chapter || it.frag.isEmpty() || it == source.toc.first { t -> t.path == it.path })
    }

    fun close() {
        speaker.release()
        web?.destroy()
        web = null
        source.close()
    }

    /** reader.js 에서 R.xxx 로 부른다. 웹 스레드에서 불리므로 화면 일은 ui 로 넘긴다. */
    inner class Bridge {
        @JavascriptInterface
        fun init(): String = JSONObject().put("s", lookJson()).put("pos", pending).put("notes", noteJson).toString()

        @JavascriptInterface
        fun page(json: String) {
            ui.post {
                val j = JSONObject(json)
                if (j.getString("path") != "/" + source.spine[chapter]) return@post // 이미 떠난 장에서 늦게 온 소식
                val moved = !loaded || j.getBoolean("user")
                loaded = true
                off = j.getInt("off")
                end = j.getInt("end")
                snip = j.getString("snip")
                page = j.getInt("page")
                pages = j.getInt("pages")
                val before = source.weights.take(chapter).sum()
                val done = before + source.weights[chapter] * (page + 1.0) / pages
                percent = (done * 100 / total).toInt().coerceIn(0, 100)
                lib.savePlace(book.id, Place(chapter, off, percent, System.currentTimeMillis()))
                turned++
                if (speakWhenLoaded || (j.getBoolean("user") && speaker.playing)) {
                    speakWhenLoaded = false
                    speaker.speakFrom(off)
                } else if (moved) {
                    speaker.forget()
                }
            }
        }

        @JavascriptInterface
        fun edge(d: Int) {
            ui.post {
                val n = chapter + d
                when {
                    n < 0 -> onMessage("첫 쪽이에요")
                    n >= source.spine.size -> onMessage("마지막 쪽이에요")
                    else -> load(n, if (d < 0) JSONObject().put("end", true) else JSONObject())
                }
            }
        }

        @JavascriptInterface
        fun center() {
            ui.post { menu = true }
        }

        @JavascriptInterface
        fun select(json: String) {
            ui.post {
                picked = if (json.isEmpty()) null else JSONObject(json).let { Picked(it.getInt("s"), it.getInt("e"), it.getString("text")) }
            }
        }

        @JavascriptInterface
        fun note(id: String) {
            ui.post { opened = id.toLongOrNull() }
        }

        @JavascriptInterface
        fun found(ch: Int, json: String) {
            ui.post {
                val a = JSONArray(json)
                val before = source.weights.take(ch).sum()
                found = found + (0 until a.length()).map { a.getJSONObject(it) }.map {
                    val pct = ((before + source.weights[ch] * it.getDouble("f")) * 100 / total).toInt()
                    Found(ch, it.getInt("s"), it.getInt("e"), pct, it.getString("a").tidy(), it.getString("h").tidy(), it.getString("z").tidy())
                }
            }
        }

        @JavascriptInterface
        fun foundAll() {
            ui.post {
                finding = false
                searched = true
            }
        }

        @JavascriptInterface
        fun link(href: String) {
            ui.post {
                val u = Uri.parse(href)
                if (u.host == HOST) goPath(u.path.orEmpty().trimStart('/'), u.fragment.orEmpty()) else onOutside(u)
            }
        }
    }

    /** 책 안 파일과 앱의 읽기 도구만 내준다. 인터넷으로는 나가지 않는다. */
    fun respond(ctx: Context, uri: Uri): WebResourceResponse {
        val path = uri.path.orEmpty().trimStart('/')
        val res = try {
            when {
                uri.host != HOST -> null
                path == "__reader/user-font" -> lib.fontFile.takeIf { it.exists() }?.let { Res("font/ttf", it.readBytes()) }
                path.startsWith("__reader/") -> {
                    val name = path.removePrefix("__reader/")
                    Res(Epub.guessMime(name), ctx.assets.open("reader/$name").use { it.readBytes() })
                }
                else -> source.read(path)?.let(::inject)
            }
        } catch (e: Exception) {
            null
        }
        if (res == null) return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        val headers = mapOf(
            "Content-Security-Policy" to
                "default-src https://$HOST data: 'unsafe-inline'; script-src https://$HOST/__reader/",
            "Cache-Control" to "no-store",
        )
        val text = res.mime.startsWith("text/") || res.mime.endsWith("xml")
        return WebResourceResponse(res.mime, if (text) "utf-8" else null, 200, "OK", headers, ByteArrayInputStream(res.bytes))
    }

    private fun inject(r: Res): Res {
        if (r.mime != "application/xhtml+xml" && r.mime != "text/html") return r
        val s = String(r.bytes, Charsets.UTF_8)
        val at = s.indexOf("</head>", ignoreCase = true)
        if (at < 0) return r
        val add = "<link rel=\"stylesheet\" type=\"text/css\" href=\"/__reader/reader.css\"/><script src=\"/__reader/reader.js\"></script>"
        return Res(r.mime, (s.substring(0, at) + add + s.substring(at)).toByteArray())
    }
}

/** 줄바꿈·겹친 빈칸을 한 칸으로 */
fun String.tidy() = replace(Regex("\\s+"), " ")

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ReaderScreen(s: Session, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val window = (ctx as Activity).window
    var hour by remember { mutableIntStateOf(LocalTime.now().hour) }
    var rest by remember { mutableStateOf(false) }
    val look = s.look
    val th = Theme.of(look.theme)
    val bg = Color(look.tint(th.bg, hour))
    val dim = Color(look.tint(th.dim, hour))

    s.onMessage = { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() }
    s.onOutside = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, it)) } }

    BackHandler {
        when {
            s.menu -> s.menu = false
            s.picked != null -> s.unpick()
            s.speaker.open -> s.speaker.close()
            else -> onBack()
        }
    }

    // 읽는 동안 위·아래 시스템 막대를 숨긴다
    DisposableEffect(Unit) {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            c.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
    LaunchedEffect(look.bright) {
        window.attributes = window.attributes.apply {
            screenBrightness = if (look.bright < 0) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else look.bright.coerceAtLeast(1) / 100f
        }
    }
    // 쪽을 넘긴 뒤 5분까지는 화면이 꺼지지 않게
    LaunchedEffect(s.turned, s.speaker.playing) {
        if (s.speaker.playing) { // 듣는 동안에는 화면이 꺼져도 된다
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            return@LaunchedEffect
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        delay(5 * 60_000L)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            val h = LocalTime.now().hour
            if (h != hour) {
                hour = h
                s.refreshLight()
            }
        }
    }
    LaunchedEffect(look.rest) {
        rest = false
        while (look.rest) {
            delay(20 * 60_000L)
            rest = true
            delay(40_000)
            rest = false
        }
    }

    Box(Modifier.fillMaxSize().background(bg)) {
        Column(Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { c ->
                    WebView(c).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        setBackgroundColor(AColor.TRANSPARENT)
                        settings.javaScriptEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.textZoom = 100
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                        overScrollMode = WebView.OVER_SCROLL_NEVER
                        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false) // 화면이 꺼져도 읽기를 잇게
                        addJavascriptInterface(s.Bridge(), "R")
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest) = s.respond(c, r.url)
                            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
                        }
                        s.attach(this)
                    }
                },
                onRelease = { s.close() },
            )
            if (s.speaker.open) SpeakBar(s, Color(look.tint(th.box, hour)), Color(look.tint(th.fg, hour)))
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                val now = s.source.toc.getOrNull(s.tocNow())?.title ?: s.book.title
                Text(
                    if (rest) "잠깐 창밖이나 먼 곳을 20초쯤 바라보세요" else now,
                    color = dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Text("  ${s.page + 1}/${s.pages}쪽 · ${s.percent}%", color = dim, fontSize = 13.sp)
            }
        }
        val fg = Color(look.tint(th.fg, hour))
        val box = Color(look.tint(th.box, hour))
        if (s.picked != null && !s.menu) PickBar(s, box, fg, Modifier.align(Alignment.BottomCenter))
        s.opened?.let { id -> s.note(id) }?.let { NoteDialog(s, it, box, fg) }
        if (s.needVoice) VoiceDialog(box, fg) { s.needVoice = false }
        if (s.menu) ReaderMenu(s, hour, onBack)
    }
}

private enum class Panel { MAIN, TOC, LOOK, FIND }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderMenu(s: Session, hour: Int, onBack: () -> Unit) {
    var panel by remember { mutableStateOf(Panel.MAIN) }
    val th = Theme.of(s.look.theme)
    val box = Color(s.look.tint(th.box, hour))
    val fg = Color(s.look.tint(th.fg, hour))
    val dim = Color(s.look.tint(th.dim, hour))
    val quiet = remember { MutableInteractionSource() }

    Box(Modifier.fillMaxSize()) {
        // 바깥을 누르면 닫힘
        Box(Modifier.fillMaxSize().clickable(interactionSource = quiet, indication = null) { s.menu = false })
        when (panel) {
            Panel.MAIN -> {
                Row(
                    Modifier.fillMaxWidth().background(box).block().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Pill("← 책장", fg) { onBack() }
                    Text(
                        s.book.title, color = fg, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    )
                    Pill(if (s.marked) "책갈피 빼기" else "책갈피 꽂기", fg) { s.toggleMark() }
                }
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(box).block().padding(horizontal = 24.dp, vertical = 12.dp),
                ) {
                    var drag by remember { mutableFloatStateOf(-1f) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Slider(
                            value = if (drag >= 0) drag else s.percent / 100f,
                            onValueChange = { drag = it },
                            onValueChangeFinished = {
                                s.goPercent(drag)
                                drag = -1f
                            },
                            colors = sliderColors(fg, dim),
                            modifier = Modifier.weight(1f),
                        )
                        Text("  ${if (drag >= 0) (drag * 100).toInt() else s.percent}%", color = fg, fontSize = 15.sp)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("목차 · 메모", fg) { panel = Panel.TOC }
                        Pill("본문 검색", fg) { panel = Panel.FIND }
                        Pill("듣기", fg) {
                            s.menu = false
                            if (s.source.isImage) s.onMessage("PDF는 읽어 줄 수 없어요") else s.listen()
                        }
                        Pill("보기 설정", fg) { panel = Panel.LOOK }
                    }
                }
            }
            Panel.TOC -> TocPanel(s, box, fg, dim, Modifier.align(Alignment.CenterStart))
            Panel.FIND -> FindPanel(s, box, fg, dim, Modifier.align(Alignment.CenterStart))
            Panel.LOOK -> LookPanel(s, box, fg, dim, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** 메뉴 위를 눌러도 뒤의 책이 넘어가거나 닫히지 않게 */
@Composable
fun Modifier.block(): Modifier =
    clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}

@Composable
private fun sliderColors(fg: Color, dim: Color) =
    SliderDefaults.colors(thumbColor = fg, activeTrackColor = fg, inactiveTrackColor = dim.copy(alpha = .3f))

@Composable
fun Pill(text: String, fg: Color, on: Boolean = false, click: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.clip(shape)
            .background(if (on) fg.copy(alpha = .16f) else Color.Transparent)
            .border(if (on) 2.dp else 1.dp, fg.copy(alpha = if (on) .8f else .3f), shape)
            .clickable(onClick = click).heightIn(min = 44.dp).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = fg, fontSize = 16.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun TocPanel(s: Session, box: Color, fg: Color, dim: Color, modifier: Modifier) {
    var tab by remember { mutableIntStateOf(0) }
    val now = s.tocNow()
    Column(modifier.fillMaxHeight().widthIn(max = 480.dp).fillMaxWidth(.85f).background(box).block().padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("목차", fg, tab == 0) { tab = 0 }
            Pill("책갈피 ${s.marks.size}", fg, tab == 1) { tab = 1 }
            Pill("형광펜 ${s.notes.size}", fg, tab == 2) { tab = 2 }
        }
        if (tab == 0) {
            if (s.source.toc.isEmpty()) Text("이 책에는 목차가 없어요.", color = dim, modifier = Modifier.padding(top = 20.dp))
            LazyColumn(Modifier.padding(top = 10.dp), state = rememberLazyListState((now - 3).coerceAtLeast(0))) {
                itemsIndexed(s.source.toc) { i, t ->
                    Text(
                        t.title, color = fg, fontSize = if (t.depth == 0) 17.sp else 15.sp,
                        fontWeight = if (i == now) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(if (i == now) fg.copy(alpha = .1f) else Color.Transparent)
                            .clickable { s.menu = false; s.goToc(t) }
                            .padding(start = (10 + t.depth * 18).dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
                    )
                }
            }
        } else if (tab == 2) {
            NoteList(s, fg, dim)
        } else {
            if (s.marks.isEmpty()) Text("꽂아 둔 책갈피가 없어요.", color = dim, modifier = Modifier.padding(top = 20.dp))
            LazyColumn(Modifier.padding(top = 10.dp)) {
                itemsIndexed(s.marks) { _, m ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { s.menu = false; s.goMark(m) }.padding(10.dp)) {
                            Text(m.text, color = fg, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("${m.percent}%", color = dim, fontSize = 13.sp)
                        }
                        Pill("빼기", fg) { s.removeMark(m) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LookPanel(s: Session, box: Color, fg: Color, dim: Color, modifier: Modifier) {
    val ctx = LocalContext.current
    val l = s.look
    val lib = remember { Library(ctx) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) {
            if (lib.importFont(u)) s.change(s.look.copy(font = "user"))
            else Toast.makeText(ctx, "글꼴 파일(TTF·OTF)이 아니에요", Toast.LENGTH_SHORT).show()
        }
    }

    @Composable
    fun Line(name: String, content: @Composable () -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = dim, fontSize = 15.sp, modifier = Modifier.widthIn(min = 92.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) { content() }
        }
    }

    @Composable
    fun Step(name: String, value: String, minus: () -> Unit, plus: () -> Unit) = Line(name) {
        Pill("−", fg, click = minus)
        Text(value, color = fg, fontSize = 16.sp, modifier = Modifier.padding(top = 11.dp).widthIn(min = 52.dp))
        Pill("+", fg, click = plus)
    }

    @Composable
    fun Toggle(name: String, on: Boolean, set: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { set(!on) }) {
            Text(name, color = fg, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = on, onCheckedChange = set,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = fg.copy(alpha = .75f), checkedThumbColor = box, checkedBorderColor = Color.Transparent,
                    uncheckedTrackColor = Color.Transparent, uncheckedThumbColor = dim, uncheckedBorderColor = dim,
                ),
            )
        }
    }

    Column(
        modifier.widthIn(max = 720.dp).fillMaxWidth().heightIn(max = 560.dp).clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .background(box).block().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Line("바탕") {
            for (t in Theme.all) {
                val shape = RoundedCornerShape(10.dp)
                val on = t.id == l.theme
                Box(
                    Modifier.clip(shape).background(Color(0xFF000000 or t.bg))
                        .border(if (on) 3.dp else 1.dp, if (on) fg else fg.copy(alpha = .3f), shape)
                        .clickable { s.change(l.copy(theme = t.id)) }.heightIn(min = 48.dp).padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(t.name, color = Color(0xFF000000 or t.fg), fontSize = 16.sp) }
            }
        }
        Line("글꼴") {
            Pill("책 그대로", fg, l.font == "book") { s.change(l.copy(font = "book")) }
            Pill("고딕", fg, l.font == "sans") { s.change(l.copy(font = "sans")) }
            Pill("명조", fg, l.font == "serif") { s.change(l.copy(font = "serif")) }
            if (lib.fontFile.exists()) Pill("내 글꼴", fg, l.font == "user") { s.change(l.copy(font = "user")) }
            Pill("글꼴 추가…", fg) { pick.launch(arrayOf("*/*")) }
        }
        Step("글자 크기", "${l.size}", { s.change(l.copy(size = (l.size - 1).coerceAtLeast(14))) }, { s.change(l.copy(size = (l.size + 1).coerceAtMost(40))) })
        Step("줄 간격", "${l.line}%", { s.change(l.copy(line = (l.line - 10).coerceAtLeast(135))) }, { s.change(l.copy(line = (l.line + 10).coerceAtMost(245))) })
        Line("여백") {
            for ((n, v) in listOf("좁게" to 24, "보통" to 48, "넓게" to 88)) Pill(n, fg, l.margin == v) { s.change(l.copy(margin = v)) }
        }
        Line("따뜻한 빛") {
            for ((n, v) in listOf("끔" to 0, "약하게" to 15, "보통" to 45, "강하게" to 80)) Pill(n, fg, l.warm == v) { s.change(l.copy(warm = v)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("밝기", color = dim, fontSize = 15.sp, modifier = Modifier.widthIn(min = 92.dp))
            var b by remember(l.bright) { mutableFloatStateOf(if (l.bright < 0) 50f else l.bright.toFloat()) }
            Slider(
                value = b, onValueChange = { b = it }, valueRange = 1f..100f,
                onValueChangeFinished = { s.change(s.look.copy(bright = b.toInt())) },
                colors = sliderColors(fg, dim), modifier = Modifier.weight(1f).padding(end = 10.dp),
            )
            Pill("태블릿 설정", fg, l.bright < 0) { s.change(l.copy(bright = -1)) }
        }
        Toggle("저녁 7시부터 아침 7시까지 더 따뜻하게", l.evening) { s.change(s.look.copy(evening = it)) }
        Toggle("20분마다 눈 쉬기 알림", l.rest) { s.change(s.look.copy(rest = it)) }
        Toggle("가로 화면에서 두 쪽 보기", l.two) { s.change(s.look.copy(two = it)) }
        Toggle("줄 끝 맞추기", l.justify) { s.change(s.look.copy(justify = it)) }
        Toggle("부드럽게 넘기기", l.anim) { s.change(s.look.copy(anim = it)) }
        Row { Pill("눈 편한 기본값으로", fg) { s.change(Look()) } }
    }
}
