package com.compcw.reader

/** 드라이브 폴더 안 파일 하나. path 는 고른 폴더 기준 경로("4권_월급관리/book4.epub"). */
data class Src(val path: String, val size: Long, val modified: Long, val ref: String) {
    val name: String get() = path.substringAfterLast('/')
    val ext: String get() = name.substringAfterLast('.', "").lowercase()
}

/** 책 한 권으로 묶인 파일들. files 는 시도할 순서대로(앞의 것이 열리면 그걸 쓴다). */
data class Bundle(val key: String, val files: List<Src>) {
    /** 후보 파일이 바뀌었는지 보는 값 */
    val stamp: String get() = files.joinToString("|") { "${it.path}:${it.size}:${it.modified}" }.hashCode().toString()
}

object Pick {
    /** 아이 워크북은 '하루 워크북' 앱에서 보므로 뺀다. */
    fun skipFolder(name: String) = "워크북" in name || name.startsWith("_") || name.startsWith(".")

    fun wanted(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("epub", "pdf", "zip")

    /** 맨 위 폴더 하나 = 책 한 권. 폴더 없이 놓인 EPUB·PDF 는 파일마다 한 권. */
    fun bundles(files: List<Src>): List<Bundle> {
        val (inFolder, loose) = files.filter { wanted(it.name) }.partition { '/' in it.path }
        val a = inFolder.groupBy { it.path.substringBefore('/') }
            .filterKeys { !skipFolder(it) }
            .map { (k, v) -> Bundle(k, order(v)) }
        val b = loose.map { Bundle(it.name.substringBeforeLast('.'), listOf(it)) }
        return (a + b).filter { it.files.isNotEmpty() }
    }

    /** 기본 EPUB → 구글플레이용 EPUB → zip 속 EPUB → PDF */
    private fun order(v: List<Src>): List<Src> = v.sortedWith(
        compareBy<Src> {
            when {
                it.ext == "epub" && !isPlay(it.name) -> 0
                it.ext == "epub" -> 1
                it.ext == "zip" -> 2
                "공용" in it.name -> 3
                listOf("표지", "인쇄", "부크크", "내지").any { w -> w in it.name } -> 5
                else -> 4
            }
        }.thenByDescending { it.modified }.thenBy { it.path },
    )

    private fun isPlay(name: String) = "gplay" in name.lowercase() || "구글플레이" in name

    /** "4권_월급관리" → 4. 번호가 없으면 맨 뒤. */
    fun number(key: String): Int = Regex("^(\\d+)권").find(key)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE
}
