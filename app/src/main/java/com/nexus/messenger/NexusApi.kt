package com.nexus.messenger

import android.content.Context
import io.ktor.client.*
import io.ktor.client.engine.android.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.json.*
import java.util.UUID

@kotlinx.serialization.Serializable
data class NexusProfile(
    val id: String,
    val username: String,
    val display_name: String,
    val avatar_url: String? = null
)

@kotlinx.serialization.Serializable
data class NexusChat(
    val id: String,
    val type: String = "direct",
    val title: String? = null
)

@kotlinx.serialization.Serializable
data class NexusMessage(
    val id: String,
    val chat_id: String,
    val sender_id: String,
    val content: String,
    val created_at: String? = null,
    val attachment_url: String? = null,
    val attachment_type: String? = null
)

object NexusApi {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val client = HttpClient(Android) {
        install(ContentNegotiation) { json(json) }
    }
    private var accessToken: String? = null
    private var userId: String? = null

    val configured: Boolean
        get() = BuildConfig.SUPABASE_URL.startsWith("https://") &&
            BuildConfig.SUPABASE_ANON_KEY.isNotBlank()

    fun restore(context: Context) {
        val prefs = context.getSharedPreferences("nexus_session", Context.MODE_PRIVATE)
        accessToken = prefs.getString("access_token", null)
        userId = prefs.getString("user_id", null)
    }

    fun saveSession(context: Context, token: String, id: String) {
        accessToken = token
        userId = id
        context.getSharedPreferences("nexus_session", Context.MODE_PRIVATE)
            .edit().putString("access_token", token).putString("user_id", id).apply()
    }

    fun signOut(context: Context) {
        accessToken = null
        userId = null
        context.getSharedPreferences("nexus_session", Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun currentUserId(): String? = userId

    fun isProfileReady(context: Context): Boolean =
        context.getSharedPreferences("nexus_session", Context.MODE_PRIVATE).getBoolean("profile_complete", false)

    private fun userIdFrom(obj: JsonObject): String? =
        obj["user"]?.jsonObject?.get("id")?.jsonPrimitive?.content
            ?: obj["id"]?.jsonPrimitive?.content

    private fun url(path: String) = BuildConfig.SUPABASE_URL.trimEnd('/') + path
    private fun HttpRequestBuilder.headers(auth: Boolean = true) {
        header("apikey", BuildConfig.SUPABASE_ANON_KEY)
        header(HttpHeaders.Authorization, "Bearer " + (if (auth) accessToken ?: BuildConfig.SUPABASE_ANON_KEY else BuildConfig.SUPABASE_ANON_KEY))
    }

    suspend fun auth(context: Context, email: String, password: String, register: Boolean): String {
        check(configured) { "Сначала нужно подключить Supabase в настройках сборки." }
        val endpoint = if (register) "/auth/v1/signup" else "/auth/v1/token?grant_type=password"
        val response = client.post(url(endpoint)) {
            headers(false)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("email", email.trim())
                put("password", password)
            })
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) error(parseError(body))
        val obj = json.parseToJsonElement(body).jsonObject
        val token = obj["access_token"]?.jsonPrimitive?.content
        val id = userIdFrom(obj)
            ?: error("Supabase создал ответ регистрации, но не вернул ID пользователя. Проверь Authentication → Users.")
        if (token.isNullOrBlank()) {
            error(if (register) "Аккаунт создан. Подтверди адрес электронной почты, затем войди." else "Сервер не выдал токен авторизации.")
        }
        saveSession(context, token, id)
        return id
    }

    suspend fun signUp(context: Context, email: String, password: String): Boolean {
        check(configured) { "Сначала нужно подключить Supabase в настройках сборки." }
        val response = client.post(url("/auth/v1/signup")) {
            headers(false)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("email", email.trim()); put("password", password) })
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) error(parseError(body))
        val obj = json.parseToJsonElement(body).jsonObject
        val token = obj["access_token"]?.jsonPrimitive?.content
        val id = userIdFrom(obj)
            ?: error("Supabase создал ответ регистрации, но не вернул ID пользователя. Проверь Authentication → Users.")
        if (token.isNullOrBlank()) return false
        saveSession(context, token, id)
        return true
    }

    suspend fun verifyEmail(context: Context, email: String, code: String, type: String = "signup") {
        val response = client.post(url("/auth/v1/verify")) {
            headers(false)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("email", email.trim()); put("token", code.trim()); put("type", type) })
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) error(parseError(body))
        val obj = json.parseToJsonElement(body).jsonObject
        val token = obj["access_token"]?.jsonPrimitive?.content
            ?: error("Почта подтверждена, но сервер не выдал сессию. Попробуй войти.")
        val id = userIdFrom(obj)
            ?: error("Supabase не вернул ID пользователя после подтверждения почты.")
        saveSession(context, token, id)
    }

    suspend fun resendSignupCode(email: String) {
        val response = client.post(url("/auth/v1/resend")) {
            headers(false)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("email", email.trim()); put("type", "signup") })
        }
        if (!response.status.isSuccess()) error(parseError(response.bodyAsText()))
    }

    suspend fun sendPasswordRecovery(email: String) {
        val response = client.post(url("/auth/v1/recover")) {
            headers(false)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("email", email.trim()) })
        }
        if (!response.status.isSuccess()) error(parseError(response.bodyAsText()))
    }

    suspend fun verifyRecoveryCode(context: Context, email: String, code: String, newPassword: String) {
        val verify = client.post(url("/auth/v1/verify")) {
            headers(false)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("email", email.trim()); put("token", code.trim()); put("type", "recovery") })
        }
        val verifyBody = verify.bodyAsText()
        if (!verify.status.isSuccess()) error(parseError(verifyBody))
        val token = json.parseToJsonElement(verifyBody).jsonObject["access_token"]?.jsonPrimitive?.content
            ?: error("Не удалось подтвердить код восстановления.")
        val update = client.put(url("/auth/v1/user")) {
            header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("password", newPassword) })
        }
        if (!update.status.isSuccess()) error(parseError(update.bodyAsText()))
        val user = json.parseToJsonElement(update.bodyAsText()).jsonObject
        val id = userIdFrom(user) ?: error("Supabase не вернул ID пользователя после смены пароля.")
        saveSession(context, token, id)
    }

    suspend fun saveProfile(context: Context, username: String, displayName: String) {
        val id = userId ?: error("Сначала войдите в аккаунт.")
        require(username.matches(Regex("[a-zA-Z0-9_]{3,24}"))) {
            "Ник: 3–24 символа, латинские буквы, цифры или _."
        }
        val payload = buildJsonObject {
            put("id", id); put("username", username.lowercase())
            put("display_name", displayName.trim())
        }
        val response = client.post(url("/rest/v1/profiles?on_conflict=id")) {
            headers(); header("Prefer", "resolution=merge-duplicates,return=minimal")
            contentType(ContentType.Application.Json); setBody(payload)
        }
        if (!response.status.isSuccess()) error(parseError(response.bodyAsText()))
        context.getSharedPreferences("nexus_session", Context.MODE_PRIVATE)
            .edit().putBoolean("profile_complete", true).apply()
    }

    suspend fun searchUsers(query: String): List<NexusProfile> {
        val q = query.trim().lowercase()
        if (q.isBlank()) return emptyList()
        val response = client.get(url("/rest/v1/profiles?select=id,username,display_name,avatar_url&username=ilike.*${q}*&limit=30")) { headers() }
        if (!response.status.isSuccess()) error(parseError(response.bodyAsText()))
        return json.decodeFromString(response.bodyAsText())
    }

    suspend fun myChats(): List<NexusChat> {
        val id = userId ?: error("Сначала войдите.")
        val memberships = client.get(url("/rest/v1/chat_members?select=chat_id&user_id=eq.$id")) { headers() }
        if (!memberships.status.isSuccess()) error(parseError(memberships.bodyAsText()))
        val ids = json.parseToJsonElement(memberships.bodyAsText()).jsonArray.mapNotNull {
            it.jsonObject["chat_id"]?.jsonPrimitive?.content
        }
        if (ids.isEmpty()) return emptyList()
        val filter = ids.joinToString(",") { "\"$it\"" }
        val response = client.get(url("/rest/v1/chats?select=id,type,title&id=in.($filter)&order=created_at.desc")) { headers() }
        if (!response.status.isSuccess()) error(parseError(response.bodyAsText()))
        return json.decodeFromString(response.bodyAsText())
    }

    suspend fun messages(chatId: String): List<NexusMessage> {
        val response = client.get(url("/rest/v1/messages?select=id,chat_id,sender_id,content,created_at,attachment_url,attachment_type&chat_id=eq.$chatId&order=created_at.asc&limit=200")) { headers() }
        if (!response.status.isSuccess()) error(parseError(response.bodyAsText()))
        val parsed: List<NexusMessage> = json.decodeFromString(response.bodyAsText())
        return parsed.map { message ->
            val path = message.attachment_url
            if (path.isNullOrBlank() || path.startsWith("http")) message
            else message.copy(attachment_url = signedMediaUrl(path))
        }
    }

    suspend fun sendMessage(chatId: String, text: String) {
        val sender = userId ?: error("Сначала войдите.")
        val response = client.post(url("/rest/v1/messages")) {
            headers(); header("Prefer", "return=minimal")
            contentType(ContentType.Application.Json)
            setBody(buildJsonArray {
                add(buildJsonObject {
                    put("id", UUID.randomUUID().toString()); put("chat_id", chatId)
                    put("sender_id", sender); put("content", text)
                })
            })
        }
        if (!response.status.isSuccess()) error(parseError(response.bodyAsText()))
    }

    suspend fun createDirectChat(otherUserId: String): String {
        val response = client.post(url("/rest/v1/rpc/create_direct_chat")) {
            headers()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("p_other_user_id", otherUserId) })
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) error(parseError(body))
        return json.parseToJsonElement(body).jsonPrimitive.content
    }

    suspend fun createGroupChat(title: String, memberIds: List<String>): String {
        val response = client.post(url("/rest/v1/rpc/create_group_chat")) {
            headers()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("p_title", title.trim())
                put("p_member_ids", buildJsonArray { memberIds.forEach { add(it) } })
            })
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) error(parseError(body))
        return json.parseToJsonElement(body).jsonPrimitive.content
    }

    suspend fun sendAttachment(chatId: String, bytes: ByteArray, mimeType: String): String {
        val sender = userId ?: error("Сначала войдите.")
        require(mimeType.startsWith("image/") || mimeType.startsWith("video/") || mimeType.startsWith("audio/")) {
            "Этот тип файла нельзя отправить."
        }
        val extension = when (mimeType) {
            "audio/mp4" -> "m4a"
            "audio/aac" -> "aac"
            "audio/3gpp" -> "3gp"
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "video/quicktime" -> "mov"
            else -> "bin"
        }
        val name = "$chatId/$sender/${UUID.randomUUID()}.$extension"
        val upload = client.post(url("/storage/v1/object/nexus-media/$name")) {
            header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            header(HttpHeaders.Authorization, "Bearer " + (accessToken ?: error("Сессия истекла.")))
            header("Content-Type", mimeType)
            header("x-upsert", "false")
            setBody(bytes)
        }
        if (!upload.status.isSuccess()) error(parseError(upload.bodyAsText()))
        val response = client.post(url("/rest/v1/messages")) {
            headers()
            header("Prefer", "return=minimal")
            contentType(ContentType.Application.Json)
            setBody(buildJsonArray { add(buildJsonObject {
                put("id", UUID.randomUUID().toString())
                put("chat_id", chatId)
                put("sender_id", sender)
                put("content", "")
                put("attachment_url", name)
                put("attachment_type", when { mimeType.startsWith("video/") -> "video"; mimeType.startsWith("audio/") -> "audio"; else -> "image" })
            }) })
        }
        if (!response.status.isSuccess()) error(parseError(response.bodyAsText()))
        return name
    }

    private suspend fun signedMediaUrl(path: String): String {
        val response = client.post(url("/storage/v1/object/sign/nexus-media/$path")) {
            header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            header(HttpHeaders.Authorization, "Bearer " + (accessToken ?: error("Сессия истекла.")))
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("expiresIn", 3600) })
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) error(parseError(body))
        val signed = json.parseToJsonElement(body).jsonObject["signedURL"]?.jsonPrimitive?.content
            ?: error("Не удалось получить ссылку на файл.")
        return BuildConfig.SUPABASE_URL.trimEnd('/') + "/storage/v1" + signed
    }

    private fun parseError(body: String): String = try {
        json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.content
            ?: json.parseToJsonElement(body).jsonObject["msg"]?.jsonPrimitive?.content
            ?: body.take(240)
    } catch (_: Exception) { body.take(240) }
}
