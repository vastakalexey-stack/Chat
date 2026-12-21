package com.aiduo.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LocalMemoryPanel(context: Context) {
    val scope = rememberCoroutineScope()
    var memories by remember { mutableStateOf(emptyList<SavedMemory>()) }
    var status by remember { mutableStateOf("Загружаю память…") }

    suspend fun reload() {
        try {
            memories = withContext(Dispatchers.IO) { LocalMemoryStore(context).allMemories(100) }
            status = if (memories.isEmpty()) "Пока нет сохранённых фактов. Скажи, например: «Запомни, что…»" else "Записей: ${memories.size}"
        } catch (e: Exception) {
            status = e.message ?: "Не удалось прочитать локальную память."
        }
    }

    LaunchedEffect(Unit) { reload() }

    Surface(
        color = Color(0xFF151D31),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Моя память", color = Color(0xFFEAF0FF), fontSize = 16.sp)
            Text("Хранится на телефоне в зашифрованном виде. Удаление записи действует сразу.", color = Color(0xFFAAB6D0), fontSize = 11.sp)
            Text(status, color = Color(0xFF39B98A), fontSize = 12.sp)
            LazyColumn(modifier = Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(memories, key = { it.id }) { item ->
                    Surface(color = Color(0xFF0B1020), shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)) {
                        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(item.category, color = Color(0xFF4C8DFF), fontSize = 10.sp)
                                Text(item.content, color = Color(0xFFEAF0FF), fontSize = 12.sp)
                            }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { LocalMemoryStore(context).deleteMemory(item.id) }
                                    reload()
                                }
                            }) { Text("Удалить") }
                        }
                    }
                }
            }
        }
    }
}
