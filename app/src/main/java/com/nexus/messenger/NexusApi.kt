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
        val id = obj["user"]?.jsonObject?.get("id")?.jsonPrimitive?.content
            ?: error("Сервер не вернул ID пользователя.")
        if (token.isNullOrBlank()) {
            error(if (register) "Аккаунт создан. Подтверди адрес электронной почты, затем войди." else "Сервер не выдал токен авторизации.")
        }
        saveSession(context, token, id)
        return id
    }

    suspend fun signUp(email: String, password: String): Boolean {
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
        val id = obj["user"]?.jsonObject?.get("id")?.jsonPrimitive?.content
            ?: error("Сервер не вернул ID пользователя.")
        if (token.isNullOrBlank()) return false
        saveSessionFromSignup(token, id)
        return true
    }

    private fun saveSessionFromSignup(token: String, id: String) {
        accessToken = token
        userId = id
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
        val id = obj["user"]?.jsonObject?.get("id")?.jsonPrimitive?.content
            ?: error("Сервер не вернул ID пользователя.")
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
        val id = user["id"]?.jsonPrimitive?.content ?: error("Сервер не вернул ID пользователя.")
        saveSession(context, token, id)
    }

    suspend fun saveProfile(username: String, displayName: String) {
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
        return json.decodeFromString(response.bodyAsText())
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
        val me = userId ?: error("Сначала войдите.")
        val chatId = UUID.randomUUID().toString()
        val create = client.post(url("/rest/v1/chats")) {
            headers(); header("Prefer", "return=minimal")
            contentType(ContentType.Application.Json)
            setBody(buildJsonArray { add(buildJsonObject {
                put("id", chatId); put("type", "direct"); put("created_by", me)
            }) })
        }
        if (!create.status.isSuccess()) error(parseError(create.bodyAsText()))
        val members = client.post(url("/rest/v1/chat_members")) {
            headers(); header("Prefer", "return=minimal")
            contentType(ContentType.Application.Json)
            setBody(buildJsonArray {
                add(buildJsonObject { put("chat_id", chatId); put("user_id", me); put("role", "member") })
                add(buildJsonObject { put("chat_id", chatId); put("user_id", otherUserId); put("role", "member") })
            })
        }
        if (!members.status.isSuccess()) error(parseError(members.bodyAsText()))
        return chatId
    }

    private fun parseError(body: String): String = try {
        json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.content
            ?: json.parseToJsonElement(body).jsonObject["msg"]?.jsonPrimitive?.content
            ?: body.take(240)
    } catch (_: Exception) { body.take(240) }
}
