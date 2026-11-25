package com.example.homeworkreminder.reminder

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.reminderData by preferencesDataStore(name = "deadline_reminders")
private val STATE = stringPreferencesKey("state")

@Serializable
internal data class ReminderState(
    val settings: ReminderSettings = ReminderSettings(),
    val slots: List<ReminderSlot> = emptyList(),
    val accountMarker: String? = null,
    val testDeadline: Long = 0,
    val legacyAlarmsCleared: Boolean = false,
    val pendingCancellation: List<ReminderSlot> = emptyList(),
)

internal class ReminderStore(context: Context) {
    private val data = context.applicationContext.reminderData
    val states = data.data.map { preferences ->
        preferences[STATE]?.let { runCatching { Json.decodeFromString<ReminderState>(it) }.getOrNull() }
            ?: ReminderState()
    }

    suspend fun read() = states.first()
    suspend fun save(state: ReminderState) { data.edit { it[STATE] = Json.encodeToString(state) } }
}
