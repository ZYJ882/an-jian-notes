package com.example.anjiannotes.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.example.anjiannotes.data.NotePositionStore
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** 等待正文完成测量的上限（毫秒）：超过后不再等，直接按当前可滚范围定位。 */
private const val RESTORE_LAYOUT_WAIT_MILLIS = 480L

/**
 * 读取和保存详情预览态的滚动位置。
 *
 * 位置恢复只发生一次；后续滚动以 450ms 节流写入偏好，避免高频滚动触发同步 I/O。
 */
@OptIn(FlowPreview::class)
@Composable
fun RememberNoteReadingPosition(
    noteId: Long,
    isPreview: Boolean,
    scrollState: ScrollState,
    positionStore: NotePositionStore
) {
    var restored by remember(noteId) { mutableStateOf(false) }
    val latestPreview by rememberUpdatedState(isPreview)

    LaunchedEffect(noteId, isPreview, positionStore) {
        if (noteId > 0L && isPreview && !restored) {
            // 先置位再等待：等待期间不会因为 isPreview 抖动而重复触发第二次恢复。
            restored = true
            val savedScroll = positionStore.load(noteId).readingScrollPx
            if (savedScroll > 0) {
                // 恢复必须等正文完成测量：首帧的 maxValue 取决于内容高度是否已算出来，
                // 长文档（表格 / 代码块 / 数学公式）测量偏晚时 maxValue 仍是 0，
                // 这时 scrollTo(saved) 会被 ScrollState 钳成 0 —— 表现就是「重新打开总回到顶部」。
                // 这里等 maxValue 真正大于 0 再定位（最多等 480ms）；内容本来就不足一屏时
                // maxValue 恒为 0，超时后 scrollTo 自然停在顶部，不会卡住。
                withTimeoutOrNull(RESTORE_LAYOUT_WAIT_MILLIS) {
                    snapshotFlow { scrollState.maxValue }.first { it > 0 }
                }
                // 等待期间用户已经开始自己滑动时，以用户位置为准，不再把页面拽回上次保存点。
                if (!scrollState.isScrollInProgress) scrollState.scrollTo(savedScroll)
            }
        }
    }

    LaunchedEffect(noteId, positionStore) {
        if (noteId <= 0L) return@LaunchedEffect
        snapshotFlow { latestPreview to scrollState.value }
            .distinctUntilChanged()
            .debounce(450)
            .collect { (preview, scrollPx) ->
                if (preview) positionStore.saveReadingScroll(noteId, scrollPx)
            }
    }

    // 用户可能在停止滚动后的 450ms 防抖窗口内直接返回；此时 LaunchedEffect
    // 会随详情页销毁，最后一次位置来不及写入。离开预览组合时立即补写当前值，
    // 保证“滑到哪里、返回后再进来就回到哪里”。
    DisposableEffect(noteId, isPreview, positionStore) {
        onDispose {
            if (noteId > 0L && isPreview) {
                positionStore.saveReadingScroll(noteId, scrollState.value)
            }
        }
    }
}
