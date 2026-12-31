package applet

import android.content.SharedPreferences

// A value of another type than expected makes the platform's own readers throw, and one such entry would then keep a
// whole page from opening. Here it counts as absent, and it stays stored until something is written in its place.

private inline fun <T> readable(read: () -> T): T? = try { read() } catch (_: ClassCastException) { null }

internal fun SharedPreferences.text(key: String): String? = readable { getString(key, null) }
internal fun SharedPreferences.flag(key: String, usual: Boolean = false) = readable { getBoolean(key, usual) } ?: usual
internal fun SharedPreferences.amount(key: String, usual: Int) = readable { getInt(key, usual) } ?: usual
internal fun SharedPreferences.moment(key: String) = readable { getLong(key, 0) } ?: 0
internal fun SharedPreferences.names(key: String): Set<String> = readable { getStringSet(key, null)?.toSet() }.orEmpty()

/** Writes [value] with its own type. Null removes it. */
@Suppress("UNCHECKED_CAST")
internal fun SharedPreferences.Editor.set(key: String, value: Any?) = when (value) {
    null -> remove(key)
    is String -> putString(key, value)
    is Boolean -> putBoolean(key, value)
    is Int -> putInt(key, value)
    is Long -> putLong(key, value)
    is Float -> putFloat(key, value)
    else -> putStringSet(key, value as Set<String>)
}
