package com.nexus.messenger

import android.os.Bundle
import android.content.Intent
import android.media.MediaRecorder
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val Bg = Color(0xFF0B1020)
private val Panel = Color(0xFF151D31)
private val Accent = Color(0xFF7894FF)
private val Muted = Color(0xFF9AA7C2)
private val Ink = Color(0xFFF4F6FF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NexusApi.restore(this)
        setContent { NexusRoot(this) }
    }
}

@Composable
private fun NexusRoot(activity: ComponentActivity) {
    var signedIn by remember { mutableStateOf(NexusApi.currentUserId() != null) }
    var profileReady by remember { mutableStateOf(NexusApi.isProfileReady(activity)) }
    var selectedTab by remember { mutableStateOf(0) }
    var openedChat by remember { mutableStateOf<String?>(null) }
    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Panel)) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            when {
                !signedIn -> AuthScreen(activity, onSignedIn = { signedIn = true })
                !profileReady -> ProfileScreen(activity, onSaved = { profileReady = true })
                openedChat != null -> ChatScreen(openedChat!!, onBack = { openedChat = null })
                else -> HomeScreen(
                    selectedTab,
                    onTab = { selectedTab = it },
                    onOpenChat = { openedChat = it },
                    onSignOut = { NexusApi.signOut(activity); signedIn = false; profileReady = false }
                )
            }
        }
    }
}

@Composable
private fun AuthScreen(activity: ComponentActivity, onSignedIn: () -> Unit) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var register by remember { mutableStateOf(true) }
    var verifyMode by remember { mutableStateOf(false) }
    var recoveryMode by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("NEXUS", color = Ink, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
        Text("Твои люди. Твои разговоры.", color = Muted)
        Spacer(Modifier.height(32.dp))
        Text(when { verifyMode -> "Подтверждение почты"; recoveryMode -> "Восстановление пароля"; register -> "Создать аккаунт"; else -> "Войти" }, color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        if (!verifyMode) {
            OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true)
            Spacer(Modifier.height(10.dp))
        }
        if (verifyMode) {
            Text("Введи код из письма, отправленного на $email", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(code, { code = it.filter(Char::isDigit).take(8) }, Modifier.fillMaxWidth(), label = { Text("Код подтверждения") }, singleLine = true)
        } else if (recoveryMode) {
            OutlinedTextField(code, { code = it.filter(Char::isDigit).take(8) }, Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(newPassword, { newPassword = it }, Modifier.fillMaxWidth(), label = { Text("Новый пароль") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
        } else {
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Пароль") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
        }
        notice?.let { Text(it, color = Accent, fontSize = 13.sp) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        Spacer(Modifier.height(16.dp))
        Button(
            enabled = !busy && email.contains("@") && when { verifyMode -> code.length >= 6; recoveryMode -> code.length >= 6 && newPassword.length >= 6; else -> password.length >= 6 },
            onClick = {
                scope.launch {
                    busy = true; error = null; notice = null
                    try {
                        when {
                            verifyMode -> { NexusApi.verifyEmail(activity, email, code); onSignedIn() }
                            recoveryMode -> { NexusApi.verifyRecoveryCode(activity, email, code, newPassword); onSignedIn() }
                            register -> {
                                val immediate = NexusApi.signUp(activity, email, password)
                                if (immediate) onSignedIn() else {
                                    verifyMode = true
                                    notice = "Код подтверждения отправлен на почту."
                                }
                            }
                            else -> { NexusApi.auth(activity, email, password, false); onSignedIn() }
                        }
                    } catch (e: Exception) { error = e.message ?: "Не удалось выполнить операцию." }
                    finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth().height(52.dp)
        ) { Text(if (busy) "Подождите…" else when { verifyMode -> "Подтвердить"; recoveryMode -> "Сменить пароль"; register -> "Зарегистрироваться"; else -> "Войти" }) }
        if (verifyMode) {
            TextButton(enabled = !busy, onClick = {
                scope.launch { busy = true; error = null
                    try { NexusApi.resendSignupCode(email); notice = "Новый код отправлен." }
                    catch (e: Exception) { error = e.message }
                    finally { busy = false }
                }
            }) { Text("Отправить код повторно") }
        } else if (recoveryMode) {
            TextButton(onClick = { recoveryMode = false; code = ""; error = null }) { Text("Назад ко входу") }
        } else {
            if (!register) TextButton(onClick = {
                scope.launch { busy = true; error = null
                    try { NexusApi.sendPasswordRecovery(email); recoveryMode = true; notice = "Код восстановления отправлен на почту." }
                    catch (e: Exception) { error = e.message }
                    finally { busy = false }
                }
            }, enabled = !busy && email.contains("@")) { Text("Забыли пароль?") }
            TextButton(onClick = { register = !register; error = null; notice = null }) {
                Text(if (register) "Уже есть аккаунт? Войти" else "Создать новый аккаунт")
            }
        }
        Text("Регистрация и вход выполняются через подключённый Supabase Auth.", color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun ProfileScreen(activity: ComponentActivity, onSaved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var display by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Настрой профиль", color = Ink, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(18.dp))
        OutlinedTextField(display, { display = it }, Modifier.fillMaxWidth(), label = { Text("Имя") })
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(username, { username = it.lowercase() }, Modifier.fillMaxWidth(), label = { Text("Уникальный ник") }, prefix = { Text("@") })
        Text("3–24 символа: a–z, 0–9 и _", color = Muted, fontSize = 12.sp)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(16.dp))
        Button(enabled = !busy && display.isNotBlank() && username.length >= 3, onClick = {
            scope.launch {
                busy = true; error = null
                try { NexusApi.saveProfile(activity, username, display); onSaved() }
                catch (e: Exception) { error = e.message ?: "Не удалось сохранить профиль." }
                finally { busy = false }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Сохранение…" else "Сохранить профиль") }
    }
}

@Composable
private fun HomeScreen(tab: Int, onTab: (Int) -> Unit, onOpenChat: (String) -> Unit, onSignOut: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("NEXUS", color = Ink, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                Text(listOf("Чаты", "Поиск", "Профиль", "Настройки")[tab], color = Muted, fontSize = 12.sp)
            }
            Icon(Icons.Default.Bolt, null, tint = Accent)
        }
        Box(Modifier.weight(1f)) {
            when (tab) {
                0 -> ChatsScreen(onOpenChat)
                1 -> SearchScreen(onOpenChat)
                2 -> ProfileInfoScreen()
                else -> SettingsScreen(onSignOut)
            }
        }
        NavigationBar(containerColor = Panel) {
            listOf(Icons.Default.Chat, Icons.Default.Search, Icons.Default.Person, Icons.Default.Settings).forEachIndexed { i, icon ->
                NavigationBarItem(selected = tab == i, onClick = { onTab(i) }, icon = { Icon(icon, null) },
                    label = { Text(listOf("Чаты", "Поиск", "Профиль", "Настройки")[i]) })
            }
        }
    }
}

@Composable
private fun ChatsScreen(onOpen: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var chats by remember { mutableStateOf<List<NexusChat>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        try { chats = NexusApi.myChats() } catch (e: Exception) { error = e.message }
        loading = false
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!loading && chats.isEmpty() && error == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.ChatBubbleOutline, null, tint = Accent, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("Пока нет чатов", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Найди пользователя во вкладке «Поиск».", color = Muted)
                }
            }
        } else LazyColumn {
            items(chats) { chat ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(chat.id) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).background(Color(0xFF29375F), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Groups, null, tint = Ink)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(chat.title ?: "Личный чат", color = Ink, fontWeight = FontWeight.SemiBold)
                }
                HorizontalDivider(color = Panel)
            }
        }
    }
}

@Composable
private fun SearchScreen(onOpenChat: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<NexusProfile>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Найти по нику") }, prefix = { Text("@") }, singleLine = true)
        Button(enabled = query.length >= 3 && !busy, onClick = {
            scope.launch {
                busy = true; error = null
                try { results = NexusApi.searchUsers(query) } catch (e: Exception) { error = e.message }
                busy = false
            }
        }) { Text(if (busy) "Поиск…" else "Найти") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyColumn {
            items(results) { user ->
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(user.display_name, color = Ink, fontWeight = FontWeight.SemiBold)
                        Text("@${user.username}", color = Muted, fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        scope.launch {
                            try { onOpenChat(NexusApi.createDirectChat(user.id)) }
                            catch (e: Exception) { error = e.message }
                        }
                    }) { Text("Написать") }
                }
            }
        }
    }
}

@Composable
private fun ChatScreen(chatId: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var messages by remember { mutableStateOf<List<NexusMessage>>(emptyList()) }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var mediaError by remember { mutableStateOf<String?>(null) }
    var recording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    val startRecording = {
        runCatching {
            val file = File(context.cacheDir, "nexus_voice_${System.currentTimeMillis()}.m4a")
            val mediaRecorder = MediaRecorder()
            mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mediaRecorder.setOutputFile(file.absolutePath)
            mediaRecorder.prepare()
            mediaRecorder.start()
            recordingFile = file
            recorder = mediaRecorder
            recording = true
            mediaError = null
        }.onFailure { mediaError = it.message ?: "Не удалось начать запись." }
    }
    val stopRecording = {
        val file = recordingFile
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        recording = false
        if (file != null && file.exists()) scope.launch {
            try {
                NexusApi.sendAttachment(chatId, file.readBytes(), "audio/mp4")
                messages = NexusApi.messages(chatId)
                mediaError = null
            } catch (e: Exception) { mediaError = e.message ?: "Не удалось отправить голосовое сообщение." }
            finally { file.delete(); recordingFile = null }
        }
    }
    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else mediaError = "Для записи нужно разрешить доступ к микрофону."
    }
    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                require(mime.startsWith("image/") || mime.startsWith("video/")) { "Можно отправлять только фото и видео." }
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Не удалось прочитать выбранный файл.")
                NexusApi.sendAttachment(chatId, bytes, mime)
                messages = NexusApi.messages(chatId)
                mediaError = null
            } catch (e: Exception) { mediaError = e.message ?: "Не удалось отправить файл." }
        }
    }
    LaunchedEffect(chatId) {
        while (true) {
            try { messages = NexusApi.messages(chatId); error = null }
            catch (e: Exception) { error = e.message }
            kotlinx.coroutines.delay(4000)
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(Panel).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null, tint = Ink) }
            Text("Переписка", color = Ink, fontWeight = FontWeight.Bold)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(12.dp)) {
            items(messages) { message ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.sender_id == NexusApi.currentUserId()) Arrangement.End else Arrangement.Start) {
                    Surface(color = if (message.sender_id == NexusApi.currentUserId()) Color(0xFF293B70) else Panel, shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            if (!message.content.isBlank()) Text(message.content, color = Ink)
                            if (!message.attachment_url.isNullOrBlank()) {
                                Text(
                                    when (message.attachment_type) { "video" -> "▶ Видео"; "audio" -> "♫ Голосовое сообщение"; else -> "▧ Фото" },
                                    color = Color(0xFFBFD0FF),
                                    modifier = Modifier.clickable {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(message.attachment_url)))
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(7.dp))
            }
        }
        if (recording) Text("Идёт запись голосового сообщения… Нажми Stop для отправки.", color = Color(0xFFFF9AA2), modifier = Modifier.padding(horizontal = 12.dp), fontSize = 12.sp)
        mediaError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp), fontSize = 12.sp) }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { mediaPicker.launch("*/*") }) { Icon(Icons.Default.AttachFile, null, tint = Accent) }
            IconButton(onClick = {
                if (recording) stopRecording()
                else if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                else audioPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            }) { Icon(if (recording) Icons.Default.Stop else Icons.Default.Mic, null, tint = if (recording) Color(0xFFFF6B75) else Accent) }
            OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text("Сообщение") }, maxLines = 4)
            IconButton(onClick = {
                val outgoing = text.trim()
                if (outgoing.isNotEmpty()) scope.launch {
                    try { NexusApi.sendMessage(chatId, outgoing); text = ""; messages = NexusApi.messages(chatId) }
                    catch (e: Exception) { error = e.message }
                }
            }) { Icon(Icons.Default.Send, null, tint = Accent) }
        }
    }
}

@Composable
private fun ProfileInfoScreen() {
    Column(Modifier.fillMaxSize().padding(22.dp)) {
        Text("Профиль", color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text("Профиль аккаунта хранится в таблице profiles Supabase.", color = Muted)
    }
}

@Composable
private fun SettingsScreen(onSignOut: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(22.dp)) {
        Text("Настройки", color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(20.dp))
        Text("Уведомления и звонки подключаются на следующих сервисных этапах.", color = Muted)
        Spacer(Modifier.height(24.dp))
        OutlinedButton(onClick = onSignOut) { Text("Выйти из аккаунта") }
    }
}
