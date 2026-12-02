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
private val IN_APP = stringPreferencesKey("in_app")

private fun String?.inAppState() = this?.let { Json.decodeFromString<InAppReminderState>(it) } ?: InAppReminderState()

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

    val inAppSettings = data.data.map { it[IN_APP].inAppState().settings }

    suspend fun updateInApp(update: (InAppReminderSettings, ReminderSettings) -> InAppReminderSettings) {
        data.edit { prefs ->
            val state = prefs[IN_APP].inAppState()
            val notification = prefs[STATE]?.let { Json.decodeFromString<ReminderState>(it).settings } ?: ReminderSettings()
            prefs[IN_APP] = Json.encodeToString(state.copy(settings = update(state.settings, notification)))
        }
    }

    suspend fun claimInApp(cache: com.example.homeworkreminder.data.HomeworkCache, owner: String, clock: Clock,
        eligible: () -> Boolean): List<com.example.homeworkreminder.data.HomeworkCache.Entry> {
        var batch = emptyList<com.example.homeworkreminder.data.HomeworkCache.Entry>()
        data.edit { prefs ->
            if (!eligible()) return@edit
            val state = prefs[IN_APP].inAppState()
            val notification = prefs[STATE]?.let { Json.decodeFromString<ReminderState>(it).settings } ?: ReminderSettings()
            batch = state.candidates(cache, owner, notification, clock.nowMillis())
            if (batch.isNotEmpty()) prefs[IN_APP] = Json.encodeToString(state.mark(owner, batch))
        }
        return batch
    }

    suspend fun read() = states.first()
    suspend fun save(state: ReminderState) { data.edit { it[STATE] = Json.encodeToString(state) } }
}
