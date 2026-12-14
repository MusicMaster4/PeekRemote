package com.peekremote.mobile.net

import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class MonitorInfo(
    val id: Int,
    val label: String,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val primary: Boolean,
)

data class SessionItem(
    val id: String,
    val deviceName: String,
    val clientIp: String,
    val createdAt: String,
    val isOwner: Boolean,
    val isCurrent: Boolean,
)

data class PairResult(
    val baseUrl: String,
    val deviceToken: String,
    val deviceId: String,
    val hostName: String,
    val hostOs: String,
    val isOwner: Boolean,
    val monitors: List<MonitorInfo>,
)

data class ParsedQr(
    val baseUrl: String,
    val qrToken: String?,
)

class UnauthorizedException(message: String) : IOException(message)

object PeekApiClient {
    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .pingInterval(18, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun deviceLabel(): String {
        val brand = (Build.MANUFACTURER ?: "").trim()
        val model = (Build.MODEL ?: "Android").trim()
        val full = if (brand.isNotBlank() && !model.startsWith(brand, ignoreCase = true)) {
            "$brand $model"
        } else {
            model
        }
        return full.take(56)
    }

    // Android build properties can contain Unicode. OkHttp only accepts visible ASCII here.
    internal fun headerText(value: String): String = value.map { if (it in ' '..'~') it else '?' }.joinToString("")

    fun userAgent(): String = headerText(
        "PeekRemoteAndroid/${com.peekremote.mobile.BuildConfig.APP_VERSION_NAME} (Android ${Build.VERSION.RELEASE}; ${Build.MODEL})"
    )

    /**
     * Parses a QR code emitted by Peek Remote Desktop:
     *   https://my-pc.tail1234.ts.net/peekremote/api/qr-login?t=<token>
     * or a direct host URL:
     *   https://my-pc.tail1234.ts.net/peekremote
     */
    fun parseQrContent(raw: String): ParsedQr? {
        val trimmed = raw.trim()
        if (trimmed.isBlank() || trimmed.any { it.isISOControl() }) return null
        val normalized = when {
            trimmed.startsWith("peekremote://", ignoreCase = true) -> "https://" + trimmed.substringAfter("://")
            "://" !in trimmed -> "https://$trimmed"
            else -> trimmed
        }
        // Parse with the same rules as the actual connection, including IPv6 and port validation.
        val url = normalized.toHttpUrlOrNull() ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        val path = url.encodedPath.trimEnd('/').removeSuffix("/api/qr-login")
        return ParsedQr(
            baseUrl = url.newBuilder().encodedPath(path.ifEmpty { "/" }).query(null).fragment(null)
                .build().toString().trimEnd('/'),
            qrToken = url.queryParameter("t")?.takeIf { it.isNotBlank() },
        )
    }

    fun normalizeManualBaseUrl(input: String): String {
        val base = parseQrContent(input)?.baseUrl ?: return ""
        // Default Peek Remote Tailscale Serve mount path if user typed bare hostname
        return if ('/' !in base.substringAfter("://")) "$base/peekremote" else base
    }

    suspend fun pairWithQr(baseUrl: String, qrToken: String): PairResult = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("token", qrToken)
            put("device_name", deviceLabel())
        }.toString()
        val json = postJson("$baseUrl/api/pair/qr", body, token = null)
        parsePairResult(baseUrl, json, fallbackToken = "")
    }

    suspend fun pairWithPin(baseUrl: String, pin: String): PairResult = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("pin", pin.trim())
            put("device_name", deviceLabel())
        }.toString()
        val json = postJson("$baseUrl/api/pair/pin", body, token = null)
        parsePairResult(baseUrl, json, fallbackToken = "")
    }

    suspend fun resumeSession(baseUrl: String, deviceToken: String): PairResult = withContext(Dispatchers.IO) {
        val json = postJson("$baseUrl/api/pair/resume", "{}", token = deviceToken)
        parsePairResult(baseUrl, json, fallbackToken = deviceToken)
    }

    suspend fun listSessions(baseUrl: String, deviceToken: String): List<SessionItem> = withContext(Dispatchers.IO) {
        val json = getJson("$baseUrl/api/sessions", token = deviceToken)
        val arr = json.optJSONArray("sessions") ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    SessionItem(
                        id = o.optString("id"),
                        deviceName = o.optString("device_name").ifBlank { o.optString("user_agent", "Device").take(36) },
                        clientIp = o.optString("client_ip", ""),
                        createdAt = o.optString("created_at", ""),
                        isOwner = o.optBoolean("is_owner", false),
                        isCurrent = o.optBoolean("is_current", false),
                    )
                )
            }
        }
    }

    suspend fun revokeSession(baseUrl: String, deviceToken: String, pubId: String): Boolean = withContext(Dispatchers.IO) {
        val json = postJson("$baseUrl/api/sessions/${Uri.encode(pubId)}/revoke", "{}", token = deviceToken)
        json.optBoolean("revoked_self", false)
    }

    suspend fun setPrivacy(baseUrl: String, deviceToken: String, enabled: Boolean): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().put("enabled", enabled).toString()
        val json = postJson("$baseUrl/api/privacy", body, token = deviceToken)
        json.optBoolean("enabled", enabled)
    }

    suspend fun readClipboardNow(baseUrl: String, deviceToken: String): String = withContext(Dispatchers.IO) {
        val json = postJson("$baseUrl/api/clipboard/read", "{}", token = deviceToken)
        if (json.optBoolean("enabled", false)) json.optString("text", "") else ""
    }

    suspend fun sendHttpInput(baseUrl: String, deviceToken: String, payload: JSONObject) = withContext(Dispatchers.IO) {
        postJson("$baseUrl/api/input", payload.toString(), token = deviceToken)
    }

    private fun parsePairResult(baseUrl: String, json: JSONObject, fallbackToken: String): PairResult {
        val monArr = json.optJSONArray("monitors") ?: JSONArray()
        val monitors = buildList {
            for (i in 0 until monArr.length()) {
                val m = monArr.optJSONObject(i) ?: continue
                add(
                    MonitorInfo(
                        id = m.optInt("id", i + 1),
                        label = m.optString("label", "Monitor ${i + 1}"),
                        left = m.optInt("left", 0),
                        top = m.optInt("top", 0),
                        width = m.optInt("width", 1920),
                        height = m.optInt("height", 1080),
                        primary = m.optBoolean("primary", i == 0),
                    )
                )
            }
        }
        val token = if (json.isNull("device_token")) fallbackToken else json.optString("device_token", fallbackToken)
        if (!json.optBoolean("ok") || token.isBlank() || token.any { it !in '!'..'~' }) {
            throw IOException("Invalid pairing response. Check the computer address and try again.")
        }
        return PairResult(
            baseUrl = baseUrl.trimEnd('/'),
            deviceToken = token,
            deviceId = json.optString("device_id", ""),
            hostName = json.optString("host_name", "Computer").ifBlank { "Computer" },
            hostOs = json.optString("os", "windows"),
            isOwner = json.optBoolean("is_owner", true),
            monitors = monitors,
        )
    }

    private fun getJson(url: String, token: String?): JSONObject {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent())
            .apply { if (!token.isNullOrBlank()) header("Authorization", "Bearer $token") }
            .get()
            .build()
        return executeJson(req)
    }

    private fun postJson(url: String, body: String, token: String?): JSONObject {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent())
            .apply { if (!token.isNullOrBlank()) header("Authorization", "Bearer $token") }
            .post(body.toRequestBody(JSON_TYPE))
            .build()
        return executeJson(req)
    }

    private fun executeJson(request: Request): JSONObject {
        httpClient.newCall(request).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            val parsed = try {
                if (raw.isNotBlank()) JSONObject(raw) else JSONObject()
            } catch (_: Exception) {
                JSONObject()
            }
            if (res.code == 401) {
                throw UnauthorizedException(parsed.optString("detail", "Session expired or unauthorized."))
            }
            if (!res.isSuccessful) {
                throw IOException(parsed.optString("detail", "Server returned HTTP ${res.code}"))
            }
            return parsed
        }
    }
}
