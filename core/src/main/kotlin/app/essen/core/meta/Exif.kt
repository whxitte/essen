package app.essen.core.meta

import app.essen.core.io.Buf
import app.essen.core.io.FormatException
import app.essen.core.io.u16be
import app.essen.core.io.u16le
import app.essen.core.io.u32be
import app.essen.core.io.u32le
import app.essen.core.io.u8
import java.util.Locale

/** Which directory of a TIFF/EXIF structure an entry lives in. */
enum class Ifd(val key: String, val label: String) {
    IFD0("ifd0", "Image"), EXIF("exif", "Photo"), GPS("gps", "GPS"), INTEROP("interop", "Interop"), IFD1("ifd1", "Thumbnail")
}

/** One EXIF entry. [raw] holds the value bytes in the file's own byte order. */
class ExifEntry(val tag: Int, val type: Int, val count: Long, val raw: ByteArray)

/**
 * A parsed EXIF (TIFF) structure: the four directories plus the embedded thumbnail.
 * Entries that point to other directories are not kept here; [build] writes them again.
 */
class ExifData(
    val bigEndian: Boolean,
    val dirs: MutableMap<Ifd, MutableList<ExifEntry>> = Ifd.entries.associateWith { mutableListOf<ExifEntry>() }.toMutableMap(),
    var thumbnail: ByteArray? = null,
) {
    fun entry(ifd: Ifd, tag: Int): ExifEntry? = dirs.getValue(ifd).firstOrNull { it.tag == tag }
    val isEmpty: Boolean get() = dirs.values.all { it.isEmpty() } && thumbnail == null

    fun orientation(): Int? = entry(Ifd.IFD0, 0x0112)?.let { shortValue(it) }

    fun shortValue(e: ExifEntry): Int =
        if (e.raw.size >= 2) (if (bigEndian) e.raw.u16be(0) else e.raw.u16le(0)) else 0

    fun remove(ifd: Ifd, tag: Int) { dirs.getValue(ifd).removeAll { it.tag == tag } }

    fun put(ifd: Ifd, entry: ExifEntry) {
        val list = dirs.getValue(ifd)
        list.removeAll { it.tag == entry.tag }
        list += entry
    }

    fun putAscii(ifd: Ifd, tag: Int, value: String) {
        val b = value.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        put(ifd, ExifEntry(tag, 2, b.size.toLong(), b))
    }

    fun putShort(ifd: Ifd, tag: Int, value: Int) =
        put(ifd, ExifEntry(tag, 3, 1, Buf(bigEndian).u16(value).toByteArray()))

    fun putRationals(ifd: Ifd, tag: Int, vararg values: Pair<Long, Long>) {
        val b = Buf(bigEndian)
        values.forEach { (n, d) -> b.u32(n); b.u32(d) }
        put(ifd, ExifEntry(tag, 5, values.size.toLong(), b.toByteArray()))
    }

    fun putBytes(ifd: Ifd, tag: Int, type: Int, bytes: ByteArray) = put(ifd, ExifEntry(tag, type, bytes.size.toLong(), bytes))

    /** Writes a complete TIFF structure (starting with II* or MM*). Maker notes are not written. */
    fun build(): ByteArray {
        val ifd0 = dirs.getValue(Ifd.IFD0).filter { it.tag !in POINTER_TAGS }.toMutableList()
        val exif = dirs.getValue(Ifd.EXIF).filter { it.tag !in POINTER_TAGS && it.tag != MAKER_NOTE }.toMutableList()
        val gps = dirs.getValue(Ifd.GPS).toMutableList()
        val interop = dirs.getValue(Ifd.INTEROP).toMutableList()
        val ifd1 = dirs.getValue(Ifd.IFD1).filter { it.tag != 0x0201 && it.tag != 0x0202 }.toMutableList()
        val thumb = thumbnail

        val placeholder = ByteArray(4)
        if (interop.isNotEmpty()) exif += ExifEntry(0xA005, 4, 1, placeholder)
        if (exif.isNotEmpty()) ifd0 += ExifEntry(0x8769, 4, 1, placeholder)
        if (gps.isNotEmpty()) ifd0 += ExifEntry(0x8825, 4, 1, placeholder)
        val hasIfd1 = thumb != null || ifd1.isNotEmpty()
        if (thumb != null) {
            ifd1 += ExifEntry(0x0201, 4, 1, placeholder)
            ifd1 += ExifEntry(0x0202, 4, 1, placeholder)
        }

        val order = listOf(Ifd.IFD0 to ifd0, Ifd.EXIF to exif, Ifd.INTEROP to interop, Ifd.GPS to gps, Ifd.IFD1 to ifd1)
            .filter { (k, v) -> k == Ifd.IFD0 || v.isNotEmpty() || (k == Ifd.IFD1 && hasIfd1) }
        val offsets = HashMap<Ifd, Long>()
        var pos = 8L
        for ((k, v) in order) { offsets[k] = pos; pos += ifdSize(v) }
        val thumbOffset = pos

        fun resolve(e: ExifEntry): ExifEntry = when (e.tag) {
            0x8769 -> long(e.tag, offsets.getValue(Ifd.EXIF))
            0x8825 -> long(e.tag, offsets.getValue(Ifd.GPS))
            0xA005 -> long(e.tag, offsets.getValue(Ifd.INTEROP))
            0x0201 -> if (thumb != null) long(e.tag, thumbOffset) else e
            0x0202 -> if (thumb != null) long(e.tag, thumb.size.toLong()) else e
            else -> e
        }

        val out = Buf(bigEndian)
        if (bigEndian) out.ascii("MM").u16(42).u32(8) else out.ascii("II").u16(42).u32(8)
        for ((k, v) in order) {
            val next = if (k == Ifd.IFD0 && hasIfd1) offsets.getValue(Ifd.IFD1) else 0L
            writeIfd(out, v.map(::resolve).sortedBy { it.tag }, offsets.getValue(k), next)
        }
        if (thumb != null) out.bytes(thumb)
        return out.toByteArray()
    }

    private fun long(tag: Int, v: Long) = ExifEntry(tag, 4, 1, Buf(bigEndian).u32(v).toByteArray())

    private fun ifdSize(list: List<ExifEntry>): Long =
        2L + 12L * list.size + 4L + list.sumOf { if (it.raw.size > 4) (it.raw.size + (it.raw.size and 1)).toLong() else 0L }

    private fun writeIfd(out: Buf, list: List<ExifEntry>, start: Long, next: Long) {
        var data = start + 2 + 12L * list.size + 4
        val blobs = mutableListOf<ByteArray>()
        out.u16(list.size)
        for (e in list) {
            out.u16(e.tag).u16(e.type).u32(e.count)
            if (e.raw.size <= 4) {
                out.bytes(e.raw).pad(4 - e.raw.size)
            } else {
                out.u32(data)
                blobs += e.raw
                data += e.raw.size + (e.raw.size and 1)
            }
        }
        out.u32(next)
        for (b in blobs) { out.bytes(b); if (b.size and 1 == 1) out.u8(0) }
    }

    companion object {
        const val MAKER_NOTE = 0x927C
        val POINTER_TAGS = setOf(0x8769, 0x8825, 0xA005, 0x014A)
        private val TYPE_SIZE = intArrayOf(0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8, 4)

        fun empty(bigEndian: Boolean = true) = ExifData(bigEndian)

        /** Parses a TIFF structure. [tiff] must start at the byte-order mark. */
        fun parse(tiff: ByteArray): ExifData {
            if (tiff.size < 8) throw FormatException("EXIF too short")
            val be = when {
                tiff[0] == 'M'.code.toByte() && tiff[1] == 'M'.code.toByte() -> true
                tiff[0] == 'I'.code.toByte() && tiff[1] == 'I'.code.toByte() -> false
                else -> throw FormatException("Not an EXIF block")
            }
            val data = ExifData(be)
            fun u16(i: Int) = if (be) tiff.u16be(i) else tiff.u16le(i)
            fun u32(i: Int) = if (be) tiff.u32be(i) else tiff.u32le(i)
            val seen = HashSet<Long>()

            fun readIfd(off: Long, ifd: Ifd): Long {
                if (off <= 0 || off + 2 > tiff.size || !seen.add(off)) return 0
                val o = off.toInt()
                val n = u16(o)
                if (o + 2 + n * 12 > tiff.size) return 0
                for (k in 0 until n) {
                    val p = o + 2 + k * 12
                    val tag = u16(p)
                    val type = u16(p + 2)
                    val count = u32(p + 4)
                    if (type !in 1..13) continue
                    val len = (TYPE_SIZE[type] * count).coerceAtMost(Int.MAX_VALUE.toLong())
                    val raw: ByteArray = if (len <= 4) tiff.copyOfRange(p + 8, p + 8 + len.toInt()) else {
                        val vo = u32(p + 8)
                        if (vo < 0 || vo + len > tiff.size) continue
                        tiff.copyOfRange(vo.toInt(), (vo + len).toInt())
                    }
                    val entry = ExifEntry(tag, type, count, raw)
                    when {
                        ifd == Ifd.IFD0 && tag == 0x8769 -> readIfd(u32(p + 8), Ifd.EXIF)
                        ifd == Ifd.IFD0 && tag == 0x8825 -> readIfd(u32(p + 8), Ifd.GPS)
                        ifd == Ifd.EXIF && tag == 0xA005 -> readIfd(u32(p + 8), Ifd.INTEROP)
                        tag == 0x014A -> Unit
                        else -> data.dirs.getValue(ifd) += entry
                    }
                }
                return u32(o + 2 + n * 12)
            }

            val next = readIfd(u32(4), Ifd.IFD0)
            if (next > 0) {
                readIfd(next, Ifd.IFD1)
                val to = data.entry(Ifd.IFD1, 0x0201)
                val tl = data.entry(Ifd.IFD1, 0x0202)
                if (to != null && tl != null) {
                    val a = if (be) to.raw.u32be(0) else to.raw.u32le(0)
                    val l = if (be) tl.raw.u32be(0) else tl.raw.u32le(0)
                    if (a > 0 && l > 0 && a + l <= tiff.size) data.thumbnail = tiff.copyOfRange(a.toInt(), (a + l).toInt())
                }
            }
            return data
        }

        /** EXIF with nothing but the orientation, or null when the orientation is normal. */
        fun orientationOnly(orientation: Int?): ByteArray? {
            if (orientation == null || orientation == 1) return null
            val d = ExifData(true)
            d.putShort(Ifd.IFD0, 0x0112, orientation)
            return d.build()
        }
    }
}

/** Human-readable view of EXIF entries, grouped into report fields. */
internal object ExifReader {
    fun fields(prefix: String, d: ExifData): List<MetaField> {
        val out = mutableListOf<MetaField>()
        for (ifd in Ifd.entries) {
            for (e in d.dirs.getValue(ifd).sortedBy { it.tag }) {
                if (ifd == Ifd.GPS) continue
                if (ifd == Ifd.IFD1 && (e.tag == 0x0201 || e.tag == 0x0202)) continue
                val (name, cat) = ExifTags.describe(ifd, e.tag)
                val shownCat = if (ifd == Ifd.IFD1) Category.THUMBNAIL else cat
                out += MetaField("$prefix:${ifd.key}:${e.tag}", name, format(d, ifd, e), shownCat)
            }
        }
        val gps = d.dirs.getValue(Ifd.GPS)
        if (gps.isNotEmpty()) {
            val coords = gpsCoords(d)
            if (coords != null) {
                out += MetaField("$prefix:gps:*", "GPS position",
                    String.format(Locale.ROOT, "%.6f, %.6f", coords.first, coords.second), Category.LOCATION)
            }
            for (e in gps.sortedBy { it.tag }) {
                val (name, _) = ExifTags.describe(Ifd.GPS, e.tag)
                out += MetaField("$prefix:gps:${e.tag}", name, format(d, Ifd.GPS, e), Category.LOCATION)
            }
        }
        d.thumbnail?.let {
            out += MetaField("$prefix:thumb", "Embedded preview image", "${it.size / 1024} KB JPEG (may show the uncropped original)",
                Category.THUMBNAIL)
        }
        return out
    }

    fun gpsCoords(d: ExifData): Pair<Double, Double>? {
        val lat = d.entry(Ifd.GPS, 2) ?: return null
        val lon = d.entry(Ifd.GPS, 4) ?: return null
        fun dms(e: ExifEntry): Double? {
            val r = rationals(d, e)
            if (r.size < 3) return null
            return r[0] + r[1] / 60 + r[2] / 3600
        }
        var la = dms(lat) ?: return null
        var lo = dms(lon) ?: return null
        if (d.entry(Ifd.GPS, 1)?.raw?.firstOrNull() == 'S'.code.toByte()) la = -la
        if (d.entry(Ifd.GPS, 3)?.raw?.firstOrNull() == 'W'.code.toByte()) lo = -lo
        return la to lo
    }

    private fun rationals(d: ExifData, e: ExifEntry): List<Double> {
        val be = d.bigEndian
        return (0 until (e.raw.size / 8)).map { k ->
            val n = if (be) e.raw.u32be(k * 8) else e.raw.u32le(k * 8)
            val den = if (be) e.raw.u32be(k * 8 + 4) else e.raw.u32le(k * 8 + 4)
            if (e.type == 10) (n.toInt().toDouble() / den.toInt().toDouble().takeIf { it != 0.0 }.let { it ?: 1.0 })
            else n.toDouble() / (if (den == 0L) 1.0 else den.toDouble())
        }
    }

    fun format(d: ExifData, ifd: Ifd, e: ExifEntry): String {
        val be = d.bigEndian
        val raw = e.raw
        if (e.tag in 0x9C9B..0x9C9F && ifd == Ifd.IFD0) return String(raw, Charsets.UTF_16LE).trimEnd('\u0000').trim()
        fun num(k: Int): Long = when (e.type) {
            1, 7 -> raw.u8(k).toLong()
            6 -> raw[k].toLong()
            3 -> (if (be) raw.u16be(k * 2) else raw.u16le(k * 2)).toLong()
            8 -> (if (be) raw.u16be(k * 2) else raw.u16le(k * 2)).toShort().toLong()
            4 -> if (be) raw.u32be(k * 4) else raw.u32le(k * 4)
            9 -> (if (be) raw.u32be(k * 4) else raw.u32le(k * 4)).toInt().toLong()
            else -> 0
        }
        val text = when (e.type) {
            2 -> String(raw, Charsets.UTF_8).trimEnd('\u0000').trim()
            5, 10 -> rationals(d, e).joinToString(", ") { r ->
                if (r == Math.floor(r) && r < 1e9) r.toLong().toString() else String.format(Locale.ROOT, "%.4g", r)
            }
            7 -> undefined(e)
            1, 3, 4, 6, 8, 9 -> {
                val n = when (e.type) { 3, 8 -> raw.size / 2; 4, 9 -> raw.size / 4; else -> raw.size }
                if (n > 8) "${n} values" else (0 until n).joinToString(", ") { num(it).toString() }
            }
            else -> "${raw.size} bytes"
        }
        return ExifTags.pretty(ifd, e.tag, text, rationals = if (e.type == 5 || e.type == 10) rationals(d, e) else emptyList())
            .take(300)
    }

    private fun undefined(e: ExifEntry): String {
        val r = e.raw
        if (e.tag == 0x9286 && r.size > 8) { // UserComment: 8-byte charset id first
            val s = String(r, 8, r.size - 8, if (r[0] == 'U'.code.toByte()) Charsets.UTF_16 else Charsets.UTF_8).trimEnd('\u0000').trim()
            return s.ifEmpty { "(empty)" }
        }
        val printable = r.all { it in 0x20..0x7E || it.toInt() == 0 }
        return if (printable && r.isNotEmpty()) String(r, Charsets.ISO_8859_1).trimEnd('\u0000').trim().ifEmpty { "(empty)" }
        else "${r.size} bytes of binary data"
    }
}
