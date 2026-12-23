package com.compcw.reader

import org.json.JSONObject

/** 바탕·글자색 묶음. 새하얀 바탕과 새까만 글자를 피해 대비를 부드럽게 잡았다(본문 대비 약 8~11:1). */
data class Theme(
    val id: String, val name: String,
    val bg: Long, val fg: Long, val dim: Long, val box: Long, val link: Long, val night: Boolean = false,
) {
    companion object {
        val all = listOf(
            Theme("paper", "종이", 0xF7F3EA, 0x3A3733, 0x6B655C, 0xEFE9DC, 0x2F6384),
            Theme("sepia", "갈색", 0xEFE2C8, 0x453A2E, 0x6F6250, 0xE6D7B9, 0x80501C),
            Theme("green", "연두", 0xDFE9DA, 0x2F3A30, 0x566456, 0xD3DFCD, 0x2A6350),
            Theme("gray", "회색", 0xDCDCDA, 0x33353A, 0x5C5F64, 0xD0D0CE, 0x2C587C),
            Theme("night", "밤", 0x1B1A18, 0xBDB6AA, 0x948D82, 0x272522, 0xA3B9CC, night = true),
        )
        fun of(id: String) = all.firstOrNull { it.id == id } ?: all[0]
    }
}

/** 보기 설정. 기본값이 '눈이 편한' 설정이다. */
data class Look(
    val theme: String = "paper",
    val font: String = "book", // book | sans | serif | user
    val size: Int = 20,
    val line: Int = 185, // 줄 간격 %
    val margin: Int = 48,
    val two: Boolean = true, // 가로 화면 두 쪽
    val justify: Boolean = false,
    val anim: Boolean = true,
    val warm: Int = 15, // 따뜻한 빛 0~100
    val evening: Boolean = true, // 저녁 7시~아침 7시에는 더 따뜻하게
    val rest: Boolean = true, // 20분마다 눈 쉬기 알림
    val bright: Int = -1, // 밝기 1~100, -1 = 태블릿 설정
) {
    fun warmAt(hour: Int): Int = if (evening && (hour >= 19 || hour < 7)) maxOf(warm, 50) else warm

    /** 따뜻한 빛을 입힌 실제 색 */
    fun tint(c: Long, hour: Int): Long {
        val w = warmAt(hour)
        val g = ((c shr 8) and 0xFF) * (255 - w * 50 / 100) / 255
        val b = (c and 0xFF) * (255 - w * 125 / 100) / 255
        return 0xFF000000 or (c and 0xFF0000) or (g shl 8) or b
    }

    /** reader.js 에 넘기는 설정 */
    fun page(image: Boolean, hour: Int): JSONObject {
        val t = Theme.of(theme)
        fun hex(c: Long) = "#%06x".format(c)
        val w = warmAt(hour)
        return JSONObject()
            .put("bg", hex(t.bg)).put("fg", hex(t.fg)).put("dim", hex(t.dim)).put("box", hex(t.box)).put("link", hex(t.link))
            .put("night", t.night).put("font", font).put("size", size).put("lh", line / 100.0).put("margin", margin)
            .put("two", two && !image).put("justify", justify).put("anim", anim).put("image", image)
            .put("warm", "rgb(255,${255 - w * 50 / 100},${255 - w * 125 / 100})")
    }

    fun json(): JSONObject = JSONObject()
        .put("theme", theme).put("font", font).put("size", size).put("line", line).put("margin", margin)
        .put("two", two).put("justify", justify).put("anim", anim).put("warm", warm).put("evening", evening)
        .put("rest", rest).put("bright", bright)

    companion object {
        fun from(j: JSONObject): Look {
            val d = Look()
            return Look(
                j.optString("theme", d.theme), j.optString("font", d.font), j.optInt("size", d.size),
                j.optInt("line", d.line), j.optInt("margin", d.margin), j.optBoolean("two", d.two),
                j.optBoolean("justify", d.justify), j.optBoolean("anim", d.anim), j.optInt("warm", d.warm),
                j.optBoolean("evening", d.evening), j.optBoolean("rest", d.rest), j.optInt("bright", d.bright),
            )
        }
    }
}
