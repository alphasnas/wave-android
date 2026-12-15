package com.example.audioplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.audioplayer.data.FolderTags

@Composable
internal fun FolderTagsDialog(
    initial: FolderTags,
    folder: String?,
    onClose: () -> Unit,
    onSave: (FolderTags) -> Unit
) {
    var names by remember(initial, folder) { mutableStateOf(initial.names) }
    var selected by remember(initial, folder) { mutableStateOf(folder?.let(initial.folders::get).orEmpty()) }
    var draft by remember { mutableStateOf("") }
    val name = draft.trim()
    val canAdd = FolderTags.validName(name) && names.none { it.equals(name, ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (folder == null) "태그 만들기" else "폴더 태그") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (folder != null) Text(folder.substringAfterLast('/'))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { if (it.length <= 40 && it.none(Char::isISOControl)) draft = it },
                        label = { Text("새 태그") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(enabled = canAdd, onClick = {
                        names = names + name
                        if (folder != null) selected = selected + name
                        draft = ""
                    }) { Text("추가") }
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                    items(names.sortedBy(String::lowercase), key = { it }) { tag ->
                        if (folder == null) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(tag, Modifier.weight(1f))
                                TextButton(onClick = { names = names - tag }) { Text("삭제") }
                            }
                        } else {
                            val checked = tag in selected
                            Row(Modifier.fillMaxWidth().clickable {
                                selected = if (checked) selected - tag else selected + tag
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.heightIn(min = 44.dp))
                                Text(tag)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val finalNames = if (canAdd) names + name else names
                val finalSelection = if (canAdd && folder != null) selected + name else selected
                val updated = initial.copy(names = finalNames,
                    folders = initial.folders.mapValues { it.value.intersect(finalNames) }.filterValues { it.isNotEmpty() })
                onSave(if (folder == null) updated else updated.withTags(folder, finalSelection))
            }) { Text("저장") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("취소") } }
    )
}
