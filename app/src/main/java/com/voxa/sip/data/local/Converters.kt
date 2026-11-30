package com.voxa.sip.data.local

import androidx.room.TypeConverter
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

class Converters {
    @TypeConverter
    fun fromStringList(value: List<String>?): String {
        return Gson().toJson(value ?: emptyList<String>())
    }

    /**
     * Never throws and never returns null: a single unreadable row used to crash the
     * whole contacts query (`JsonSyntaxException`, or Room's own
     * "Expected NON-NULL ... but it was NULL" check) whenever the user opened Contacts.
     * Rows written by older builds stored one raw number instead of a JSON array, so a
     * value that is not JSON is kept as that single number.
     */
    @TypeConverter
    fun toStringList(value: String?): List<String> {
        val raw = value?.trim()
        if (raw.isNullOrEmpty()) return emptyList()
        val parsed = runCatching {
            Gson().fromJson<List<String>>(raw, object : TypeToken<List<String>>() {}.type)
        }.getOrNull()
        if (parsed != null) return parsed.filterNotNull()
        if (raw == "null" || raw.startsWith("[") || raw.startsWith("{")) return emptyList()
        return listOf(raw)
    }
}
