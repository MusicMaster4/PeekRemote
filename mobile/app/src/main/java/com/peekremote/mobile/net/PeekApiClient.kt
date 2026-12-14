package com.peekremote.mobile.net

import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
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

    fun userAgent(): String = "PeekRemoteAndroid/${com.peekremote.mobile.BuildConfig.APP_VERSION_NAME} (Android ${Build.VERSION.RELEASE}; ${Build.MODEL})"

    /**
     * Parses a QR code emitted by Peek Remote Desktop:
     *   https://my-pc.tail1234.ts.net/peekremote/api/qr-login?t=<token>
     * or a direct host URL:
     *   https://my-pc.tail1234.ts.net/peekremote
     */
    fun parseQrContent(raw: String): ParsedQr? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val normalized = if (!trimmed.contains("://")) "https://$trimmed" else trimmed
        val uri = try {
            Uri.parse(normalized)
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http" && scheme != "peekremote") return null
        val host = uri.host ?: return null
        val realScheme = if (scheme == "peekremote") "https" else scheme
        val portSuffix = if (uri.port != -1) ":${uri.port}" else ""
        val path = uri.encodedPath ?: ""
        val qrLoginIdx = path.indexOf("/api/qr-login")
        val basePath = if (qrLoginIdx >= 0) {
            path.substring(0, qrLoginIdx).trimEnd('/')
        } else {
            path.trimEnd('/')
        }
        val token = uri.getQueryParameter("t")?.takeIf { it.isNotBlank() }
        return ParsedQr(
            baseUrl = "$realScheme://$host$portSuffix$basePath",
            qrToken = token,
        )
    }

    fun normalizeManualBaseUrl(input: String): String {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        val withScheme = if (!trimmed.contains("://")) "https://$trimmed" else trimmed
        val uri = Uri.parse(withScheme)
        val path = uri.encodedPath?.trimEnd('/') ?: ""
        // Default Peek Remote Tailscale Serve mount path if user typed bare hostname
        val finalPath = if (path.isBlank()) "/peekremote" else path
        val portSuffix = if (uri.port != -1) ":${uri.port}" else ""
        return "${uri.scheme ?: "https"}://${uri.host ?: ""}$portSuffix$finalPath"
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
        return PairResult(
            baseUrl = baseUrl.trimEnd('/'),
            deviceToken = json.optString("device_token", fallbackToken).ifBlank { fallbackToken },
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
