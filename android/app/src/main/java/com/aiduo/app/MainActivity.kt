package com.aiduo.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val Bg = Color(0xFF0B1020)
private val Panel = Color(0xFF151D31)
private val Blue = Color(0xFF4C8DFF)
private val Green = Color(0xFF39B98A)
private val TextMain = Color(0xFFEAF0FF)
private val Muted = Color(0xFFAAB6D0)

data class ChatLine(val who: String, val text: String)

class MainActivity : ComponentActivity() {
    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("ru", "RU")
            }
        }
        setContent {
            LocalAiScreen(
                activity = this,
                onSpeak = { text -> tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "local-ai") }
            )
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocalAiScreen(activity: Activity, onSpeak: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val modelStore = remember { LocalModelStore(activity) }
    val runtime = remember { LocalLlmEngine(activity) }
    val memoryStore = remember { LocalMemoryStore(activity) }
    val messages = remember { mutableStateListOf<ChatLine>() }
    var input by remember { mutableStateOf("") }
    var modelReady by remember { mutableStateOf(modelStore.isInstalled()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(if (modelReady) "Локальная модель найдена" else "Сначала установи языковую модель") }
    var error by remember { mutableStateOf<String?>(null) }
    var showMemory by remember { mutableStateOf(false) }

    DisposableEffect(runtime) {
        onDispose { scope.launch { runtime.close() } }
    }

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                busy = true
                error = null
                status = "Копирую модель во внутреннюю память…"
                try {
                    val file = modelStore.importModel(uri)
                    status = "Загружаю модель в память телефона…"
                    val history = withContext(Dispatchers.IO) {
                        memoryStore.repairHistory()
                        memoryStore.recentTurns(16)
                    }
                    runtime.load(file)
                    modelReady = true
                    status = "ИИ работает локально · интернет для ответов не нужен"
                } catch (e: Exception) {
                    error = e.message ?: "Не удалось установить модель."
                    status = "Модель не загружена"
                } finally {
                    busy = false
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val history = withContext(Dispatchers.IO) {
            memoryStore.repairHistory()
            memoryStore.recentTurns(40)
        }
        messages.clear()
        history.forEach { turn ->
            messages.add(ChatLine(if (turn.role == "user") "Ты" else "AI", turn.content))
        }
        if (modelReady) {
            busy = true
            status = "Загружаю локальную модель…"
            try {
                runtime.load(modelStore.modelFile)
                status = "ИИ работает локально · интернет для ответов не нужен"
            } catch (e: Exception) {
                modelReady = false
                error = e.message ?: "Не удалось загрузить модель."
                status = "Не удалось запустить модель"
            } finally {
                busy = false
            }
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) input = spoken
    }

    fun sendMessage() {
        val text = input.trim()
        if (text.isBlank() || busy || !modelReady) return
        input = ""
        messages.add(ChatLine("Ты", text))
        busy = true
        error = null
        scope.launch {
            try {
                val explicitMemory = LocalMemoryStore.explicitMemoryRequest(text)
                if (explicitMemory != null) {
                    val confirmation = "Сохранил в локальную память: $explicitMemory"
                    withContext(Dispatchers.IO) {
                        memoryStore.remember(explicitMemory)
                        memoryStore.saveExchange(text, confirmation)
                    }
                    messages.add(ChatLine("AI", confirmation))
                    return@launch
                }
                val memoryContext = withContext(Dispatchers.IO) { memoryStore.relevantMemoryContext(text) }
                val prompt = if (memoryContext.isBlank()) text else
                    "Локальная память пользователя (используй как справочный контекст):\n$memoryContext\n\nСообщение пользователя:\n$text"
                messages.add(ChatLine("AI", ""))
                val answer = StringBuilder()
                runtime.stream(prompt).collect { chunk ->
                    answer.append(chunk)
                    messages[messages.lastIndex] = ChatLine("AI", answer.toString())
                }
                val finalText = answer.toString().trim()
                if (finalText.isBlank()) {
                    messages[messages.lastIndex] = ChatLine("AI", "Модель не вернула текст. Попробуй ещё раз.")
                } else {
                    withContext(Dispatchers.IO) { memoryStore.saveExchange(text, finalText) }
                    onSpeak(finalText)
                }
            } catch (e: Exception) {
                error = e.message ?: "Ошибка локальной генерации."
                if (messages.lastOrNull()?.who == "AI") {
                    messages.removeAt(messages.lastIndex)
                }
                if (messages.lastOrNull()?.who == "Ты" && messages.lastOrNull()?.text == text) {
                    messages.removeAt(messages.lastIndex)
                }
                // A failed native generation may leave the in-memory conversation unusable.
                // Recreate it from completed, persisted exchanges before allowing another prompt.
                try {
                    val completedHistory = withContext(Dispatchers.IO) { memoryStore.recentTurns(16) }
                    runtime.load(modelStore.modelFile)
                } catch (reloadError: Exception) {
                    modelReady = false
                    status = "Не удалось восстановить модель после ошибки"
                    error = (error ?: "Ошибка генерации.") + " Повторная загрузка: " +
                        (reloadError.message ?: "неизвестная ошибка")
                }
            } finally {
                busy = false
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Bg, surface = Panel, primary = Blue, secondary = Green,
        onBackground = TextMain, onSurface = TextMain
    )) {
        Scaffold(
            containerColor = Bg,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("AI DUO", color = TextMain)
                            Text("Локальный искусственный интеллект", color = Muted, fontSize = 11.sp)
                        }
                    },
                    actions = {
                        TextButton(onClick = { showMemory = true }) { Text("Память") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg)
                )
            },
            bottomBar = {
                Surface(color = Panel) {
                    Row(
                        Modifier.fillMaxWidth().padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            enabled = !busy,
                            onClick = {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Говори")
                                }
                                runCatching { speechLauncher.launch(intent) }
                                    .onFailure { error = "На телефоне не найден сервис распознавания речи." }
                            }
                        ) { Icon(Icons.Default.Mic, contentDescription = "Голосовой ввод", tint = Green) }
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Напиши сообщение…") },
                            enabled = modelReady && !busy,
                            maxLines = 4,
                            shape = RoundedCornerShape(18.dp)
                        )
                        IconButton(
                            enabled = modelReady && !busy && input.isNotBlank(),
                            onClick = { sendMessage() }
                        ) { Icon(Icons.Default.Send, contentDescription = "Отправить", tint = Blue) }
                    }
                }
            }
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Мозг помощника", color = TextMain, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Text(if (modelReady) "ЛОКАЛЬНО" else "НЕ УСТАНОВЛЕН", color = if (modelReady) Green else Muted, fontSize = 10.sp)
                        }
                        Text(status, color = Muted, fontSize = 12.sp)
                        if (!modelReady) {
                            Text(
                                "Для начала подойдёт Gemma 3 1B, квантованная int4 (около 584 МБ, контекст до 4096 токенов). Токенизатор входит в файл модели.",
                                color = TextMain, fontSize = 12.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !busy,
                                    onClick = { modelPicker.launch(arrayOf("*/*")) },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Выбрать файл модели") }
                                OutlinedButton(
                                    onClick = {
                                        val url = Uri.parse("https://huggingface.co/litert-community/Gemma3-1B-IT/tree/main")
                                        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, url)) }
                                    }
                                ) { Text("Скачать") }
                            }
                            Text(
                                "Сначала прими условия лицензии Gemma и скачай файл gemma3-1b-it-int4.litertlm. Затем выбери его здесь. Модель не вшивается в APK.",
                                color = Muted, fontSize = 10.sp
                            )
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Генерация токенов на устройстве · CPU", color = Green, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                TextButton(
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch {
                                            runtime.close()
                                            modelReady = false
                                            status = "Выбери файл модели для повторной загрузки"
                                        }
                                    }
                                ) { Text("Сменить модель") }
                            }
                        }
                    }
                }

                if (error != null) {
                    Text(error!!, color = Color(0xFFFF8A80), fontSize = 12.sp)
                }

                if (messages.isEmpty()) {
                    Spacer(Modifier.height(20.dp))
                    Text("Привет! Я работаю на твоём телефоне. После установки модели смогу отвечать без облака и API-ключей.", color = Muted)
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(messages) { _, message ->
                            val isUser = message.who == "Ты"
                            Surface(
                                color = if (isUser) Color(0xFF173B65) else Panel,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(message.who, color = if (isUser) Color(0xFF9FC4FF) else Green, fontSize = 10.sp)
                                    Text(message.text.ifBlank { if (busy) "Думаю…" else "" }, color = TextMain, fontSize = 14.sp)
                                }
                            }
                        }
                    }
                }
                if (busy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Green)
                }
            }
        }
    }

    if (showMemory) {
        AlertDialog(
            onDismissRequest = { showMemory = false },
            title = { Text("Память помощника") },
            text = { LocalMemoryPanel(activity) },
            confirmButton = { TextButton(onClick = { showMemory = false }) { Text("Закрыть") } }
        )
    }
}
