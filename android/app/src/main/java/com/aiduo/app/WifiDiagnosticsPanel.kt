package com.aiduo.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun WifiDiagnosticsPanel(context: Context) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf("Нажми «Проверить сеть». Помощник проверит Wi-Fi, шлюз, DNS и доступность интернета, не меняя настройки роутера.") }
    var error by remember { mutableStateOf<String?>(null) }
    var gateway by remember { mutableStateOf<String?>(null) }

    Surface(
        color = Color(0xFF151D31),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Диагностика Wi-Fi", color = Color(0xFFEAF0FF), fontSize = 16.sp)
            Text(
                "Локальная проверка соединения телефона с роутером и интернетом.",
                color = Color(0xFFAAB6D0),
                fontSize = 11.sp
            )
            Button(
                enabled = !running,
                onClick = {
                    running = true
                    error = null
                    scope.launch {
                        try {
                            val result = WifiDiagnostics(context).inspect()
                            gateway = result.gateway
                            report = result.asReadableText()
                        } catch (e: Exception) {
                            error = e.message ?: "Не удалось выполнить диагностику."
                        } finally {
                            running = false
                        }
                    }
                }
            ) {
                if (running) CircularProgressIndicator(strokeWidth = 2.dp)
                else Text("Проверить сеть")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val intent = if (android.os.Build.VERSION.SDK_INT >= 29) {
                        Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                    } else {
                        Intent(Settings.ACTION_WIFI_SETTINGS)
                    }
                    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { error = "Не удалось открыть настройки Wi-Fi." }
                }) { Text("Подключить Wi-Fi") }
                OutlinedButton(
                    enabled = !gateway.isNullOrBlank(),
                    onClick = {
                        val host = gateway.orEmpty()
                        val authority = if (host.contains(":")) "[$host]" else host
                        val uri = Uri.parse("http://$authority")
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure { error = "Не удалось открыть страницу роутера." }
                    }
                ) { Text("Панель роутера") }
            }
            Text("Подключение и вход выполняются тобой через системные настройки/браузер. Помощник не получает пароль Wi-Fi или пароль администратора автоматически.", color = Color(0xFFAAB6D0), fontSize = 10.sp)
            error?.let { Text(it, color = Color(0xFFFF8A8A), fontSize = 12.sp) }
            Text(report, color = Color(0xFFEAF0FF), fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}
