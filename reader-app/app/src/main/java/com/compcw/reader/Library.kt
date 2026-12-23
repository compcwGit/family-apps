package com.compcw.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.text.Normalizer
import java.util.zip.ZipFile

/** 태블릿에 저장된 책 한 권 */
data class Book(val id: String, val key: String, val title: String, val kind: String, val stamp: String)

/** 읽던 자리. chapter 는 장 번호, off 는 그 장에서 몇 번째 글자, percent 는 책 전체 진행률. */
data class Place(val chapter: Int, val off: Int, val percent: Int, val time: Long)

data class Mark(val chapter: Int, val off: Int, val percent: Int, val text: String)

/** 형광펜 한 줄. [start, end) 는 그 장 안의 글자 위치, color 는 0~3. */
data class Note(
    val id: Long, val chapter: Int, val start: Int, val end: Int,
    val color: Int, val text: String, val memo: String, val percent: Int,
)

/** 책장에서 뺀 책. erased 면 태블릿의 파일도 지웠다. */
data class Hidden(val id: String, val title: String, val erased: Boolean)

class Restored(val books: Int, val notes: Int)

class SyncResult(val added: Int, val updated: Int, val failed: List<String>)

/** 책 저장소. 한 번 가져온 책은 앱 안에 있어서 인터넷 없이 열린다. */
class Library(private val ctx: Context) {
    private val sp = ctx.getSharedPreferences("reader", Context.MODE_PRIVATE)
    private val dir = File(ctx.filesDir, "books").apply { mkdirs() }
    val fontFile = File(ctx.filesDir, "user-font")

    var treeUri: String?
        get() = sp.getString("tree", null)
        set(v) = sp.edit().putString("tree", v).apply()

    // ---- 책 목록 ----
    fun books(): List<Book> {
        val out = hidden().map { it.id }.toSet()
        return all().filter { it.id !in out }
    }

    /** 숨긴 책까지 태블릿에 있는 책 모두 */
    @Synchronized
    private fun all(): List<Book> {
        val a = JSONArray(sp.getString("books", "[]"))
        return (0 until a.length()).map { a.getJSONObject(it) }
            .map { Book(it.getString("id"), it.getString("key"), it.getString("title"), it.getString("kind"), it.getString("stamp")) }
            .filter { bookFile(it).exists() }
            .sortedWith(compareBy({ Pick.number(it.key) }, { it.title }))
    }

    @Synchronized
    private fun put(b: Book) {
        val all = all().filter { it.id != b.id } + b
        val a = JSONArray()
        for (x in all) {
            a.put(JSONObject().put("id", x.id).put("key", x.key).put("title", x.title).put("kind", x.kind).put("stamp", x.stamp))
        }
        sp.edit().putString("books", a.toString()).commit()
    }

    fun bookFile(b: Book) = File(dir, "${b.id}.${b.kind}")
    fun coverFile(b: Book) = File(dir, "${b.id}.jpg")

    fun open(b: Book): BookSource = if (b.kind == "pdf") PdfBook(bookFile(b), b.title) else Epub(bookFile(b))

    // ---- 숨긴 책 ----
    fun hidden(): List<Hidden> {
        val a = JSONArray(sp.getString("hidden", "[]"))
        return (0 until a.length()).map { a.getJSONObject(it) }
            .map { Hidden(it.getString("id"), it.getString("t"), !File(dir, "${it.getString("id")}.epub").exists() && !File(dir, "${it.getString("id")}.pdf").exists()) }
    }

    @Synchronized
    private fun saveHidden(l: List<Hidden>) {
        val a = JSONArray()
        for (h in l) a.put(JSONObject().put("id", h.id).put("t", h.title))
        sp.edit().putString("hidden", a.toString()).commit()
    }

    /** 책장에서 뺀다. 형광펜·메모·읽던 자리는 남기고, 드라이브에서 다시 가져오지 않는다. */
    fun hide(b: Book, erase: Boolean) {
        saveHidden(hidden().filter { it.id != b.id } + Hidden(b.id, b.title, erase))
        if (erase) {
            bookFile(b).delete()
            coverFile(b).delete()
        }
    }

    fun unhide(id: String) = saveHidden(hidden().filter { it.id != id })

    // ---- 백업 ----
    private fun personal(key: String) = listOf("pos_", "marks_", "notes_").any { key.startsWith(it) }

    fun backup(to: Uri) {
        val data = JSONObject()
        for ((k, v) in sp.all) if (personal(k) || k in listOf("look", "rate", "hidden")) data.put(k, v)
        val j = JSONObject().put("app", BACKUP).put("version", 1).put("data", data)
        val out = ctx.contentResolver.openOutputStream(to, "wt") ?: throw IOException("쓸 수 없음")
        out.use { it.write(j.toString(1).toByteArray()) }
    }

    /**
     * 백업을 지금 기록에 합친다. 지금 있는 형광펜·책갈피는 지우지 않고, 읽던 자리는 더 최근 것을 쓴다.
     * 끝까지 문제없이 읽힌 뒤에만 저장해서, 깨진 파일이면 아무것도 바뀌지 않는다.
     */
    fun restore(from: Uri): Restored {
        val text = ctx.contentResolver.openInputStream(from)?.use { String(it.readBytes()) } ?: throw IOException("열 수 없음")
        val j = JSONObject(text)
        require(j.getString("app") == BACKUP) { "다른 파일" }
        val data = j.getJSONObject("data")
        val e = sp.edit()
        val ids = HashSet<String>()
        var notes = 0
        for (k in data.keys()) {
            when {
                k.startsWith("pos_") -> {
                    val old = sp.getString(k, null)?.let { JSONObject(it).getLong("t") } ?: 0
                    val new = JSONObject(data.getString(k))
                    new.getInt("c"); new.getInt("o"); new.getInt("p")
                    if (new.getLong("t") > old) e.putString(k, new.toString())
                }
                k.startsWith("notes_") -> {
                    val (l, n) = merge(k, data.getString(k), listOf("id"), listOf("id", "c", "s", "e", "k", "t", "m", "p"))
                    e.putString(k, l.toString())
                    notes += n
                }
                k.startsWith("marks_") ->
                    e.putString(k, merge(k, data.getString(k), listOf("c", "o"), listOf("c", "o", "p", "s")).first.toString())
                k == "look" -> e.putString(k, Look.from(JSONObject(data.getString(k))).json().toString())
                k == "rate" -> e.putInt(k, data.getInt(k).coerceIn(60, 220))
                k == "hidden" -> {
                    // 지금 책장에 보이는 책까지 갑자기 숨기지는 않는다
                    val shown = books().map { it.id }.toSet()
                    val a = merge(k, data.getString(k), listOf("id"), listOf("id", "t")).first
                    val keep = JSONArray()
                    for (i in 0 until a.length()) if (a.getJSONObject(i).getString("id") !in shown) keep.put(a.getJSONObject(i))
                    e.putString(k, keep.toString())
                }
            }
            if (personal(k)) ids.add(k.substringAfter('_'))
        }
        e.commit()
        return Restored(ids.size, notes)
    }

    /** 지금 목록에 백업 목록을 더한다(same 이 같으면 지금 것을 둔다). 더해진 수도 돌려준다. */
    private fun merge(key: String, backup: String, same: List<String>, need: List<String>): Pair<JSONArray, Int> {
        val out = JSONArray(sp.getString(key, "[]"))
        fun name(o: JSONObject) = same.joinToString(":") { o.get(it).toString() }
        val have = (0 until out.length()).map { name(out.getJSONObject(it)) }.toMutableSet()
        val add = JSONArray(backup)
        var n = 0
        for (i in 0 until add.length()) {
            val o = add.getJSONObject(i)
            need.forEach { o.get(it) }
            if (have.add(name(o))) {
                out.put(o)
                n++
            }
        }
        return out to n
    }

    // ---- 읽던 자리·책갈피 ----
    fun place(id: String): Place? = sp.getString("pos_$id", null)?.let {
        val j = JSONObject(it)
        Place(j.getInt("c"), j.getInt("o"), j.getInt("p"), j.getLong("t"))
    }

    fun savePlace(id: String, p: Place) {
        val j = JSONObject().put("c", p.chapter).put("o", p.off).put("p", p.percent).put("t", p.time)
        sp.edit().putString("pos_$id", j.toString()).apply()
    }

    fun marks(id: String): List<Mark> {
        val a = JSONArray(sp.getString("marks_$id", "[]"))
        return (0 until a.length()).map { a.getJSONObject(it) }
            .map { Mark(it.getInt("c"), it.getInt("o"), it.getInt("p"), it.getString("s")) }
    }

    fun saveMarks(id: String, l: List<Mark>) {
        val a = JSONArray()
        for (m in l.sortedWith(compareBy({ it.chapter }, { it.off }))) {
            a.put(JSONObject().put("c", m.chapter).put("o", m.off).put("p", m.percent).put("s", m.text))
        }
        sp.edit().putString("marks_$id", a.toString()).apply()
    }

    fun notes(id: String): List<Note> {
        val a = JSONArray(sp.getString("notes_$id", "[]"))
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            Note(
                it.getLong("id"), it.getInt("c"), it.getInt("s"), it.getInt("e"),
                it.getInt("k"), it.getString("t"), it.getString("m"), it.getInt("p"),
            )
        }
    }

    fun saveNotes(id: String, l: List<Note>) {
        val a = JSONArray()
        for (n in l) {
            a.put(
                JSONObject().put("id", n.id).put("c", n.chapter).put("s", n.start).put("e", n.end)
                    .put("k", n.color).put("t", n.text).put("m", n.memo).put("p", n.percent),
            )
        }
        sp.edit().putString("notes_$id", a.toString()).apply()
    }

    var speechRate: Int
        get() = sp.getInt("rate", 100)
        set(v) = sp.edit().putInt("rate", v).apply()

    // ---- 보기 설정 ----
    fun look(): Look = Look.from(JSONObject(sp.getString("look", "{}") ?: "{}"))
    fun saveLook(l: Look) = sp.edit().putString("look", l.json().toString()).apply()

    fun importFont(uri: Uri): Boolean {
        val tmp = File(ctx.cacheDir, "font.tmp")
        return try {
            copy(uri, tmp)
            android.graphics.Typeface.Builder(tmp).build() ?: return false
            tmp.copyTo(fontFile, overwrite = true)
            true
        } catch (e: Exception) {
            false
        } finally {
            tmp.delete()
        }
    }

    // ---- 가져오기 ----
    /** 고른 드라이브 폴더에서 새 책·바뀐 책만 받는다. 드라이브에서 없어진 책도 태블릿에서는 지우지 않는다. */
    fun sync(progress: (String) -> Unit): SyncResult {
        val tree = Uri.parse(treeUri ?: return SyncResult(0, 0, emptyList()))
        progress("드라이브 목록을 보는 중…")
        val files = ArrayList<Src>()
        list(tree, DocumentsContract.getTreeDocumentId(tree), "", files)
        return take(Pick.bundles(files), false, progress)
    }

    /** 폴더 고르기가 안 될 때 쓰는 방법: 파일을 직접 골라 넣는다. */
    fun addFiles(uris: List<Uri>, progress: (String) -> Unit): SyncResult {
        val files = uris.map { u ->
            var name = u.lastPathSegment ?: "책"
            var size = 0L
            ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    name = it.getString(0) ?: name
                    size = if (it.isNull(1)) 0 else it.getLong(1)
                }
            }
            Src(nfc(name).replace('/', '_'), size, 0, u.toString())
        }
        return take(Pick.bundles(files), true, progress)
    }

    private fun list(tree: Uri, docId: String, prefix: String, out: MutableList<Src>) {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
        val dirs = ArrayList<Pair<String, String>>()
        var tries = 0
        while (true) {
            val found = ArrayList<Src>()
            dirs.clear()
            val loading = (ctx.contentResolver.query(uri, cols, null, null, null) ?: throw IOException("목록을 못 받음")).use { c ->
                while (c.moveToNext()) {
                    val name = nfc(c.getString(1) ?: continue).replace('/', '_')
                    if (c.getString(2) == Document.MIME_TYPE_DIR) {
                        dirs.add(c.getString(0) to name)
                    } else if (Pick.wanted(name)) {
                        val size = if (c.isNull(3)) 0 else c.getLong(3)
                        val time = if (c.isNull(4)) 0 else c.getLong(4)
                        found.add(Src(prefix + name, size, time, DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)).toString()))
                    }
                }
                c.extras?.getBoolean(DocumentsContract.EXTRA_LOADING, false) == true
            }
            // 드라이브 앱은 목록을 받는 동안 빈 목록을 먼저 주기도 한다
            if (loading && tries++ < 20) {
                Thread.sleep(500)
                continue
            }
            out.addAll(found)
            break
        }
        if (prefix.count { it == '/' } >= 4) return
        for ((id, name) in dirs.toList()) {
            if (prefix.isEmpty() && Pick.skipFolder(name)) continue
            list(tree, id, "$prefix$name/", out)
        }
    }

    /** direct: 사용자가 파일을 직접 골랐다. 숨긴 책이어도 다시 책장에 놓는다. */
    private fun take(bundles: List<Bundle>, direct: Boolean, progress: (String) -> Unit): SyncResult {
        val have = all().associateBy { it.id }
        val out = hidden().map { it.id }.toSet()
        var added = 0
        var updated = 0
        val failed = ArrayList<String>()
        bundles.forEachIndexed { i, b ->
            val id = sha(b.key)
            val old = have[id]
            if (id in out && !direct) return@forEachIndexed
            if (old?.stamp == b.stamp) {
                if (id in out) {
                    unhide(id)
                    added++
                }
                return@forEachIndexed
            }
            progress("${i + 1}/${bundles.size} ${b.key} 받는 중…")
            if (b.files.any { f -> runCatching { store(id, b, f) }.getOrDefault(false) }) {
                if (id in out) unhide(id)
                if (old == null || id in out) added++ else updated++
            } else {
                failed.add(b.key)
            }
        }
        return SyncResult(added, updated, failed)
    }

    /** 파일 하나를 받아 열어 보고, 정상일 때만 책장에 넣는다. */
    private fun store(id: String, b: Bundle, src: Src): Boolean {
        val tmp = File(ctx.cacheDir, "$id.part")
        val inner = File(ctx.cacheDir, "$id.epub")
        try {
            copy(Uri.parse(src.ref), tmp)
            val nice = b.key.replace(Regex("^\\d+권[_ ]*"), "").replace('_', ' ').trim()
            val file = if (src.ext == "zip") {
                if (!extractEpub(tmp, inner)) return false
                inner
            } else {
                tmp
            }
            val kind = if (src.ext == "pdf") "pdf" else "epub"
            val title: String
            val cover: Bitmap?
            if (kind == "pdf") {
                PdfBook(file, nice).use { title = nice; cover = it.render(0, 480) }
            } else {
                Epub(file).use { e ->
                    title = e.title.ifEmpty { nice }
                    cover = e.coverPath?.let { e.bytes(it) }?.let(::small)
                }
            }
            val book = Book(id, b.key, title, kind, b.stamp)
            val part = File(dir, "$id.part")
            file.copyTo(part, overwrite = true)
            if (!part.renameTo(bookFile(book))) return false
            if (cover != null) coverFile(book).outputStream().use { cover.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            put(book)
            return true
        } finally {
            tmp.delete()
            inner.delete()
        }
    }

    private fun extractEpub(zip: File, out: File): Boolean {
        val z = try { ZipFile(zip) } catch (e: Exception) { ZipFile(zip, Charsets.ISO_8859_1) }
        z.use {
            val e = it.entries().asSequence()
                .filter { x -> !x.isDirectory && x.name.endsWith(".epub", ignoreCase = true) }
                .maxByOrNull { x -> x.size } ?: return false
            it.getInputStream(e).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        }
        return true
    }

    private fun small(b: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var n = 1
        while (o.outWidth / (n * 2) >= 480) n *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = n })
    }

    private fun copy(uri: Uri, to: File) {
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("열 수 없음")
        input.use { i -> to.outputStream().use { o -> i.copyTo(o) } }
    }

    private companion object {
        const val BACKUP = "우리집 서재"
    }

    private fun nfc(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC)
    private fun sha(s: String) =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
}

/** PDF 를 쪽마다 그림 한 장짜리 장으로 보여 준다. */
class PdfBook(file: File, override val title: String) : BookSource {
    private val pdf = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
    override val spine = (0 until pdf.pageCount).map { "p/$it.html" }
    override val weights = spine.map { 1L }
    override val toc = emptyList<TocItem>()
    override val isImage = true

    @Synchronized
    fun render(i: Int, width: Int): Bitmap = pdf.openPage(i).use { p ->
        val bmp = Bitmap.createBitmap(width, (width.toLong() * p.height / p.width).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xFFFFFFFF.toInt())
        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        bmp
    }

    override fun read(path: String): Res? {
        val i = path.substringAfterLast('/').substringBefore('.').toIntOrNull()?.takeIf { it in spine.indices } ?: return null
        if (path.startsWith("p/")) {
            val html = "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>${i + 1}</title></head>" +
                "<body style=\"text-align:center\"><img src=\"/i/$i.jpg\" alt=\"\" style=\"width:100%\"/></body></html>"
            return Res("application/xhtml+xml", html.toByteArray())
        }
        val out = ByteArrayOutputStream()
        render(i, 1600).compress(Bitmap.CompressFormat.JPEG, 90, out)
        return Res("image/jpeg", out.toByteArray())
    }

    @Synchronized
    override fun close() = pdf.close()
}
