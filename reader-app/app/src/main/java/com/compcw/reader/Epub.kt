package com.compcw.reader

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.StringReader
import java.net.URLDecoder
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/** 목차 한 줄. path 는 책 안 파일 경로, frag 는 그 안의 id(없으면 ""). */
data class TocItem(val title: String, val path: String, val frag: String, val depth: Int)

/** 책 화면에 내줄 파일 하나. */
class Res(val mime: String, val bytes: ByteArray)

/** EPUB 와 PDF 를 같은 화면에서 읽기 위한 공통 모양. spine 은 읽는 순서대로의 장(PDF 는 쪽) 목록. */
interface BookSource : Closeable {
    val title: String
    val spine: List<String>
    val weights: List<Long>
    val toc: List<TocItem>
    val isImage: Boolean
    fun read(path: String): Res?
}

/** 안드로이드에 기대지 않는 EPUB(2·3) 읽기. 깨진 파일이면 생성자에서 예외가 난다. */
class Epub(file: File) : BookSource {
    private val zip = ZipFile(file)
    override val title: String
    override val spine: List<String>
    override val weights: List<Long>
    override val toc: List<TocItem>
    override val isImage = false
    val coverPath: String?
    private val mimes = HashMap<String, String>()

    init {
        try {
            val container = xml(bytes("META-INF/container.xml") ?: error("container.xml 없음"))
            val opfPath = container.all("rootfile").first().getAttribute("full-path")
            val opf = xml(bytes(opfPath) ?: error("opf 없음"))
            title = opf.all("title").firstOrNull()?.textContent?.trim().orEmpty()

            val items = opf.all("item")
            val byId = items.associateBy { it.getAttribute("id") }
            for (i in items) mimes[resolve(opfPath, i.getAttribute("href")).first] = i.getAttribute("media-type")
            spine = opf.all("itemref")
                .mapNotNull { byId[it.getAttribute("idref")] }
                .map { resolve(opfPath, it.getAttribute("href")).first }
                .filter { zip.getEntry(it) != null }
            require(spine.isNotEmpty()) { "본문 없음" }
            weights = spine.map { zip.getEntry(it).size.coerceAtLeast(1) }

            val coverId = opf.all("meta").firstOrNull { it.getAttribute("name") == "cover" }?.getAttribute("content")
            val cover = items.firstOrNull { "cover-image" in it.getAttribute("properties") }
                ?: byId[coverId]
                ?: items.firstOrNull {
                    it.getAttribute("media-type").startsWith("image/") && "cover" in it.getAttribute("href").lowercase()
                }
            coverPath = cover?.takeIf { it.getAttribute("media-type").startsWith("image/") }
                ?.let { resolve(opfPath, it.getAttribute("href")).first }

            val ncx = items.firstOrNull { it.getAttribute("media-type") == "application/x-dtbncx+xml" }
            val nav = items.firstOrNull { "nav" in it.getAttribute("properties").split(' ') }
            toc = runCatching { ncx?.let { readNcx(resolve(opfPath, it.getAttribute("href")).first) } }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: runCatching { nav?.let { readNav(resolve(opfPath, it.getAttribute("href")).first) } }.getOrNull()
                ?: emptyList()
        } catch (e: Throwable) {
            zip.close()
            throw e
        }
    }

    private fun readNcx(path: String): List<TocItem> {
        val out = ArrayList<TocItem>()
        fun walk(parent: Element, depth: Int) {
            for (p in parent.kids("navPoint")) {
                val label = p.kids("navLabel").firstOrNull()?.textContent.clean()
                val (f, frag) = resolve(path, p.kids("content").firstOrNull()?.getAttribute("src").orEmpty())
                if (label.isNotEmpty()) out.add(TocItem(label, f, frag, depth))
                walk(p, depth + 1)
            }
        }
        xml(bytes(path) ?: return out).all("navMap").firstOrNull()?.let { walk(it, 0) }
        return out
    }

    private fun readNav(path: String): List<TocItem> {
        val out = ArrayList<TocItem>()
        fun walk(ol: Element, depth: Int) {
            for (li in ol.kids("li")) {
                li.kids("a").firstOrNull()?.let {
                    val (f, frag) = resolve(path, it.getAttribute("href"))
                    out.add(TocItem(it.textContent.clean(), f, frag, depth))
                }
                li.kids("ol").forEach { walk(it, depth + 1) }
            }
        }
        val navs = xml(bytes(path) ?: return out).all("nav")
        val main = navs.firstOrNull { it.getAttribute("epub:type") == "toc" } ?: navs.firstOrNull()
        main?.all("ol")?.firstOrNull()?.let { walk(it, 0) }
        return out
    }

    @Synchronized
    fun bytes(path: String): ByteArray? =
        zip.getEntry(path)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }

    override fun read(path: String): Res? {
        val b = bytes(path) ?: return null
        return Res(mimes[path]?.takeIf { it.isNotEmpty() } ?: guessMime(path), b)
    }

    override fun close() = zip.close()

    companion object {
        private fun String?.clean() = orEmpty().replace(Regex("\\s+"), " ").trim()

        private fun Element.all(name: String): List<Element> {
            val l = getElementsByTagNameNS("*", name)
            return (0 until l.length).map { l.item(it) as Element }
        }

        private fun Element.kids(name: String): List<Element> {
            val out = ArrayList<Element>()
            var n: Node? = firstChild
            while (n != null) {
                if (n is Element && n.localName == name) out.add(n)
                n = n.nextSibling
            }
            return out
        }

        private fun xml(b: ByteArray): Element {
            val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            val d = f.newDocumentBuilder()
            d.setEntityResolver { _, _ -> InputSource(StringReader("")) } // DTD 를 인터넷에서 찾지 않게
            return d.parse(ByteArrayInputStream(b)).documentElement
        }

        /** base 파일에서 본 상대 주소를 (책 안 경로, #뒤 id)로 바꾼다. */
        fun resolve(base: String, href: String): Pair<String, String> {
            val raw = href.substringBefore('#')
            val frag = dec(href.substringAfter('#', ""))
            if (raw.isEmpty()) return base to frag
            val parts = ArrayList<String>()
            for (p in (base.substringBeforeLast('/', "") + "/" + dec(raw)).split('/')) {
                when (p) {
                    "", "." -> {}
                    ".." -> parts.removeLastOrNull()
                    else -> parts.add(p)
                }
            }
            return parts.joinToString("/") to frag
        }

        private fun dec(s: String): String =
            runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

        fun guessMime(path: String): String = when (path.substringAfterLast('.').lowercase()) {
            "xhtml", "html", "htm" -> "application/xhtml+xml"
            "css" -> "text/css"
            "js" -> "text/javascript"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            "woff2" -> "font/woff2"
            "woff" -> "font/woff"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            else -> "application/octet-stream"
        }
    }
}
