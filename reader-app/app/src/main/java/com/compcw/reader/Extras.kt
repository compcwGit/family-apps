package com.compcw.reader

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 형광펜 색. reader.css 의 c0~c3 과 같은 순서 */
private val PENS = listOf("노랑" to Color(0xFFF7CD46), "초록" to Color(0xFF82C882), "파랑" to Color(0xFF78B4E6), "분홍" to Color(0xFFF096A0))

@Composable
private fun Pens(fg: Color, now: Int = -1, pick: (Int) -> Unit) {
    PENS.forEachIndexed { i, (name, c) ->
        val shape = RoundedCornerShape(22.dp)
        Box(
            Modifier.size(44.dp).clip(shape).background(c)
                .border(if (i == now) 3.dp else 1.dp, fg.copy(alpha = if (i == now) 1f else .3f), shape)
                .semantics { contentDescription = "$name 형광펜" }
                .clickable { pick(i) },
        )
    }
}

@Composable
private fun fieldColors(fg: Color) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = fg, unfocusedTextColor = fg, cursorColor = fg,
    focusedBorderColor = fg.copy(alpha = .7f), unfocusedBorderColor = fg.copy(alpha = .35f),
    focusedPlaceholderColor = fg.copy(alpha = .6f), unfocusedPlaceholderColor = fg.copy(alpha = .6f),
)

/** 글을 길게 눌러 고르면 아래에 뜨는 막대 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PickBar(s: Session, box: Color, fg: Color, modifier: Modifier) {
    val ctx = LocalContext.current
    FlowRow(
        modifier.padding(16.dp).clip(RoundedCornerShape(16.dp)).background(box)
            .border(1.dp, fg.copy(alpha = .25f), RoundedCornerShape(16.dp)).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Pens(fg) { s.paint(it) }
        Pill("메모", fg) { s.opened = s.paint(0) }
        Pill("복사", fg) {
            s.picked?.let {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("책", it.text.tidy()))
            }
            s.unpick()
        }
        Pill("닫기", fg) { s.unpick() }
    }
}

/** 형광펜을 누르면 뜨는 창: 색 바꾸기, 메모, 지우기 */
@Composable
fun NoteDialog(s: Session, n: Note, box: Color, fg: Color) {
    var memo by remember(n.id) { mutableStateOf(n.memo) }
    var color by remember(n.id) { mutableStateOf(n.color) }
    fun save() {
        s.edit(n.copy(memo = memo.trim(), color = color))
        s.opened = null
    }
    AlertDialog(
        onDismissRequest = ::save,
        containerColor = box,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("“${n.text.tidy()}”", color = fg, fontSize = 16.sp, lineHeight = 25.sp, maxLines = 5, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Pens(fg, color) { color = it } }
                OutlinedTextField(
                    memo, { memo = it }, Modifier.fillMaxWidth().heightIn(min = 110.dp),
                    placeholder = { Text("메모를 적어 두세요") }, colors = fieldColors(fg),
                )
            }
        },
        confirmButton = { Pill("저장", fg, on = true) { save() } },
        dismissButton = {
            Pill("형광펜 지우기", fg) {
                s.erase(n)
                s.opened = null
            }
        },
    )
}

@Composable
fun NoteList(s: Session, fg: Color, dim: Color) {
    val ctx = LocalContext.current
    if (s.notes.isEmpty()) {
        Text("글을 길게 눌러 고르면 형광펜을 칠하고 메모할 수 있어요.", color = dim, modifier = Modifier.padding(top = 20.dp))
        return
    }
    Column {
        Row(Modifier.padding(top = 10.dp)) {
            Pill("모두 내보내기", fg) {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s.notesText())
                ctx.startActivity(Intent.createChooser(i, "형광펜·메모 내보내기"))
            }
        }
        LazyColumn(Modifier.padding(top = 6.dp)) {
            items(s.notes, key = { it.id }) { n ->
                Row(
                    Modifier.fillMaxWidth().clickable { s.menu = false; s.goNote(n) }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(6.dp).height(44.dp).clip(RoundedCornerShape(3.dp)).background(PENS[n.color.coerceIn(0, 3)].second))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(n.text.tidy(), color = fg, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (n.memo.isNotEmpty()) Text("→ ${n.memo}", color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text("${n.percent}%", color = dim, fontSize = 13.sp)
                    }
                    Pill("고치기", fg) { s.opened = n.id }
                }
            }
        }
    }
}

@Composable
fun FindPanel(s: Session, box: Color, fg: Color, dim: Color, modifier: Modifier) {
    val keys = LocalSoftwareKeyboardController.current
    var q by remember { mutableStateOf(s.query) }
    fun go() {
        keys?.hide()
        s.find(q)
    }
    Column(
        modifier.fillMaxHeight().widthIn(max = 480.dp).fillMaxWidth(.85f).background(box).block().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (s.source.isImage) {
            Text("PDF는 본문을 검색할 수 없어요.", color = dim)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                q, { q = it }, Modifier.weight(1f).padding(end = 10.dp), singleLine = true,
                placeholder = { Text("찾을 말") }, colors = fieldColors(fg),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }),
            )
            Pill("찾기", fg) { go() }
        }
        val n = s.found.size
        when {
            s.finding -> Text("찾는 중… ${n}곳", color = dim, fontSize = 14.sp)
            s.searched && n == 0 -> Text("‘${s.query}’ 이(가) 나오는 곳이 없어요.", color = dim, fontSize = 14.sp)
            s.searched -> Text(if (n >= 300) "많아서 처음 ${n}곳만 보여 줘요" else "${n}곳에서 찾았어요", color = dim, fontSize = 14.sp)
        }
        LazyColumn {
            items(s.found) { f ->
                Column(Modifier.fillMaxWidth().clickable { s.menu = false; s.goFound(f) }.padding(vertical = 10.dp)) {
                    Text(
                        buildAnnotatedString {
                            append(f.before)
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, background = Color(0x66FF9628))) { append(f.hit) }
                            append(f.after)
                        },
                        color = fg, fontSize = 15.sp, lineHeight = 23.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                    Text("${f.percent}%", color = dim, fontSize = 13.sp)
                }
            }
        }
    }
}

/** 듣는 동안 책 아래에 뜨는 막대 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeakBar(s: Session, box: Color, fg: Color) {
    val sp = s.speaker
    // 알림은 화면을 끄고 들을 때 '멈춤'을 누르기 위한 것. 허락하지 않아도 읽기는 된다.
    if (Build.VERSION.SDK_INT >= 33) {
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
    FlowRow(
        Modifier.fillMaxWidth().background(box).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Pill("앞 문장", fg) { sp.skip(-1) }
        Pill(if (sp.playing) "멈춤" else "계속 읽기", fg, on = true) { s.toggleSpeech() }
        Pill("다음 문장", fg) { sp.skip(1) }
        Pill("느리게", fg) { sp.changeRate(sp.rate - 10) }
        Text("%.1f배".format(sp.rate / 100f), color = fg, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp))
        Pill("빠르게", fg) { sp.changeRate(sp.rate + 10) }
        val next = mapOf(0 to 15, 15 to 30, 30 to 60, 60 to -1, -1 to 0)
        Pill(
            when (sp.timer) {
                0 -> "취침 타이머"
                -1 -> "이 장까지만"
                else -> "${sp.timer}분 뒤 멈춤"
            },
            fg, on = sp.timer != 0,
        ) { sp.setSleep(next[sp.timer] ?: 0) }
        Pill("듣기 끝", fg) { sp.close() }
    }
}

@Composable
fun VoiceDialog(box: Color, fg: Color, close: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = close,
        containerColor = box,
        text = {
            Text(
                "이 태블릿에 한국어 음성이 없어요.\n인터넷에 연결하고 음성을 한 번 받아 두면, 그다음부터는 인터넷 없이도 읽어 줘요.",
                color = fg, fontSize = 16.sp, lineHeight = 26.sp,
            )
        },
        confirmButton = {
            Pill("음성 받기", fg, on = true) {
                close()
                runCatching { ctx.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
                    .onFailure { runCatching { ctx.startActivity(Intent("com.android.settings.TTS_SETTINGS")) } }
            }
        },
        dismissButton = { Pill("닫기", fg) { close() } },
    )
}
