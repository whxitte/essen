package app.essen.core.meta

import app.essen.core.io.Buf

/** Applies removals and edits to parsed EXIF, shared by every image format that carries EXIF. */
internal object ExifEdits {
    /** Removes fields by the ids [ExifReader.fields] gives them (prefix "exif"). */
    fun removeFields(d: ExifData, ids: Set<String>, prefix: String = "exif") {
        for (id in ids) {
            if (!id.startsWith("$prefix:")) continue
            val rest = id.removePrefix("$prefix:")
            when {
                rest == "thumb" -> { d.thumbnail = null; d.dirs.getValue(Ifd.IFD1).clear() }
                rest == "gps:*" -> d.dirs.getValue(Ifd.GPS).clear()
                else -> {
                    val ifd = Ifd.entries.firstOrNull { rest.startsWith(it.key + ":") } ?: continue
                    val tag = rest.substringAfter(':').toIntOrNull() ?: continue
                    d.remove(ifd, tag)
                    if (ifd == Ifd.GPS && d.dirs.getValue(Ifd.GPS).none { it.tag in setOf(2, 4) }) d.dirs.getValue(Ifd.GPS).clear()
                }
            }
        }
    }

    fun apply(d: ExifData, edits: Map<EditKey, String>) {
        for ((k, v) in edits) when (k) {
            EditKey.TITLE -> d.putBytes(Ifd.IFD0, 0x9C9B, 1, utf16(v))
            EditKey.DESCRIPTION -> d.putAscii(Ifd.IFD0, 0x010E, v)
            EditKey.AUTHOR -> { d.putAscii(Ifd.IFD0, 0x013B, v); d.putBytes(Ifd.IFD0, 0x9C9D, 1, utf16(v)) }
            EditKey.COPYRIGHT -> d.putAscii(Ifd.IFD0, 0x8298, v)
            EditKey.KEYWORDS -> d.putBytes(Ifd.IFD0, 0x9C9E, 1, utf16(v.split(',', ';').joinToString(";") { it.trim() }))
            EditKey.SOFTWARE -> d.putAscii(Ifd.IFD0, 0x0131, v)
            EditKey.RATING -> d.putShort(Ifd.IFD0, 0x4746, v.toInt())
            EditKey.DATE_TAKEN -> {
                val exifDate = v.replace('-', ':')
                d.putAscii(Ifd.EXIF, 0x9003, exifDate)
                d.putAscii(Ifd.EXIF, 0x9004, exifDate)
                d.putAscii(Ifd.IFD0, 0x0132, exifDate)
            }
            EditKey.LOCATION -> {
                val (la, lo) = v.split(',').map { it.toDouble() }
                d.dirs.getValue(Ifd.GPS).clear()
                d.putBytes(Ifd.GPS, 0, 1, byteArrayOf(2, 3, 0, 0))
                d.putAscii(Ifd.GPS, 1, if (la >= 0) "N" else "S")
                d.putRationals(Ifd.GPS, 2, *dms(la))
                d.putAscii(Ifd.GPS, 3, if (lo >= 0) "E" else "W")
                d.putRationals(Ifd.GPS, 4, *dms(lo))
            }
        }
    }

    private fun utf16(s: String) = (s + "\u0000").toByteArray(Charsets.UTF_16LE)

    private fun dms(v: Double): Array<Pair<Long, Long>> {
        val a = Math.abs(v)
        val deg = a.toLong()
        val minF = (a - deg) * 60
        val min = minF.toLong()
        val sec = (minF - min) * 60
        return arrayOf(deg to 1L, min to 1L, Math.round(sec * 10000) to 10000L)
    }

    /**
     * Decides the EXIF bytes to write. Returns the original bytes untouched when nothing changes, so
     * maker notes survive; null means "write no EXIF".
     */
    fun output(original: ByteArray?, removeAll: Boolean, plan: CleanPlan, edits: Map<EditKey, String>, notes: MutableList<String>): ByteArray? {
        val parsed = original?.let { runCatching { ExifData.parse(it) }.getOrNull() }
        val exifEdits = edits
        if (removeAll) {
            val orientation = if (plan.keepOrientation) parsed?.orientation() else null
            if (exifEdits.isEmpty()) return ExifData.orientationOnly(orientation)
            val d = ExifData.empty(parsed?.bigEndian ?: true)
            if (orientation != null && orientation != 1) d.putShort(Ifd.IFD0, 0x0112, orientation)
            apply(d, exifEdits)
            return d.build()
        }
        val fieldIds = plan.removeFields.filter { it.startsWith("exif:") }.toSet()
        if (fieldIds.isEmpty() && exifEdits.isEmpty()) return original
        val d = parsed ?: ExifData.empty()
        if (d.entry(Ifd.EXIF, ExifData.MAKER_NOTE) != null) notes += "Maker notes were removed because the EXIF block was rewritten."
        removeFields(d, fieldIds)
        apply(d, exifEdits)
        return if (d.isEmpty) null else d.build()
    }
}

/** Small builder for byte sequences with a fixed ASCII header. */
internal fun header(s: String) = Buf().ascii(s).toByteArray()
