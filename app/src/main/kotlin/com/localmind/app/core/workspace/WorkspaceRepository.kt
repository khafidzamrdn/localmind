package com.localmind.app.core.workspace

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

interface WorkspaceRepository {
    val grant: Flow<WorkspaceGrant?>
    suspend fun current(): WorkspaceGrant?
    suspend fun setGrant(treeUri: String, displayName: String)
    suspend fun setFileToolsEnabled(enabled: Boolean)
    suspend fun clear()
}

private val Context.workspaceDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "localmind_workspace",
)

class WorkspaceRepositoryImpl(
    private val context: Context,
) : WorkspaceRepository {

    override val grant: Flow<WorkspaceGrant?> = context.workspaceDataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { prefs ->
            val uri = prefs[KEY_TREE_URI]?.takeIf { it.isNotBlank() } ?: return@map null
            val name = prefs[KEY_DISPLAY_NAME]?.takeIf { it.isNotBlank() } ?: "Workspace"
            val grantedAt = prefs[KEY_GRANTED_AT] ?: 0L
            val toolsEnabled = prefs[KEY_FILE_TOOLS_ENABLED] ?: true
            WorkspaceGrant(
                treeUri = uri,
                displayName = name,
                grantedAt = grantedAt,
                fileToolsEnabled = toolsEnabled,
            )
        }

    override suspend fun current(): WorkspaceGrant? = grant.first()

    override suspend fun setGrant(treeUri: String, displayName: String) {
        context.workspaceDataStore.edit { prefs ->
            prefs[KEY_TREE_URI] = treeUri
            prefs[KEY_DISPLAY_NAME] = displayName.ifBlank { "Workspace" }
            prefs[KEY_GRANTED_AT] = System.currentTimeMillis()
            if (prefs[KEY_FILE_TOOLS_ENABLED] == null) {
                prefs[KEY_FILE_TOOLS_ENABLED] = true
            }
        }
    }

    override suspend fun setFileToolsEnabled(enabled: Boolean) {
        context.workspaceDataStore.edit { prefs ->
            prefs[KEY_FILE_TOOLS_ENABLED] = enabled
        }
    }

    override suspend fun clear() {
        context.workspaceDataStore.edit { prefs ->
            prefs.remove(KEY_TREE_URI)
            prefs.remove(KEY_DISPLAY_NAME)
            prefs.remove(KEY_GRANTED_AT)
        }
    }

    private companion object {
        val KEY_TREE_URI = stringPreferencesKey("tree_uri")
        val KEY_DISPLAY_NAME = stringPreferencesKey("display_name")
        val KEY_GRANTED_AT = longPreferencesKey("granted_at")
        val KEY_FILE_TOOLS_ENABLED = booleanPreferencesKey("file_tools_enabled")
    }
}
