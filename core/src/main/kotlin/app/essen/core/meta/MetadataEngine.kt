package app.essen.core.meta

import app.essen.core.io.ByteSource
import app.essen.core.io.FormatException
import app.essen.core.io.ascii
import app.essen.core.io.readUpTo
import app.essen.core.io.u8
import java.io.OutputStream

/** One entry point for reading, cleaning and editing metadata in every supported format. */
object MetadataEngine {
    private const val IMAGE_LIMIT = 400L shl 20

    fun detect(head: ByteArray): MediaFormat {
        if (head.size >= 3 && head.u8(0) == 0xFF && head.u8(1) == 0xD8 && head.u8(2) == 0xFF) return MediaFormat.JPEG
        if (head.size >= 8 && head.copyOfRange(0, 8).contentEquals(Png.SIG)) return MediaFormat.PNG
        if (head.size >= 12 && head.ascii(0, 4) == "RIFF" && head.ascii(8, 4) == "WEBP") return MediaFormat.WEBP
        if (head.size >= 6 && head.ascii(0, 4) == "GIF8") return MediaFormat.GIF
        if (head.size >= 12) {
            val t = head.ascii(4, 4)
            if (t == "ftyp") {
                val brands = (0 until (minOf(head.size, 64) - 8) / 4).map { head.ascii(8 + it * 4, 4) }
                    .filterIndexed { k, _ -> k != 1 } // skip minor version
                return when {
                    brands.any { it in setOf("avif", "avis") } -> MediaFormat.AVIF
                    brands.any { it in setOf("heic", "heix", "hevc", "heim", "heis", "mif1", "msf1", "hevx") } &&
                        brands.first() !in setOf("isom", "mp41", "mp42", "qt  ") -> MediaFormat.HEIF
                    brands.first() == "qt  " -> MediaFormat.MOV
                    brands.first() in setOf("M4A ", "M4B ") -> MediaFormat.M4A
                    else -> MediaFormat.MP4
                }
            }
            if (t in setOf("moov", "mdat", "wide", "free", "skip", "pnot")) return MediaFormat.MOV
        }
        return MediaFormat.UNKNOWN
    }

    fun detect(src: ByteSource): MediaFormat = detect(src.open().use { it.readUpTo(64) })

    fun supportsEdits(f: MediaFormat) = f in setOf(MediaFormat.JPEG, MediaFormat.PNG, MediaFormat.WEBP, MediaFormat.MP4, MediaFormat.MOV, MediaFormat.M4A)

    fun supportsMetadata(f: MediaFormat) = f != MediaFormat.UNKNOWN && f != MediaFormat.GIF

    private fun bytes(src: ByteSource): ByteArray {
        if (src.size > IMAGE_LIMIT) throw FormatException("Image too large (${src.size shr 20} MB)")
        return src.readAll()
    }

    fun inspect(src: ByteSource): MetaReport {
        val f = detect(src)
        val blocks = when (f) {
            MediaFormat.JPEG -> Jpeg.inspect(bytes(src))
            MediaFormat.PNG -> Png.inspect(bytes(src))
            MediaFormat.WEBP -> Webp.inspect(bytes(src))
            MediaFormat.HEIF, MediaFormat.AVIF -> Heif.inspect(bytes(src))
            MediaFormat.MP4, MediaFormat.MOV, MediaFormat.M4A -> Mp4.inspect(src)
            MediaFormat.GIF -> emptyList()
            MediaFormat.UNKNOWN -> throw FormatException("This file type is not supported")
        }
        val notes = mutableListOf<String>()
        if (f == MediaFormat.GIF) notes += "GIF metadata is not read yet. Compressing to another format removes it."
        val report = MetaReport(f, src.size, blocks.sortedWith(compareBy({ it.keepByDefault }, { it.category.ordinal })), notes)
        if (report.aiMarkers.isNotEmpty()) notes += "Removing AI labels does not remove invisible watermarks (such as Google SynthID) that are part of the pixels themselves."
        if (f == MediaFormat.HEIF || f == MediaFormat.AVIF) notes += "HEIC/AVIF: metadata is wiped in place. To add new metadata, convert to JPEG first."
        return report
    }

    /** Writes a copy of [src] to [out] with [plan] removed and [edits] written. The source is never changed. */
    fun apply(src: ByteSource, out: OutputStream, plan: CleanPlan, edits: Map<EditKey, String> = emptyMap()): CleanResult {
        val clean = edits.mapNotNull { (k, v) -> normaliseEdit(k, v)?.let { k to it } }.toMap()
        return when (detect(src)) {
            MediaFormat.JPEG -> Jpeg.apply(bytes(src), plan, clean, out)
            MediaFormat.PNG -> Png.apply(bytes(src), plan, clean, out)
            MediaFormat.WEBP -> Webp.apply(bytes(src), plan, clean, out)
            MediaFormat.HEIF, MediaFormat.AVIF -> Heif.apply(bytes(src), plan, clean, out)
            MediaFormat.MP4, MediaFormat.MOV, MediaFormat.M4A -> Mp4.apply(src, plan, clean, out)
            else -> throw FormatException("This file type is not supported")
        }
    }

    /** EXIF orientation (1-8) of an image file, for re-encoders that ignore it. */
    fun orientation(bytes: ByteArray): Int? = when (detect(bytes.copyOf(minOf(64, bytes.size)))) {
        MediaFormat.JPEG -> Jpeg.orientation(bytes)
        MediaFormat.PNG -> Png.orientation(bytes)
        MediaFormat.WEBP -> Webp.orientation(bytes)
        else -> null
    }

    fun iccProfile(bytes: ByteArray): ByteArray? =
        if (detect(bytes.copyOf(minOf(64, bytes.size))) == MediaFormat.JPEG) Jpeg.iccProfile(bytes) else null

    fun insertIcc(jpeg: ByteArray, icc: ByteArray): ByteArray = Jpeg.insertIcc(jpeg, icc)

    /**
     * Copies EXIF and XMP from [original] (any supported image) into a re-encoded [jpeg]. The orientation is reset
     * to normal because the new pixels are already upright, and the old preview thumbnail is dropped.
     */
    fun carryMetadata(original: ByteArray, jpeg: ByteArray): ByteArray {
        val (tiff, xmp) = when (detect(original.copyOf(minOf(64, original.size)))) {
            MediaFormat.JPEG -> Jpeg.exifAndXmp(original)
            MediaFormat.PNG -> Png.exifAndXmp(original)
            MediaFormat.WEBP -> Webp.exifAndXmp(original)
            MediaFormat.HEIF, MediaFormat.AVIF -> Heif.exifAndXmp(original)
            else -> null to null
        }
        val exif = tiff?.let { t ->
            runCatching {
                val d = ExifData.parse(t)
                d.putShort(Ifd.IFD0, 0x0112, 1)
                d.thumbnail = null
                d.dirs.getValue(Ifd.IFD1).clear()
                d.build()
            }.getOrNull()
        }
        if (exif == null && xmp == null) return jpeg
        return Jpeg.insertMeta(jpeg, exif, xmp)
    }
}
