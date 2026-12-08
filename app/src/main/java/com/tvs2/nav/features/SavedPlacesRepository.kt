package com.tvs2.nav.features

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import com.tvs2.nav.links.LatLngPoint
import com.tvs2.nav.navigation.TurnByTurnTracker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class SavedPlaceType {
    REMINDER,
    FAVORITE,
}

@Immutable
data class SavedPlace(
    val id: String = UUID.randomUUID().toString(),
    val type: SavedPlaceType = SavedPlaceType.REMINDER,
    val title: String,
    val note: String = "",
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int = DEFAULT_REMINDER_RADIUS_METERS,
    val favoriteTag: String = TAG_CUSTOM,
    val isDone: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val doneAtMs: Long? = null,
) {
    /** Message sent to bike cluster and phone notification when proximity triggers. */
    val effectiveReminderMessage: String
        get() = note.trim().ifEmpty { title.trim() }.ifEmpty { "Location Reminder" }

    companion object {
        const val DEFAULT_REMINDER_RADIUS_METERS = 500
        const val TAG_HOME = "HOME"
        const val TAG_WORK = "WORK"
        const val TAG_CUSTOM = "CUSTOM"
    }
}

/**
 * Persistent local repository for 500m location-based reminders (with Pending / Done state)
 * and Favourite saved places (Home, Work, Custom).
 */
class SavedPlacesRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _places = MutableStateFlow(loadPlaces())
    val places: StateFlow<List<SavedPlace>> = _places.asStateFlow()

    fun addOrUpdate(place: SavedPlace): SavedPlace {
        val current = _places.value
        val exists = current.any { it.id == place.id }
        val updated = if (exists) {
            current.map { if (it.id == place.id) place else it }
        } else {
            listOf(place) + current
        }
        persistAndEmit(updated)
        return place
    }

    fun addReminder(
        title: String,
        note: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Int = SavedPlace.DEFAULT_REMINDER_RADIUS_METERS,
    ): SavedPlace = addOrUpdate(
        SavedPlace(
            type = SavedPlaceType.REMINDER,
            title = title.trim().ifEmpty { "Pinned Reminder" },
            note = note.trim(),
            latitude = latitude,
            longitude = longitude,
            radiusMeters = radiusMeters.coerceIn(100, 5000),
            isDone = false,
        ),
    )

    fun addOrReplaceTaggedFavorite(
        title: String,
        latitude: Double,
        longitude: Double,
        favoriteTag: String = SavedPlace.TAG_CUSTOM,
        note: String = "",
    ): SavedPlace {
        val normalizedTag = favoriteTag.uppercase().ifBlank { SavedPlace.TAG_CUSTOM }
        val existingTagged = if (normalizedTag == SavedPlace.TAG_HOME || normalizedTag == SavedPlace.TAG_WORK) {
            _places.value.firstOrNull {
                it.type == SavedPlaceType.FAVORITE && it.favoriteTag.equals(normalizedTag, ignoreCase = true)
            }
        } else {
            null
        }
        val cleanTitle = title.trim().ifEmpty {
            when (normalizedTag) {
                SavedPlace.TAG_HOME -> "Home"
                SavedPlace.TAG_WORK -> "Work"
                else -> "Favourite Place"
            }
        }
        return addOrUpdate(
            SavedPlace(
                id = existingTagged?.id ?: UUID.randomUUID().toString(),
                type = SavedPlaceType.FAVORITE,
                title = cleanTitle,
                note = note.trim(),
                latitude = latitude,
                longitude = longitude,
                favoriteTag = normalizedTag,
                isDone = false,
                createdAtMs = existingTagged?.createdAtMs ?: System.currentTimeMillis(),
            ),
        )
    }

    fun setReminderDone(id: String, done: Boolean) {
        val now = System.currentTimeMillis()
        val updated = _places.value.map { place ->
            if (place.id == id && place.type == SavedPlaceType.REMINDER) {
                place.copy(
                    isDone = done,
                    doneAtMs = if (done) now else null,
                )
            } else {
                place
            }
        }
        persistAndEmit(updated)
    }

    fun deletePlace(id: String) {
        persistAndEmit(_places.value.filterNot { it.id == id })
    }

    fun pendingReminders(): List<SavedPlace> =
        _places.value.filter { it.type == SavedPlaceType.REMINDER && !it.isDone }

    fun findById(id: String): SavedPlace? = _places.value.firstOrNull { it.id == id }

    private fun persistAndEmit(list: List<SavedPlace>) {
        // Keep pending reminders & favourites cleanly ordered: active reminders first, done last.
        val sorted = list.sortedWith(
            compareBy<SavedPlace>(
                { it.type != SavedPlaceType.REMINDER },
                { it.isDone },
                { -it.createdAtMs },
            ),
        )
        _places.value = sorted
        prefs.edit().putString(KEY_PLACES_JSON, encodeJson(sorted)).apply()
    }

    private fun loadPlaces(): List<SavedPlace> {
        val raw = prefs.getString(KEY_PLACES_JSON, null) ?: return emptyList()
        return parseJson(raw)
    }

    companion object {
        private const val PREFS_NAME = "tvs2_saved_places"
        private const val KEY_PLACES_JSON = "saved_places_v1"

        fun encodeJson(list: List<SavedPlace>): String {
            val arr = JSONArray()
            for (item in list) {
                arr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("type", item.type.name)
                        put("title", item.title)
                        put("note", item.note)
                        put("lat", item.latitude)
                        put("lng", item.longitude)
                        put("radius", item.radiusMeters)
                        put("tag", item.favoriteTag)
                        put("done", item.isDone)
                        put("createdAt", item.createdAtMs)
                        if (item.doneAtMs != null) put("doneAt", item.doneAtMs)
                    },
                )
            }
            return arr.toString()
        }

        fun parseJson(raw: String): List<SavedPlace> = runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val title = obj.optString("title").takeIf { it.isNotBlank() } ?: "Saved Place"
                    val type = runCatching {
                        SavedPlaceType.valueOf(obj.optString("type", SavedPlaceType.REMINDER.name))
                    }.getOrDefault(SavedPlaceType.REMINDER)
                    val doneAt = if (obj.has("doneAt") && !obj.isNull("doneAt")) obj.optLong("doneAt") else null
                    add(
                        SavedPlace(
                            id = id,
                            type = type,
                            title = title,
                            note = obj.optString("note", ""),
                            latitude = obj.optDouble("lat", 0.0),
                            longitude = obj.optDouble("lng", 0.0),
                            radiusMeters = obj.optInt("radius", SavedPlace.DEFAULT_REMINDER_RADIUS_METERS)
                                .coerceIn(100, 5000),
                            favoriteTag = obj.optString("tag", SavedPlace.TAG_CUSTOM),
                            isDone = obj.optBoolean("done", false),
                            createdAtMs = obj.optLong("createdAt", System.currentTimeMillis()),
                            doneAtMs = doneAt,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())

        /** Straight-line WGS84 distance in meters, delegating to [TurnByTurnTracker.haversineMeters]. */
        fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
            TurnByTurnTracker.haversineMeters(LatLngPoint(lat1, lon1), LatLngPoint(lat2, lon2))
    }
}
