package com.example.audioplayer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.audioplayer.data.SubtitleTimeline
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubtitleListSheet(
    timeline: SubtitleTimeline,
    positionMs: State<Long>,
    onSeek: (Long) -> Unit,
    onClose: () -> Unit
) {
    val active by remember(timeline, positionMs) {
        derivedStateOf(structuralEqualityPolicy()) { timeline.indexAt(positionMs.value) }
    }
    val initialIndex = remember(timeline) { timeline.indexNear(positionMs.value) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val scope = rememberCoroutineScope()
    val sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheetState) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("자막 목록", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = {
                scope.launch { listState.scrollToItem(timeline.indexNear(positionMs.value)) }
            }) { Text("현재 위치") }
        }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.72f), state = listState) {
            itemsIndexed(timeline.entries) { index, cue ->
                val current = index == active
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (current) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable(onClickLabel = "이 자막에서 재생") { onSeek(cue.startMs.coerceAtLeast(0L)) }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(formatTime(cue.startMs), Modifier.width(64.dp), color = MaterialTheme.colorScheme.primary)
                    Text(cue.text, Modifier.weight(1f), color = if (current) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                }
                HorizontalDivider(thickness = .5.dp)
            }
        }
    }
}
