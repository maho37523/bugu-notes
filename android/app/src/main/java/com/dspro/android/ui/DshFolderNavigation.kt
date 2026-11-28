package com.dspro.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** Per-scope library folder selection and tree expansion, persisted as a single JSON blob. */
internal class DshFolderNavigation {
    var libraryFolderId by mutableStateOf<String?>(null)
    var libraryExpandedFolderIds by mutableStateOf<List<String>>(emptyList())
    var archiveFolderId by mutableStateOf<String?>(null)
    var scopeKey by mutableStateOf("global")
    private var snapshotJson by mutableStateOf("{}")

    fun scopeForProject(projectId: String?) = projectId?.let { "project:$it" } ?: "global"

    fun onProjectScopeChanged(nextProjectId: String?) {
        val nextScope = scopeForProject(nextProjectId)
        if (nextScope == scopeKey) return
        val saved = runCatching { JSONObject(snapshotJson) }.getOrDefault(JSONObject())
        saved.put(
            scopeKey,
            JSONObject()
                .put("selected", libraryFolderId ?: JSONObject.NULL)
                .put("expanded", JSONArray(libraryExpandedFolderIds)),
        )
        val restored = saved.optJSONObject(nextScope) ?: JSONObject()
        val selected = restored.opt("selected")?.takeUnless { it == JSONObject.NULL }?.toString()
        val expanded = restored.optJSONArray("expanded")?.let { rows ->
            (0 until rows.length()).map { rows.getString(it) }
        }.orEmpty()
        snapshotJson = saved.toString()
        libraryFolderId = selected
        libraryExpandedFolderIds = expanded
        scopeKey = nextScope
    }

    fun writeFolderForScope(projectId: String?, folderId: String?) {
        val key = scopeForProject(projectId)
        if (scopeKey == key) {
            libraryFolderId = folderId
        } else {
            val saved = JSONObject(snapshotJson)
            val target = saved.optJSONObject(key) ?: JSONObject()
            target.put("selected", folderId ?: JSONObject.NULL)
            saved.put(key, target)
            snapshotJson = saved.toString()
        }
    }

    fun readFolderForScope(projectId: String?): String? {
        val key = scopeForProject(projectId)
        if (scopeKey == key) return libraryFolderId
        return runCatching {
            JSONObject(snapshotJson).optJSONObject(key)?.opt("selected")?.takeUnless { it == JSONObject.NULL }?.toString()
        }.getOrNull()
    }

    fun exportJson(): String = snapshotJson
    fun importJson(json: String) {
        snapshotJson = json
    }
}