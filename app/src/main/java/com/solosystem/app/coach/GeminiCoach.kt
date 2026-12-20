package com.solosystem.app.coach

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

class ChatMsg(val fromUser: Boolean, val text: String)

/** Stores Worker URL / app token / model name and the chat history (local only). */
class CoachConfig(context: Context) {
    private val prefs = context.getSharedPreferences("coach_cfg", Context.MODE_PRIVATE)

    var workerUrl: String
        get() = prefs.getString("url", "") ?: ""
        set(v) { prefs.edit().putString("url", v.trim()).apply() }

    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(v) { prefs.edit().putString("token", v.trim()).apply() }

    var model: String
        get() = prefs.getString("model", "gemini-2.5-flash") ?: "gemini-2.5-flash"
        set(v) { prefs.edit().putString("model", v.trim().ifEmpty { "gemini-2.5-flash" }).apply() }

    fun saved(key: String): String = prefs.getString("saved_$key", "") ?: ""
    fun save(key: String, value: String) { prefs.edit().putString("saved_$key", value).apply() }

    /** Only https:// is accepted: Android blocks cleartext HTTP (targetSdk >= 28) and the token must never travel unencrypted. */
    fun isReady(): Boolean = workerUrl.startsWith("https://", ignoreCase = true) && token.isNotBlank()

    fun loadMessages(): MutableList<ChatMsg> {
        val out = mutableListOf<ChatMsg>()
        try {
            val arr = JSONArray(prefs.getString("history", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(ChatMsg(o.getBoolean("u"), o.getString("t")))
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun saveMessages(list: List<ChatMsg>) {
        val arr = JSONArray()
        for (m in list.takeLast(30)) arr.put(JSONObject().put("u", m.fromUser).put("t", m.text))
        prefs.edit().putString("history", arr.toString()).apply()
    }
}

object GeminiClient {
    private val main = Handler(Looper.getMainLooper())

    /** Hard cap on the response body so a misbehaving endpoint can never exhaust memory. */
    private const val MAX_RESPONSE_CHARS = 400_000

    private fun readLimited(stream: InputStream?): String {
        if (stream == null) return ""
        stream.bufferedReader(Charsets.UTF_8).use { r ->
            val sb = StringBuilder()
            val buf = CharArray(8 * 1024)
            while (sb.length < MAX_RESPONSE_CHARS) {
                val n = r.read(buf)
                if (n < 0) break
                sb.append(buf, 0, n)
            }
            return sb.toString()
        }
    }

    /** Human readable (Persian) message for the failures that really happen on phones. */
    private fun describeFailure(e: Exception): String = when (e) {
        is UnknownHostException -> "به اینترنت یا آدرس Worker دسترسی نیست؛ اتصال و آدرس رو چک کن"
        is SocketTimeoutException -> "پاسخ دیر رسید (Timeout)؛ دوباره امتحان کن"
        is SSLException -> "اتصال امن HTTPS برقرار نشد؛ تاریخ/ساعت گوشی و آدرس Worker رو چک کن"
        is JSONException -> "پاسخ نامعتبر از سرور دریافت شد؛ دوباره امتحان کن"
        is IOException -> "اتصال به ورکر برقرار نشد: ${e.message ?: e.javaClass.simpleName}"
        else -> "خطای ناشناخته: ${e.message ?: e.javaClass.simpleName}"
    }

    /** onDone(text, error): exactly one of them is non-null. Always called on the main thread. */
    fun ask(
        cfg: CoachConfig,
        systemPrompt: String,
        history: List<ChatMsg>,
        onDone: (String?, String?) -> Unit
    ) {
        val model = cfg.model
        val url = cfg.workerUrl.trimEnd('/') + "/v1beta/models/" + model + ":generateContent"
        val token = cfg.token
        thread {
            var text: String? = null
            var error: String? = null
            var conn: HttpURLConnection? = null
            try {
                // Gemini wants alternating roles: merge consecutive messages of the same role.
                val contents = JSONArray()
                var lastRole = ""
                var buffer = StringBuilder()
                fun flush() {
                    if (lastRole.isNotEmpty()) {
                        contents.put(
                            JSONObject().put("role", lastRole).put(
                                "parts", JSONArray().put(JSONObject().put("text", buffer.toString()))
                            )
                        )
                    }
                }
                for (m in history.takeLast(14)) {
                    val role = if (m.fromUser) "user" else "model"
                    if (role != lastRole) {
                        flush()
                        buffer = StringBuilder()
                        lastRole = role
                    } else buffer.append("\n")
                    buffer.append(m.text)
                }
                flush()

                val generationConfig = JSONObject().put("temperature", 0.7).put("maxOutputTokens", 2048)
                // Gemini 2.5 Flash "thinks" by default and thinking tokens are billed AND counted against
                // maxOutputTokens, which makes short coaching answers slow, expensive and sometimes empty.
                // A fitness coach does not need it. (Budget 0 is only valid for the Flash family.)
                if (model.startsWith("gemini-2.5-flash")) {
                    generationConfig.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                }

                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                    .put("contents", contents)
                    .put("generationConfig", generationConfig)

                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 20000
                    readTimeout = 60000
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("x-app-token", token)
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val raw = readLimited(if (code in 200..299) conn.inputStream else conn.errorStream)

                if (code !in 200..299) {
                    val msg = try {
                        JSONObject(raw).getJSONObject("error").getString("message")
                    } catch (_: Exception) {
                        raw
                    }
                    error = when (code) {
                        401, 403 -> "توکن برنامه اشتباهه یا ورکر دسترسی رو رد کرد ($code)"
                        429 -> "سقف درخواست پر شده، چند لحظه بعد دوباره امتحان کن (429)"
                        in 500..599 -> "سرور موقتاً در دسترس نیست ($code)؛ کمی بعد دوباره امتحان کن"
                        else -> "خطا $code: ${msg.take(220)}"
                    }
                } else {
                    val json = JSONObject(raw)
                    val cands = json.optJSONArray("candidates")
                    if (cands == null || cands.length() == 0) {
                        val block = json.optJSONObject("promptFeedback")?.optString("blockReason")
                        error = if (!block.isNullOrEmpty()) "درخواست توسط Gemini مسدود شد ($block)" else "پاسخی دریافت نشد"
                    } else {
                        val cand = cands.getJSONObject(0)
                        val parts = cand.optJSONObject("content")?.optJSONArray("parts")
                        val sb = StringBuilder()
                        if (parts != null) {
                            for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
                        }
                        if (sb.isBlank()) {
                            error = when (cand.optString("finishReason")) {
                                "MAX_TOKENS" -> "پاسخ بیش از حد طولانی شد؛ سؤال رو کوتاه‌تر یا مشخص‌تر بپرس"
                                "SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", "RECITATION" -> "پاسخ توسط فیلتر ایمنی Gemini مسدود شد"
                                else -> "پاسخ خالی بود، دوباره بپرس"
                            }
                        } else text = sb.toString().trim()
                    }
                }
            } catch (e: Exception) {
                error = describeFailure(e)
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
            main.post { onDone(text, error) }
        }
    }
}
