package app.essen.core.meta

import kotlinx.serialization.Serializable

/** What kind of personal or revealing information a piece of metadata carries. */
enum class Category(val label: String, val risk: Risk) {
    LOCATION("Location", Risk.HIGH),
    AI("AI / content credentials", Risk.HIGH),
    DEVICE("Device & serial numbers", Risk.MEDIUM),
    PERSON("Names & ownership", Risk.MEDIUM),
    TIME("Dates & times", Risk.MEDIUM),
    THUMBNAIL("Hidden preview images", Risk.MEDIUM),
    CONTENT("Title, description, keywords", Risk.LOW),
    SOFTWARE("Editing software", Risk.LOW),
    CAMERA("Camera settings", Risk.LOW),
    COLOR("Color profile", Risk.INFO),
    TECHNICAL("Technical", Risk.INFO),
}

enum class Risk { HIGH, MEDIUM, LOW, INFO }

enum class MediaFormat(val label: String, val isVideo: Boolean = false) {
    JPEG("JPEG"), PNG("PNG"), WEBP("WebP"), HEIF("HEIC/HEIF"), AVIF("AVIF"), GIF("GIF"),
    MP4("MP4", true), MOV("MOV", true), M4A("M4A audio"), UNKNOWN("Unknown");

    val isImage: Boolean get() = this in listOf(JPEG, PNG, WEBP, HEIF, AVIF, GIF)
}

/** One readable value, e.g. "GPS latitude = 9.9312". */
data class MetaField(
    val id: String,
    val label: String,
    val value: String,
    val category: Category,
    /** False when the field can only go together with its whole block. */
    val removable: Boolean = true,
)

/** A unit inside the file that can be removed on its own: an EXIF block, an XMP packet, a PNG text chunk, an MP4 box... */
data class MetaBlock(
    val id: String,
    val title: String,
    val category: Category,
    val sizeBytes: Long,
    val fields: List<MetaField> = emptyList(),
    /** True when single fields of this block can be removed without removing the whole block. */
    val fieldLevel: Boolean = false,
    /** Blocks that keep the picture looking right; kept by default even in complete removal. */
    val keepByDefault: Boolean = false,
    val note: String? = null,
) {
    /** The most serious category found in this block, counting its fields. */
    val categories: Set<Category> get() = (fields.map { it.category } + category).toSet()
}

data class MetaReport(
    val format: MediaFormat,
    val fileSize: Long,
    val blocks: List<MetaBlock>,
    val notes: List<String> = emptyList(),
) {
    val categories: Set<Category> get() = blocks.flatMap { it.categories }.toSet()
    val removableBytes: Long get() = blocks.filterNot { it.keepByDefault }.sumOf { it.sizeBytes }
    val aiMarkers: List<MetaField>
        get() = blocks.flatMap { b -> b.fields.filter { it.category == Category.AI } } +
            blocks.filter { it.category == Category.AI && it.fields.none { f -> f.category == Category.AI } }
                .map { MetaField(it.id, it.title, it.note ?: "Present", Category.AI) }
    val isClean: Boolean get() = blocks.all { it.keepByDefault }
}

/** What to take out. Complete removal = every block except the kept ones. */
@Serializable
data class CleanPlan(
    val complete: Boolean = true,
    val removeBlocks: Set<String> = emptySet(),
    val removeFields: Set<String> = emptySet(),
    /** Keeps the EXIF orientation so the picture is not shown sideways. */
    val keepOrientation: Boolean = true,
    /** Keeps the ICC color profile so colors stay the same. */
    val keepColorProfile: Boolean = true,
) {
    companion object {
        val COMPLETE = CleanPlan()
        val NOTHING = CleanPlan(complete = false)
    }
    fun removesBlock(b: MetaBlock): Boolean = if (complete) !b.keepByDefault || isUnkept(b) else b.id in removeBlocks
    private fun isUnkept(b: MetaBlock) =
        (b.category == Category.COLOR && !keepColorProfile) || (b.id == "exif" && !keepOrientation)
}

/** Fields that can be written into a file. */
@Serializable
enum class EditKey(val label: String, val hint: String) {
    TITLE("Title", "Holiday in Munnar"),
    DESCRIPTION("Description", "What is in the picture or video"),
    AUTHOR("Author", "Your name"),
    COPYRIGHT("Copyright", "© 2026 Your name"),
    KEYWORDS("Keywords", "beach, sunset, family"),
    DATE_TAKEN("Date taken", "2026-12-22 18:30:00"),
    LOCATION("Location (lat, lon)", "9.9312, 76.2673"),
    SOFTWARE("Software", "ESSEN"),
    RATING("Rating (0-5)", "5"),
}

class EditException(message: String) : Exception(message)

/** Checks and normalises an edit value; returns null for empty. */
fun normaliseEdit(key: EditKey, raw: String): String? {
    val v = raw.trim()
    if (v.isEmpty()) return null
    return when (key) {
        EditKey.DATE_TAKEN -> {
            val m = Regex("""^(\d{4})[-:/](\d{2})[-:/](\d{2})(?:[ T](\d{2}):(\d{2})(?::(\d{2}))?)?$""").matchEntire(v)
                ?: throw EditException("Date taken: use YYYY-MM-DD HH:MM:SS")
            val (y, mo, d, h, mi, s) = m.destructured
            "$y-$mo-$d ${h.ifEmpty { "00" }}:${mi.ifEmpty { "00" }}:${s.ifEmpty { "00" }}"
        }
        EditKey.LOCATION -> {
            val p = v.split(',', ' ').filter { it.isNotBlank() }.mapNotNull { it.toDoubleOrNull() }
            if (p.size != 2 || p[0] !in -90.0..90.0 || p[1] !in -180.0..180.0)
                throw EditException("Location: use latitude, longitude, e.g. 9.9312, 76.2673")
            "${p[0]},${p[1]}"
        }
        EditKey.RATING -> v.toIntOrNull()?.takeIf { it in 0..5 }?.toString()
            ?: throw EditException("Rating: a number from 0 to 5")
        else -> v
    }
}

data class CleanResult(val removedBlocks: Int, val bytesRemoved: Long, val notes: List<String> = emptyList())
