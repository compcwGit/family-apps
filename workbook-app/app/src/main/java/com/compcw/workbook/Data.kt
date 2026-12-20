package com.compcw.workbook

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** 하루 분량. start~endExclusive 는 PDF 페이지 번호(0부터). */
data class Lesson(
    val id: String,
    val book: String,
    val start: Int,
    val endExclusive: Int,
    val title: String,
    val folder: String = "",
) {
    val pageCount: Int get() = endExclusive - start
}

/** 아이가 쓴 선 하나. 좌표·굵기는 페이지 너비/높이 기준 0~1 비율. */
class Ink(val color: Int, val width: Float, val pts: List<Offset>)

class Store(private val ctx: Context) {
    private val sp = ctx.getSharedPreferences("workbook", Context.MODE_PRIVATE)
    private val booksDir = File(ctx.filesDir, "books").apply { mkdirs() }
    private val inkDir = File(ctx.filesDir, "ink").apply { mkdirs() }
    private val pageCounts = HashMap<String, Int>()

    init {
        if (!sp.contains("start")) {
            sp.edit().putLong("start", LocalDate.now().toEpochDay()).apply()
        }
    }

    var treeUri: String?
        get() = sp.getString("tree", null)
        set(v) = sp.edit().putString("tree", v).apply()

    var pin: String
        get() = sp.getString("pin", "") ?: ""
        set(v) = sp.edit().putString("pin", v).apply()

    /** 첫 학습일(epochDay). 오늘의 학습 = 오늘 - 시작일 번째. */
    var startDay: Long
        get() = sp.getLong("start", LocalDate.now().toEpochDay())
        set(v) = sp.edit().putLong("start", v).apply()

    // ---- 책별 하루 분량 (0 = 한 권 전체) ----
    private fun perDayJson() = JSONObject(sp.getString("perday", "{}") ?: "{}")

    fun perDay(book: String): Int = perDayJson().optInt(book, 0)

    fun setPerDay(book: String, n: Int) {
        val j = perDayJson()
        j.put(book, n.coerceAtLeast(0))
        sp.edit().putString("perday", j.toString()).apply()
    }

    // ---- 완료 기록 ----
    fun isDone(id: String): Boolean = (sp.getStringSet("done", emptySet()) ?: emptySet()).contains(id)

    fun setDone(id: String) {
        val s = HashSet(sp.getStringSet("done", emptySet()) ?: emptySet())
        s.add(id)
        sp.edit().putStringSet("done", s).apply()
    }

    fun resetProgress() {
        sp.edit().remove("done").putLong("start", LocalDate.now().toEpochDay()).apply()
    }

    // ---- 책(PDF) 목록 ----
    /** 책 이름 = 앱 안 기준 상대 경로(예: "한자/01_한자놀이.pdf"). 폴더 없이 바로 있으면 파일 이름만. */
    fun bookNames(): List<String> =
        booksDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".pdf", ignoreCase = true) }
            .map { it.relativeTo(booksDir).invariantSeparatorsPath }
            .sortedWith(compareBy({ it.substringBeforeLast('/', "") }, { it }))
            .toList()

    // ---- 삭제한 책(다시 가져오지 않도록 기억) ----
    private fun deletedSet(): Set<String> = sp.getStringSet("deleted", emptySet()) ?: emptySet()

    fun deletedCount(): Int = deletedSet().size

    /** 삭제한 목록을 비운다. 다음 가져오기 때 드라이브 폴더에 있는 PDF가 다시 들어온다. */
    fun restoreDeleted() {
        sp.edit().remove("deleted").apply()
    }

    /** 앱 안의 책과 그 필기·완료 기록·하루 분량 설정을 지운다. 드라이브 원본은 건드리지 않는다. */
    fun deleteBook(book: String) {
        val pages = pageCount(book)
        for (p in 0 until pages) inkFile(book, p).delete()
        val f = File(booksDir, book)
        f.delete()
        var parent = f.parentFile
        while (parent != null && parent != booksDir && parent.isDirectory && (parent.list()?.isEmpty() == true)) {
            parent.delete()
            parent = parent.parentFile
        }
        val done = HashSet(sp.getStringSet("done", emptySet()) ?: emptySet())
        done.removeAll { it.startsWith("$book#") }
        val j = perDayJson()
        j.remove(book)
        val del = HashSet(deletedSet())
        del.add(book)
        sp.edit()
            .putStringSet("done", done)
            .putString("perday", j.toString())
            .putStringSet("deleted", del)
            .apply()
        pageCounts.remove(book)
    }

    fun deleteFolder(folder: String) {
        for (b in bookNames()) {
            if (b.startsWith("$folder/")) deleteBook(b)
        }
    }

    /** 선택한 드라이브 폴더의 PDF를 앱 안으로 복사(오프라인에서도 열리게). 새로 복사한 개수 반환. */
    fun sync(): Int {
        val uri = treeUri ?: return 0
        val dir = DocumentFile.fromTreeUri(ctx, Uri.parse(uri)) ?: return 0
        return syncDir(dir, "", deletedSet())
    }

    /** 하위 폴더까지 따라 들어가며 PDF를 복사한다. 앱에서 지운 책은 건너뛴다. */
    private fun syncDir(dir: DocumentFile, prefix: String, skip: Set<String>): Int {
        var copied = 0
        for (f in dir.listFiles()) {
            val name = f.name ?: continue
            if (f.isDirectory) {
                copied += syncDir(f, "$prefix$name/", skip)
                continue
            }
            if (!f.isFile || !name.endsWith(".pdf", ignoreCase = true)) continue
            val rel = "$prefix$name"
            if (rel in skip) continue
            val local = File(booksDir, rel)
            local.parentFile?.mkdirs()
            val remoteLen = f.length()
            if (local.exists() && (remoteLen == 0L || local.length() == remoteLen)) continue
            val tmp = File(local.parentFile, "$name.part")
            ctx.contentResolver.openInputStream(f.uri)?.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
            } ?: continue
            if (local.exists()) local.delete()
            tmp.renameTo(local)
            pageCounts.remove(rel)
            copied++
        }
        return copied
    }

    private fun open(book: String): PdfRenderer =
        PdfRenderer(ParcelFileDescriptor.open(File(booksDir, book), ParcelFileDescriptor.MODE_READ_ONLY))

    @Synchronized
    fun pageCount(book: String): Int = pageCounts.getOrPut(book) {
        try {
            val r = open(book)
            try { r.pageCount } finally { r.close() }
        } catch (e: Exception) {
            0
        }
    }

    /** 책 목록 + 하루 분량 설정으로 '하루치' 목록을 만든다. */
    fun lessons(): List<Lesson> {
        val out = ArrayList<Lesson>()
        for (book in bookNames()) {
            val total = pageCount(book)
            if (total <= 0) continue
            val name = book.substringAfterLast('/').removeSuffix(".pdf").removeSuffix(".PDF")
            val folder = book.substringBeforeLast('/', "")
            val per = perDay(book)
            if (per <= 0 || per >= total) {
                out.add(Lesson("$book#0", book, 0, total, name, folder))
            } else {
                val n = (total + per - 1) / per
                var s = 0
                var k = 1
                while (s < total) {
                    val e = minOf(s + per, total)
                    out.add(Lesson("$book#$s", book, s, e, "$name ($k/$n)", folder))
                    s = e
                    k++
                }
            }
        }
        return out
    }

    /** 화면 영역(maxW x maxH 픽셀)에 맞춰 한 페이지를 그린다. */
    @Synchronized
    fun render(book: String, page: Int, maxW: Int, maxH: Int): Bitmap? {
        if (maxW <= 0 || maxH <= 0) return null
        return try {
            val r = open(book)
            try {
                val p = r.openPage(page)
                try {
                    val scale = minOf(maxW.toFloat() / p.width, maxH.toFloat() / p.height)
                    val w = (p.width * scale).toInt().coerceAtLeast(1)
                    val h = (p.height * scale).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(0xFFFFFFFF.toInt())
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                } finally {
                    p.close()
                }
            } finally {
                r.close()
            }
        } catch (e: Exception) {
            null
        }
    }

    // ---- 필기 저장/불러오기 ----
    private fun inkFile(book: String, page: Int) = File(inkDir, "${book.hashCode()}_$page.txt")

    fun saveInk(book: String, page: Int, strokes: List<Ink>) {
        val sb = StringBuilder()
        for (s in strokes) {
            sb.append(s.color).append(',').append(s.width).append('|')
            sb.append(s.pts.joinToString(";") { "${it.x}:${it.y}" })
            sb.append('\n')
        }
        inkFile(book, page).writeText(sb.toString())
    }

    fun loadInk(book: String, page: Int): List<Ink> {
        val f = inkFile(book, page)
        if (!f.exists()) return emptyList()
        return try {
            f.readLines().filter { it.isNotBlank() }.map { line ->
                val (head, body) = line.split('|', limit = 2)
                val (c, w) = head.split(',')
                val pts = body.split(';').filter { it.isNotEmpty() }.map {
                    val (x, y) = it.split(':')
                    Offset(x.toFloat(), y.toFloat())
                }
                Ink(c.toInt(), w.toFloat(), pts)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
