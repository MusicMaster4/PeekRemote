package com.peekremote.mobile.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SavedHost(
    val id: String,
    val name: String,
    val baseUrl: String,
    val deviceToken: String,
    val deviceId: String,
    val hostOs: String = "windows",
    val isOwner: Boolean = true,
    val lastConnectedMs: Long = System.currentTimeMillis(),
)

data class LivePreferences(
    val resolution: String = "auto",
    val fps: Int = 24,
    val directTap: Boolean = false,
    val autoCheckUpdates: Boolean = true,
)

class HostStore(context: Context) {
    private val prefs = context.getSharedPreferences("peek_remote_store", Context.MODE_PRIVATE)

    fun listHosts(): List<SavedHost> {
        val raw = prefs.getString(KEY_HOSTS, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val baseUrl = o.optString("baseUrl", "").trim()
                    val token = o.optString("deviceToken", "").trim()
                    if (baseUrl.isBlank() || token.isBlank()) continue
                    add(
                        SavedHost(
                            id = o.optString("id", baseUrl),
                            name = o.optString("name", "Computer"),
                            baseUrl = baseUrl,
                            deviceToken = token,
                            deviceId = o.optString("deviceId", ""),
                            hostOs = o.optString("hostOs", "windows"),
                            isOwner = o.optBoolean("isOwner", true),
                            lastConnectedMs = o.optLong("lastConnectedMs", 0L),
                        )
                    )
                }
            }.sortedByDescending { it.lastConnectedMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun activeHost(): SavedHost? {
        val hosts = listHosts()
        if (hosts.isEmpty()) return null
        val activeId = prefs.getString(KEY_ACTIVE_HOST_ID, null)
        return hosts.firstOrNull { it.id == activeId } ?: hosts.first()
    }

    fun saveHost(host: SavedHost, makeActive: Boolean = true) {
        val current = listHosts().filterNot {
            it.id == host.id || it.baseUrl.equals(host.baseUrl, ignoreCase = true)
        }
        val updated = listOf(host.copy(lastConnectedMs = System.currentTimeMillis())) + current
        writeHosts(updated)
        if (makeActive) {
            prefs.edit().putString(KEY_ACTIVE_HOST_ID, host.id).apply()
        }
    }

    fun setActiveHost(id: String) {
        prefs.edit().putString(KEY_ACTIVE_HOST_ID, id).apply()
    }

    fun removeHost(id: String) {
        val remaining = listHosts().filterNot { it.id == id }
        writeHosts(remaining)
        if (prefs.getString(KEY_ACTIVE_HOST_ID, null) == id) {
            prefs.edit().putString(KEY_ACTIVE_HOST_ID, remaining.firstOrNull()?.id).apply()
        }
    }

    fun loadPrefs(): LivePreferences {
        val res = prefs.getString(KEY_RES, "auto") ?: "auto"
        val fps = prefs.getInt(KEY_FPS, 24).let { if (it in listOf(10, 24, 30)) it else 24 }
        return LivePreferences(
            resolution = if (res in listOf("auto", "480", "720", "1080")) res else "auto",
            fps = fps,
            directTap = prefs.getBoolean(KEY_DIRECT_TAP, false),
            autoCheckUpdates = prefs.getBoolean(KEY_AUTO_UPDATES, true),
        )
    }

    fun savePrefs(livePrefs: LivePreferences) {
        prefs.edit()
            .putString(KEY_RES, livePrefs.resolution)
            .putInt(KEY_FPS, livePrefs.fps)
            .putBoolean(KEY_DIRECT_TAP, livePrefs.directTap)
            .putBoolean(KEY_AUTO_UPDATES, livePrefs.autoCheckUpdates)
            .apply()
    }

    private fun writeHosts(hosts: List<SavedHost>) {
        val arr = JSONArray()
        hosts.forEach { h ->
            arr.put(
                JSONObject().apply {
                    put("id", h.id)
                    put("name", h.name)
                    put("baseUrl", h.baseUrl)
                    put("deviceToken", h.deviceToken)
                    put("deviceId", h.deviceId)
                    put("hostOs", h.hostOs)
                    put("isOwner", h.isOwner)
                    put("lastConnectedMs", h.lastConnectedMs)
                }
            )
        }
        prefs.edit().putString(KEY_HOSTS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_HOSTS = "hosts_v1"
        private const val KEY_ACTIVE_HOST_ID = "active_host_id"
        private const val KEY_RES = "live_resolution"
        private const val KEY_FPS = "live_fps"
        private const val KEY_DIRECT_TAP = "direct_tap"
        private const val KEY_AUTO_UPDATES = "auto_updates"
    }
}
