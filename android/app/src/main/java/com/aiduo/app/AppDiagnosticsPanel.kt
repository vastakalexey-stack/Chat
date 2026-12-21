package com.aiduo.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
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
internal fun AppDiagnosticsPanel(context: Context) {
    val scope = rememberCoroutineScope()
    val diagnostics = remember { AppDiagnostics(context.applicationContext) }
    var apps by remember { mutableStateOf(emptyList<InstalledAppCheck>()) }
    var search by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Нажми «Проверить приложения», чтобы увидеть установленные приложения и доступные действия.") }
    var access by remember { mutableStateOf(diagnostics.accessStatus()) }
    var scanning by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            scanning = true
            try {
                apps = withContext(Dispatchers.IO) { diagnostics.scanLaunchableApps() }
                access = withContext(Dispatchers.IO) { diagnostics.accessStatus() }
                status = "Найдено приложений с иконкой запуска: ${apps.size}. Проверены только сведения, которые Android разрешает видеть."
            } catch (e: Exception) {
                status = e.message ?: "Не удалось проверить приложения."
            } finally {
                scanning = false
            }
        }
    }

    val filtered = apps.filter {
        search.isBlank() || it.label.contains(search, ignoreCase = true) ||
            it.packageName.contains(search, ignoreCase = true)
    }

    Surface(
        color = Color(0xFF151D31),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Подключённые приложения и проверки", color = Color(0xFFEAF0FF), fontSize = 16.sp)
            Text("AI Duo видит установленные приложения, может открыть их и перейти к настройкам. Внутренние данные чужих приложений Android не раскрывает.", color = Color(0xFFAAB6D0), fontSize = 11.sp)
            Button(onClick = ::refresh, enabled = !scanning) {
                Text(if (scanning) "Проверяю…" else "Проверить приложения")
            }
            Text(status, color = Color(0xFF39B98A), fontSize = 11.sp)
            Text("Разрешения самого AI Duo", color = Color(0xFF4C8DFF), fontSize = 13.sp)
            AccessRow("Доступ к уведомлениям", access.notificationAccess) {
                runCatching { diagnostics.openSpecialAccessSettings("notifications") }
            }
            AccessRow("Статистика использования приложений", access.usageAccess) {
                runCatching { diagnostics.openSpecialAccessSettings("usage") }
            }
            AccessRow("Изменение системных настроек", access.writeSettings) {
                runCatching { diagnostics.openSpecialAccessSettings("write") }
            }
            AccessRow("Исключение из оптимизации батареи", access.batteryOptimizationExempt) {
                runCatching { diagnostics.openSpecialAccessSettings("battery") }
            }
            Text("Список приложений", color = Color(0xFF4C8DFF), fontSize = 13.sp)
            BasicTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth().background(Color(0xFF0B1020), RoundedCornerShape(10.dp)).padding(10.dp),
                textStyle = androidx.compose.ui.text.TextStyle(color = Color(0xFFEAF0FF), fontSize = 13.sp),
                decorationBox = { inner ->
                    Column {
                        if (search.isEmpty()) Text("Поиск по названию или пакету", color = Color(0xFFAAB6D0), fontSize = 12.sp)
                        inner()
                    }
                }
            )
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filtered, key = { it.packageName }) { app ->
                    Surface(color = Color(0xFF0B1020), shape = RoundedCornerShape(10.dp)) {
                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(app.label, color = Color(0xFFEAF0FF), fontSize = 13.sp)
                            Text("${app.packageName} · ${app.versionName ?: "версия неизвестна"}", color = Color(0xFFAAB6D0), fontSize = 9.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        status = if (diagnostics.openApp(app.packageName)) "Открываю ${app.label}." else "Не удалось запустить ${app.label}."
                                    }
                                ) { Text("Открыть") }
                                OutlinedButton(
                                    onClick = {
                                        status = if (diagnostics.openAppSettings(app.packageName)) "Открываю сведения о ${app.label}." else "Не удалось открыть настройки приложения."
                                    }
                                ) { Text("Проверить настройки") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccessRow(label: String, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color(0xFFEAF0FF), fontSize = 11.sp, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = onClick) {
            Text(if (enabled) "Включено" else "Настроить")
        }
    }
}
