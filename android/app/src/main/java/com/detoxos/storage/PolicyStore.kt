package com.detoxos.storage

import android.content.Context
import android.content.SharedPreferences
import com.detoxos.model.DetoxPolicy
import org.json.JSONArray
import org.json.JSONObject

class PolicyStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getPolicy(): DetoxPolicy {
        val raw = prefs.getString(KEY_POLICY_JSON, null) ?: return DetoxPolicy.defaultPolicy()
        return runCatching { DetoxPolicy.fromJsonString(raw) }
            .getOrElse { DetoxPolicy.defaultPolicy() }
    }

    fun savePolicy(policy: DetoxPolicy) {
        prefs.edit().putString(KEY_POLICY_JSON, policy.toJsonString(0)).apply()
    }

    fun hasSavedPolicy(): Boolean = prefs.contains(KEY_POLICY_JSON)

    fun isLocked(): Boolean = prefs.getBoolean(KEY_IS_LOCKED, false)

    fun setLocked(locked: Boolean) {
        prefs.edit().putBoolean(KEY_IS_LOCKED, locked).apply()
    }

    fun getMaintenanceUntilMs(): Long = prefs.getLong(KEY_MAINTENANCE_UNTIL_MS, 0L)

    fun setMaintenanceUntilMs(epochMs: Long) {
        prefs.edit().putLong(KEY_MAINTENANCE_UNTIL_MS, epochMs).apply()
    }

    fun getAdminTokenHash(): String? = prefs.getString(KEY_ADMIN_TOKEN_HASH, null)

    fun setAdminTokenHash(hashHex: String?) {
        prefs.edit().putString(KEY_ADMIN_TOKEN_HASH, hashHex?.trim()?.lowercase()).apply()
    }

    fun getHiddenPackages(): Set<String> {
        val raw = prefs.getString(KEY_HIDDEN_PACKAGES, null) ?: return emptySet()
        return runCatching {
            val arr = JSONArray(raw)
            buildSet {
                for (i in 0 until arr.length()) {
                    val pkg = arr.optString(i, "").trim()
                    if (pkg.isNotEmpty()) add(pkg)
                }
            }
        }.getOrElse { emptySet() }
    }

    fun setHiddenPackages(packages: Set<String>) {
        val arr = JSONArray()
        packages.sorted().forEach { arr.put(it) }
        prefs.edit().putString(KEY_HIDDEN_PACKAGES, arr.toString()).apply()
    }

    fun getLastActivatedMap(): Map<String, Long> {
        val raw = prefs.getString(KEY_LAST_ACTIVATED_MS, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val ts = obj.optLong(key, 0L)
                    if (key.isNotBlank() && ts > 0L) {
                        put(key, ts)
                    }
                }
            }
        }.getOrElse { emptyMap() }
    }

    fun recordActivated(key: String, timestampMs: Long = System.currentTimeMillis()) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        val updated = getLastActivatedMap().toMutableMap()
        val currentMax = updated.values.maxOrNull() ?: 0L
        updated[trimmed] = maxOf(timestampMs, currentMax + 1L)
        val obj = JSONObject()
        updated.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(KEY_LAST_ACTIVATED_MS, obj.toString()).apply()
    }

    fun clearAllOnUnprovision() {
        prefs.edit()
            .remove(KEY_IS_LOCKED)
            .remove(KEY_MAINTENANCE_UNTIL_MS)
            .remove(KEY_HIDDEN_PACKAGES)
            .remove(KEY_ADMIN_TOKEN_HASH)
            .remove(KEY_LAST_ACTIVATED_MS)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "detox_policy_prefs"
        private const val KEY_POLICY_JSON = "policy_json"
        private const val KEY_IS_LOCKED = "is_locked"
        private const val KEY_MAINTENANCE_UNTIL_MS = "maintenance_until_ms"
        private const val KEY_ADMIN_TOKEN_HASH = "admin_token_hash"
        private const val KEY_HIDDEN_PACKAGES = "hidden_packages"
        private const val KEY_LAST_ACTIVATED_MS = "last_activated_ms"
    }
}
