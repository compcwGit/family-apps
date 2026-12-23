package com.compcw.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 책 한 권의 ⋯ 을 누르면 뜨는 창 */
@Composable
fun BookDialog(b: Book, box: Color, fg: Color, dim: Color, hide: () -> Unit, erase: () -> Unit, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        containerColor = box,
        title = { Text(b.title, color = fg, fontSize = 19.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("책장에서 숨기기", fg, click = hide)
                Text("책은 태블릿에 남겨 두고 책장에서만 감춰요.", color = dim, fontSize = 14.sp)
                Pill("태블릿에서 지우기", fg, click = erase)
                Text("책 파일을 지워요. 드라이브의 원본과 형광펜·메모는 그대로 남아요.", color = dim, fontSize = 14.sp)
                Text("둘 다 ‘관리’의 숨긴 책에서 되살릴 수 있어요.", color = dim, fontSize = 14.sp)
            }
        },
        confirmButton = { Pill("닫기", fg, click = close) },
    )
}

/** 책장 위 '관리': 백업, 되돌리기, 숨긴 책 */
@Composable
fun ManageDialog(
    hidden: List<Hidden>, box: Color, fg: Color, dim: Color,
    backup: () -> Unit, restore: () -> Unit, show: (Hidden) -> Unit, close: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        containerColor = box,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("백업", color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "형광펜·메모·책갈피·읽던 자리·보기 설정을 파일 하나로 저장해요. 책 파일과 추가한 글꼴은 들어가지 않아요. " +
                        "저장할 곳으로 구글 드라이브를 고르면 태블릿이 바뀌어도 되돌릴 수 있어요.",
                    color = dim, fontSize = 14.sp, lineHeight = 21.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("백업하기", fg, click = backup)
                    Pill("되돌리기", fg, click = restore)
                }
                Text("숨긴 책 ${hidden.size}권", color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                LazyColumn(Modifier.heightIn(max = 260.dp)) {
                    items(hidden, key = { it.id }) { h ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(h.title, color = fg, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (h.erased) Text("파일을 지운 책", color = dim, fontSize = 13.sp)
                            }
                            Pill("되살리기", fg) { show(h) }
                        }
                    }
                }
            }
        },
        confirmButton = { Pill("닫기", fg, click = close) },
    )
}
