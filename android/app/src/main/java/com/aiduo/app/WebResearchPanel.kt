package com.aiduo.app

import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun WebResearchPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var currentUrl by remember { mutableStateOf("https://yandex.ru") }
    var pageTitle by remember { mutableStateOf("") }
    var pageText by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Ищи информацию, изучай страницы и сохраняй проверенные материалы в память помощника.") }
    var webView by remember { mutableStateOf<WebView?>(null) }

    Surface(
        color = Color(0xFF151D31),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Интернет-обучение", color = Color(0xFFEAF0FF), fontSize = 16.sp)
            Text("Поиск в интернете, чтение открытой страницы и сохранение источника в локальную базу знаний.", color = Color(0xFFAAB6D0), fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f).background(Color(0xFF0B1020), RoundedCornerShape(10.dp)).padding(10.dp),
                    textStyle = TextStyle(color = Color(0xFFEAF0FF), fontSize = 13.sp),
                    decorationBox = { inner ->
                        Column {
                            if (query.isBlank()) Text("Тема или адрес сайта", color = Color(0xFFAAB6D0), fontSize = 12.sp)
                            inner()
                        }
                    }
                )
                Button(onClick = {
                    val raw = query.trim()
                    if (raw.isNotBlank()) {
                        val isUrl = raw.startsWith("https://") || raw.startsWith("http://") ||
                            (raw.contains(".") && !raw.contains(" "))
                        val target = if (isUrl) {
                            if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://" + raw
                        } else {
                            "https://yandex.ru/search/?text=" + Uri.encode(raw)
                        }
                        currentUrl = target
                        pageText = ""
                        loading = true
                        webView?.loadUrl(target)
                    }
                }) { Text("Искать") }
            }
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(220.dp).background(Color.White, RoundedCornerShape(10.dp)),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                loading = true
                                if (!url.isNullOrBlank()) currentUrl = url
                            }
                            override fun onPageFinished(view: WebView?, url: String?) {
                                loading = false
                                if (!url.isNullOrBlank()) currentUrl = url
                            }
                            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                                val uri = runCatching { Uri.parse(url ?: "") }.getOrNull()
                                return uri == null || uri.scheme !in listOf("http", "https")
                            }
                        }
                        webView = this
                        loadUrl(currentUrl)
                    }
                },
                update = { webView = it }
            )
            Button(
                enabled = !loading,
                onClick = {
                    webView?.evaluateJavascript(
                        "(function(){return JSON.stringify({title:document.title,text:(document.body?document.body.innerText:'')});})()"
                    ) { raw ->
                        try {
                            val json = JSONArray("[" + raw + "]").getJSONObject(0)
                            pageTitle = json.optString("title")
                            pageText = json.optString("text").take(12000)
                            status = if (pageText.isBlank()) "На странице не удалось извлечь текст. Попробуй другую страницу." else "Извлечён текст страницы. Проверь источник перед сохранением."
                        } catch (_: Exception) {
                            status = "Не удалось прочитать страницу."
                        }
                    }
                }
            ) { Text("Изучить открытую страницу") }
            if (pageText.isNotBlank()) {
                Text(pageTitle, color = Color(0xFFEAF0FF), fontSize = 12.sp)
                Text(pageText.take(500), color = Color(0xFFAAB6D0), fontSize = 10.sp)
                Button(onClick = {
                    scope.launch {
                        try {
                            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date())
                            val entry = "Заголовок: " + pageTitle + "\nИсточник: " + currentUrl +
                                "\nДата изучения: " + stamp + "\n\n" + pageText.take(3400)
                            withContext(Dispatchers.IO) {
                                LocalMemoryStore(context).remember(entry, "Интернет-источник")
                            }
                            status = "Сохранено в зашифрованную память. AI Duo сможет находить эти знания в следующих разговорах."
                        } catch (e: Exception) {
                            status = e.message ?: "Не удалось сохранить материал."
                        }
                    }
                }) { Text("Сохранить в знания") }
            }
            Text(if (loading) "Загружаю страницу…" else status, color = Color(0xFFAAB6D0), fontSize = 10.sp)
        }
    }
}
