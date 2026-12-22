package app.essen.platform

import app.essen.core.compress.Preset
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class ThemeMode(val label: String) { SYSTEM("Match system"), LIGHT("Light"), DARK("Dark") }

@Serializable
enum class OutputMode(val label: String) { NEXT_TO_ORIGINAL("Next to the original"), FOLDER("In a folder I choose") }

@Serializable
data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val outputMode: OutputMode = OutputMode.NEXT_TO_ORIGINAL,
    val outputFolder: String? = null,
    val suffix: String = "-essen",
    val customPresets: List<Preset> = emptyList(),
    val lastPresetId: String = "smart",
    val keepOrientation: Boolean = true,
    val keepColorProfile: Boolean = true,
) {
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun decode(s: String?): AppSettings = s?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: AppSettings()
    }
}

/** "photo.jpg" + "-essen" + "webp" → "photo-essen.webp". */
fun outputName(original: String, suffix: String, ext: String?): String {
    val dot = original.lastIndexOf('.')
    val base = if (dot > 0) original.substring(0, dot) else original
    val e = ext ?: if (dot > 0) original.substring(dot + 1) else ""
    return if (e.isEmpty()) base + suffix else "$base$suffix.$e"
}

fun mimeFor(ext: String): String = when (ext.lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; "avif" -> "image/avif"
    "heic", "heif" -> "image/heic"; "gif" -> "image/gif"; "mp4" -> "video/mp4"; "mov" -> "video/quicktime"; "m4a" -> "audio/mp4"
    else -> "application/octet-stream"
}
