/*
 * Header Doc:
 * - Purpose: Defines the PopupFolder model and resilient JSON map serialization/deserialization for Niagara-style app popup folders.
 * - Used by: LauncherPrefs, HomeActivity, HomeAdapter, PopupFolderTest.
 * - Dependencies: org.json.JSONArray, org.json.JSONObject.
 * - Public entries: PopupFolder, PopupFolder.Companion (encodeMap, decodeMap).
 * - Side effects: Pure in-memory data normalization and JSON encoding/decoding with no I/O.
 */
package com.gomzen.launcher.model

import org.json.JSONArray
import org.json.JSONObject

data class PopupFolder(
    val ownerKey: String,
    val appKeys: List<String>,
) {
    companion object {
        internal fun sanitizeAppKeys(ownerKey: String, appKeys: List<String>): List<String> {
            val owner = ownerKey.trim()
            if (owner.isEmpty()) return emptyList()
            val deduped = LinkedHashSet<String>(appKeys.size)
            for (rawKey in appKeys) {
                val trimmed = rawKey.trim()
                if (trimmed.isNotEmpty() && trimmed != owner) {
                    deduped.add(trimmed)
                }
            }
            return deduped.toList()
        }

        fun encodeMap(map: Map<String, List<String>>): String {
            val normalized = LinkedHashMap<String, LinkedHashSet<String>>(map.size)
            for ((rawOwner, rawKeys) in map) {
                val owner = rawOwner.trim()
                if (owner.isEmpty()) continue
                val cleaned = sanitizeAppKeys(owner, rawKeys)
                if (cleaned.isEmpty()) continue
                normalized.getOrPut(owner) { LinkedHashSet() }.addAll(cleaned)
            }
            val obj = JSONObject()
            for ((owner, keys) in normalized) {
                val arr = JSONArray()
                for (key in keys) {
                    arr.put(key)
                }
                obj.put(owner, arr)
            }
            return obj.toString()
        }

        fun decodeMap(raw: String?): Map<String, List<String>> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val obj = JSONObject(raw)
                val normalized = LinkedHashMap<String, LinkedHashSet<String>>(obj.length())
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val rawOwner = keys.next()
                    val owner = rawOwner.trim()
                    if (owner.isEmpty()) continue
                    val arr = obj.optJSONArray(rawOwner) ?: continue
                    val rawList = ArrayList<String>(arr.length())
                    for (idx in 0 until arr.length()) {
                        if (arr.isNull(idx)) continue
                        val value = arr.opt(idx) as? String ?: continue
                        rawList.add(value)
                    }
                    val cleaned = sanitizeAppKeys(owner, rawList)
                    if (cleaned.isNotEmpty()) {
                        normalized.getOrPut(owner) { LinkedHashSet() }.addAll(cleaned)
                    }
                }
                val result = LinkedHashMap<String, List<String>>(normalized.size)
                for ((owner, keySet) in normalized) {
                    result[owner] = keySet.toList()
                }
                result
            }.getOrDefault(emptyMap())
        }
    }
}
