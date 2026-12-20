package com.compcw.workbook

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val PALETTE = listOf(
    0xFFE53935.toInt(), // 빨강
    0xFF1E88E5.toInt(), // 파랑
    0xFF43A047.toInt(), // 초록
    0xFFFB8C00.toInt(), // 주황
    0xFF212121.toInt(), // 검정
)

private fun DrawScope.drawInk(pts: List<Offset>, color: Color, widthNorm: Float) {
    if (pts.size < 2) return
    val path = Path()
    path.moveTo(pts[0].x * size.width, pts[0].y * size.height)
    for (i in 1 until pts.size) {
        path.lineTo(pts[i].x * size.width, pts[i].y * size.height)
    }
    drawPath(
        path,
        color,
        style = Stroke(width = widthNorm * size.width, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

@Composable
fun ViewerScreen(store: Store, lesson: Lesson, onExit: () -> Unit, onFinished: () -> Unit) {
    var idx by remember { mutableIntStateOf(0) }
    val page = lesson.start + idx
    var strokes by remember(page) { mutableStateOf(store.loadInk(lesson.book, page)) }
    var current by remember(page) { mutableStateOf<List<Offset>>(emptyList()) }
    var color by remember { mutableIntStateOf(PALETTE[0]) }
    var thick by remember { mutableStateOf(false) }
    var erasing by remember { mutableStateOf(false) }
    var celebrate by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val last = idx == lesson.pageCount - 1

    Column(Modifier.fillMaxSize().background(Color(0xFFFFF8E1))) {
        // 상단 바
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onExit) { Text("← 나가기", fontSize = 18.sp) }
            Text(lesson.title, fontSize = 20.sp)
            Text("${idx + 1} / ${lesson.pageCount}", fontSize = 20.sp)
        }

        // 페이지 + 필기 영역
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val bmp by produceState<Bitmap?>(null, page, w, h) {
                value = null
                value = withContext(Dispatchers.IO) { store.render(lesson.book, page, w, h) }
            }
            val b = bmp
            if (b != null) {
                val wDp = with(density) { b.width.toDp() }
                val hDp = with(density) { b.height.toDp() }
                Box(Modifier.size(wDp, hDp)) {
                    Image(b.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize())
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(page, erasing, color, thick) {
                                val widthNorm = if (thick) 0.012f else 0.005f
                                fun norm(o: Offset) = Offset(
                                    (o.x / size.width).coerceIn(0f, 1f),
                                    (o.y / size.height).coerceIn(0f, 1f),
                                )
                                fun eraseAt(p: Offset) {
                                    val kept = strokes.filter { s -> s.pts.none { (it - p).getDistance() < 0.03f } }
                                    if (kept.size != strokes.size) strokes = kept
                                }
                                detectDragGestures(
                                    onDragStart = { o ->
                                        val p = norm(o)
                                        if (erasing) eraseAt(p) else current = listOf(p)
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val p = norm(change.position)
                                        if (erasing) eraseAt(p) else current = current + p
                                    },
                                    onDragEnd = {
                                        if (!erasing && current.size > 1) {
                                            strokes = strokes + Ink(color, widthNorm, current)
                                        }
                                        current = emptyList()
                                        store.saveInk(lesson.book, page, strokes)
                                    },
                                    onDragCancel = {
                                        current = emptyList()
                                        store.saveInk(lesson.book, page, strokes)
                                    },
                                )
                            },
                    ) {
                        for (s in strokes) drawInk(s.pts, Color(s.color), s.width)
                        if (current.size > 1) {
                            drawInk(current, Color(color), if (thick) 0.012f else 0.005f)
                        }
                    }
                }
            } else {
                Text("불러오는 중…", fontSize = 18.sp)
            }
        }

        // 하단 도구 막대
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(onClick = { if (idx > 0) idx-- }, enabled = idx > 0) { Text("◀ 이전") }
            for (c in PALETTE) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(c))
                        .border(if (!erasing && color == c) 4.dp else 1.dp, Color.DarkGray, CircleShape)
                        .clickable { color = c; erasing = false },
                )
            }
            TextButton(onClick = { thick = !thick }) { Text(if (thick) "굵게 ✔" else "가늘게 ✔", fontSize = 16.sp) }
            TextButton(onClick = { erasing = !erasing }) { Text(if (erasing) "지우개 ✔" else "지우개", fontSize = 16.sp) }
            TextButton(onClick = {
                if (strokes.isNotEmpty()) {
                    strokes = strokes.dropLast(1)
                    store.saveInk(lesson.book, page, strokes)
                }
            }) { Text("되돌리기", fontSize = 16.sp) }
            Box(Modifier.weight(1f))
            if (last) {
                Button(onClick = {
                    store.setDone(lesson.id)
                    celebrate = true
                }) { Text("✅ 다 했어요!", fontSize = 18.sp) }
            } else {
                Button(onClick = { idx++ }) { Text("다음 ▶") }
            }
        }
    }

    if (celebrate) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("참 잘했어요! ⭐", fontSize = 28.sp) },
            text = { Text("오늘 공부 끝! 내일 또 만나요.", fontSize = 20.sp) },
            confirmButton = { Button(onClick = onFinished) { Text("확인") } },
        )
    }
}
