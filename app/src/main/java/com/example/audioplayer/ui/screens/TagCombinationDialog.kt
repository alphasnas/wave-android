package com.example.audioplayer.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.audioplayer.data.TagMatchMode

@Composable
internal fun TagCombinationDialog(
    names: Set<String>,
    selectedTags: Set<String>,
    mode: TagMatchMode,
    onClose: () -> Unit,
    onApply: (Set<String>, TagMatchMode) -> Unit
) {
    var selected by remember(selectedTags, names) { mutableStateOf(selectedTags.intersect(names)) }
    var matchMode by remember(mode) { mutableStateOf(mode) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("태그 조합") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TagMatchMode.entries.forEach { option ->
                        FilterChip(selected = matchMode == option, onClick = { matchMode = option }, label = { Text(option.name) })
                    }
                }
                Text(
                    if (matchMode == TagMatchMode.AND) "선택한 태그가 모두 붙은 폴더" else "선택한 태그가 하나라도 붙은 폴더",
                    style = MaterialTheme.typography.bodySmall
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                    items(names.sortedBy(String::lowercase), key = { it }) { tag ->
                        val checked = tag in selected
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox) {
                                selected = if (it) selected + tag else selected - tag
                            },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked, onCheckedChange = null)
                            Text(tag)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(selected, matchMode) }) { Text("적용") } },
        dismissButton = { TextButton(onClick = onClose) { Text("취소") } }
    )
}
