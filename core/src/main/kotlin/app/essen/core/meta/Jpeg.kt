package app.essen.core.meta

import app.essen.core.io.Buf
import app.essen.core.io.FormatException
import app.essen.core.io.startsWith
import app.essen.core.io.u16be
import app.essen.core.io.u16le
import app.essen.core.io.u32be
import app.essen.core.io.u32le
import app.essen.core.io.u8
import java.io.OutputStream

/** JPEG metadata: segments before the image data, plus anything stored after the end of the image. */
internal object Jpeg {
    private val EXIF = header("Exif\u0000\u0000")
    private val XMP = header("http://ns.adobe.com/xap/1.0/\u0000")
    private val XMP_EXT = header("http://ns.adobe.com/xmp/extension/\u0000")
    private val ICC = header("ICC_PROFILE\u0000")
    private val MPF = header("MPF\u0000")
    private val PS = header("Photoshop 3.0\u0000")

    class Segment(val marker: Int, val start: Int, val end: Int) {
        val payloadStart get() = start + 4
        fun payload(b: ByteArray) = b.copyOfRange(payloadStart, end)
    }

    enum class Kind { ESSENTIAL, JFIF, JFXX, EXIF, XMP, XMP_EXT, ICC, MPF, C2PA, PHOTOSHOP, ADOBE, COMMENT, OTHER }

    class Parsed(val bytes: ByteArray, val segments: List<Segment>, val dataStart: Int, val dataEnd: Int) {
        val trailerSize get() = bytes.size - dataEnd
        fun kind(s: Segment): Kind = kindOf(bytes, s)
    }

    fun kindOf(b: ByteArray, s: Segment): Kind {
        val p = s.payloadStart
        return when (s.marker) {
            0xE0 -> when {
                b.startsWith(header("JFIF\u0000"), p) -> Kind.JFIF
                b.startsWith(header("JFXX\u0000"), p) -> Kind.JFXX
                else -> Kind.OTHER
            }
            0xE1 -> when {
                b.startsWith(EXIF, p) -> Kind.EXIF
                b.startsWith(XMP, p) -> Kind.XMP
                b.startsWith(XMP_EXT, p) -> Kind.XMP_EXT
                else -> Kind.OTHER
            }
            0xE2 -> when {
                b.startsWith(ICC, p) -> Kind.ICC
                b.startsWith(MPF, p) -> Kind.MPF
                else -> Kind.OTHER
            }
            0xEB -> Kind.C2PA
            0xED -> if (b.startsWith(PS, p)) Kind.PHOTOSHOP else Kind.OTHER
            0xEE -> if (b.startsWith(header("Adobe"), p)) Kind.ADOBE else Kind.OTHER
            0xFE -> Kind.COMMENT
            in 0xE0..0xEF -> Kind.OTHER
            else -> Kind.ESSENTIAL // DQT, DHT, SOFn, DRI...: needed to decode the picture
        }
    }

    fun parse(b: ByteArray): Parsed {
        if (b.size < 4 || b.u8(0) != 0xFF || b.u8(1) != 0xD8) throw FormatException("Not a JPEG")
        val segs = mutableListOf<Segment>()
        var p = 2
        while (true) {
            if (p + 4 > b.size) throw FormatException("JPEG ended before the image data")
            if (b.u8(p) != 0xFF) throw FormatException("Damaged JPEG at byte $p")
            var m = b.u8(p + 1)
            while (m == 0xFF && p + 2 < b.size) { p++; m = b.u8(p + 1) }
            if (m == 0xDA) break
            if (m == 0xD9) throw FormatException("JPEG has no image data")
            if (m in 0xD0..0xD7 || m == 0x01) { p += 2; continue }
            val len = b.u16be(p + 2)
            if (len < 2 || p + 2 + len > b.size) throw FormatException("Damaged JPEG segment")
            segs += Segment(m, p, p + 2 + len)
            p += 2 + len
        }
        val dataStart = p
        // Walk the entropy-coded data and any segments between scans until the end-of-image marker.
        var q = p
        var end = -1
        while (q + 1 < b.size) {
            if (b.u8(q) != 0xFF) { q++; continue }
            val m = b.u8(q + 1)
            when {
                m == 0x00 || m == 0xFF || m in 0xD0..0xD7 -> q += if (m == 0xFF) 1 else 2
                m == 0xD9 -> { end = q + 2; break }
                else -> {
                    if (q + 4 > b.size) break
                    val len = b.u16be(q + 2)
                    q += 2 + len
                    // After SOS the entropy data follows; keep scanning byte by byte.
                }
            }
        }
        if (end < 0) end = b.size // truncated file: keep everything as image data
        return Parsed(b, segs, dataStart, end)
    }

    fun inspect(b: ByteArray): List<MetaBlock> {
        val j = parse(b)
        val blocks = mutableListOf<MetaBlock>()
        val iccSize = j.segments.filter { j.kind(it) == Kind.ICC }.sumOf { it.end - it.start }
        if (iccSize > 0) {
            val icc = iccBytes(j)
            blocks += MetaBlock("jpeg:icc", "Color profile: ${Icc.description(icc)}", Category.COLOR, iccSize.toLong(),
                keepByDefault = true, note = "Keeps colors accurate. Rarely personal; remove only if you need a fully bare file.")
        }
        val c2pa = j.segments.filter { j.kind(it) == Kind.C2PA }
        if (c2pa.isNotEmpty()) {
            val all = c2pa.flatMap { it.payload(b).toList() }.toByteArray()
            blocks += MetaBlock("jpeg:c2pa", "Content Credentials (C2PA)", Category.AI, c2pa.sumOf { (it.end - it.start).toLong() },
                fields = listOf(MetaField("c2pa:summary", "Manifest", AiMarkers.describeC2pa(all), Category.AI, removable = false)),
                note = "Signed record of how the file was made. AI tools such as ChatGPT and Adobe Firefly add it.")
        }
        val mpf = j.segments.firstOrNull { j.kind(it) == Kind.MPF }
        if (mpf != null || j.trailerSize > 0) {
            val size = (mpf?.let { it.end - it.start } ?: 0) + j.trailerSize
            blocks += MetaBlock("jpeg:extra", trailerTitle(b, j, mpf != null), Category.THUMBNAIL, size.toLong(),
                note = "Extra pictures or video stored after the photo: HDR gain maps, depth maps, motion-photo video or phone maker data.")
        }
        var seenExif = false
        var seenXmp = false
        j.segments.forEachIndexed { i, s ->
            val id = "jpeg:$i"
            val size = (s.end - s.start).toLong()
            when (j.kind(s)) {
                Kind.JFIF -> blocks += MetaBlock(id, "JFIF header", Category.TECHNICAL, size, keepByDefault = true,
                    note = "Basic image header (pixel density). Needed by some viewers.")
                Kind.ADOBE -> blocks += MetaBlock(id, "Adobe color header", Category.TECHNICAL, size, keepByDefault = true,
                    note = "Tells viewers how to decode the colors. Removing it can break CMYK images.")
                Kind.JFXX -> blocks += MetaBlock(id, "JFIF thumbnail", Category.THUMBNAIL, size)
                Kind.EXIF -> if (seenExif) blocks += MetaBlock(id, "Extra EXIF", Category.DEVICE, size) else {
                    seenExif = true
                    val tiff = b.copyOfRange(s.payloadStart + 6, s.end)
                    val fields = runCatching { ExifReader.fields("exif", ExifData.parse(tiff)) }.getOrElse { emptyList() }
                    blocks += exifBlock(fields, size)
                }
                Kind.XMP -> if (seenXmp) blocks += MetaBlock(id, "Extra XMP", Category.CONTENT, size) else {
                    seenXmp = true
                    val xml = String(b, s.payloadStart + XMP.size, s.end - s.payloadStart - XMP.size, Charsets.UTF_8)
                    blocks += xmpBlock("xmp", xml, size)
                }
                Kind.XMP_EXT -> blocks += MetaBlock(id, "Extended XMP", Category.THUMBNAIL, size,
                    note = "Large XMP data, often depth maps or editing history.")
                Kind.PHOTOSHOP -> {
                    val res = Iptc.resources(b.copyOfRange(s.payloadStart, s.end), PS.size)
                    val fields = res.filter { it.first == 0x0404 }.flatMap { Iptc.fields("iptc", it.third) } +
                        res.filter { it.first != 0x0404 }.map { (rid, name, data) ->
                            MetaField("ps:$rid", "Photoshop resource ${"0x%04X".format(rid)}${if (name.isNotBlank()) " ($name)" else ""}",
                                "${data.size} bytes", if (rid == 0x040C || rid == 0x0409) Category.THUMBNAIL else Category.SOFTWARE, removable = false)
                        }
                    blocks += MetaBlock(id, "IPTC / Photoshop", worst(fields, Category.CONTENT), size, fields)
                }
                Kind.COMMENT -> {
                    val text = String(b, s.payloadStart, s.end - s.payloadStart, Charsets.UTF_8).trim()
                    val ai = AiMarkers.textSignals(text).isNotEmpty()
                    blocks += MetaBlock(id, "Comment", if (ai) Category.AI else Category.CONTENT, size,
                        listOf(MetaField("$id:text", "Text", text.take(300), if (ai) Category.AI else Category.CONTENT, removable = false)))
                }
                Kind.OTHER -> {
                    val label = String(b, s.payloadStart, minOf(16, s.end - s.payloadStart), Charsets.ISO_8859_1)
                        .takeWhile { it.code in 0x20..0x7E }
                    blocks += MetaBlock(id, "Maker data (APP${s.marker - 0xE0}${if (label.isNotBlank()) " \"$label\"" else ""})",
                        Category.DEVICE, size, note = "Data a camera, phone or program stored for itself.")
                }
                Kind.ICC, Kind.C2PA, Kind.MPF, Kind.ESSENTIAL -> Unit
            }
        }
        return blocks
    }

    private fun trailerTitle(b: ByteArray, j: Parsed, mpf: Boolean): String {
        val t = String(b, j.dataEnd, minOf(j.trailerSize, 1 shl 20), Charsets.ISO_8859_1)
        return when {
            t.contains("ftyp") -> "Motion-photo video"
            t.contains("SEFH") || t.contains("SEFT") -> "Samsung extra data"
            mpf -> "Extra images (HDR gain map / depth)"
            else -> "Data after the end of the image"
        }
    }

    private fun iccBytes(j: Parsed): ByteArray =
        j.segments.filter { j.kind(it) == Kind.ICC }.sortedBy { j.bytes.u8(it.payloadStart + 12) }
            .flatMap { j.bytes.copyOfRange(it.payloadStart + 14, it.end).toList() }.toByteArray()

    fun xmpBlock(id: String, xml: String, size: Long): MetaBlock {
        val fields = Xmp.props(xml).map { p -> MetaField("xmp:${p.ns}:${p.name}", "${p.ns}:${p.name}", p.value.take(300), Xmp.category(p)) }
        return MetaBlock(id, "XMP", worst(fields, Category.CONTENT), size, fields, fieldLevel = true)
    }

    /** An EXIF block; one holding nothing but the orientation is kept by default so pictures stay upright. */
    fun exifBlock(fields: List<MetaField>, size: Long): MetaBlock {
        val onlyOrientation = fields.isNotEmpty() && fields.all { it.id == "exif:ifd0:274" }
        return if (onlyOrientation) MetaBlock("exif", "Orientation only", Category.TECHNICAL, size, fields, keepByDefault = true,
            note = "Tells viewers which way is up. Nothing personal.")
        else MetaBlock("exif", "EXIF", worst(fields, Category.CAMERA), size, fields, fieldLevel = true)
    }

    fun worst(fields: List<MetaField>, fallback: Category): Category =
        fields.map { it.category }.minByOrNull { it.ordinal } ?: fallback

    /** Writes the cleaned/edited JPEG. Image data is copied byte for byte. */
    fun apply(b: ByteArray, plan: CleanPlan, edits: Map<EditKey, String>, out: OutputStream): CleanResult {
        val j = parse(b)
        val blocks = inspect(b)
        val removed = blocks.filter { plan.removesBlock(it) }.map { it.id }.toMutableSet()
        val notes = mutableListOf<String>()

        val exifSeg = j.segments.firstOrNull { j.kind(it) == Kind.EXIF }
        val xmpSeg = j.segments.firstOrNull { j.kind(it) == Kind.XMP }
        val exifOut = ExifEdits.output(exifSeg?.let { b.copyOfRange(it.payloadStart + 6, it.end) }, "exif" in removed, plan, edits, notes)
        val xmpOut = xmpOutput(xmpSeg?.let { String(b, it.payloadStart + XMP.size, it.end - it.payloadStart - XMP.size, Charsets.UTF_8) },
            "xmp" in removed, plan, edits)

        fun segRemoved(i: Int, s: Segment): Boolean = when (j.kind(s)) {
            Kind.EXIF, Kind.XMP -> true // rewritten separately
            Kind.ICC -> "jpeg:icc" in removed
            Kind.C2PA -> "jpeg:c2pa" in removed
            Kind.MPF -> "jpeg:extra" in removed
            Kind.ESSENTIAL -> false
            else -> "jpeg:$i" in removed
        }

        val w = Buf()
        w.u8(0xFF).u8(0xD8)
        val kept = j.segments.withIndex().filterNot { (i, s) -> segRemoved(i, s) }.map { it.value }
        val jfif = kept.filter { j.kind(it) == Kind.JFIF }
        jfif.forEach { w.bytes(b, it.start, it.end - it.start) }
        if (exifOut != null) writeSeg(w, 0xE1, EXIF + exifOut)
        if (xmpOut != null) {
            val payload = XMP + xmpOut.toByteArray(Charsets.UTF_8)
            if (payload.size <= 65533) writeSeg(w, 0xE1, payload) else notes += "XMP was too large to write and was left out."
        }
        val rest = kept.filter { j.kind(it) != Kind.JFIF }
        val keepExtra = "jpeg:extra" !in removed && j.trailerSize > 0
        val mpf = rest.firstOrNull { j.kind(it) == Kind.MPF }
        for (s in rest) {
            if (s === mpf && keepExtra) {
                // The MPF index points to the extra images by distance; fix it for what was removed after it.
                val oldDist = j.dataEnd - s.start
                val newDist = rest.dropWhile { it !== s }.sumOf { it.end - it.start } + (j.dataEnd - j.dataStart)
                val fixed = fixMpf(b.copyOfRange(s.start, s.end), (newDist - oldDist).toLong())
                w.bytes(fixed)
            } else w.bytes(b, s.start, s.end - s.start)
        }
        w.bytes(b, j.dataStart, j.dataEnd - j.dataStart)
        if (keepExtra) w.bytes(b, j.dataEnd, j.trailerSize)
        val bytes = w.toByteArray()
        out.write(bytes)
        return CleanResult(removed.size, (b.size - bytes.size).toLong().coerceAtLeast(0), notes)
    }

    /** XMP text to write, or null for none. */
    fun xmpOutput(xml: String?, removeAll: Boolean, plan: CleanPlan, edits: Map<EditKey, String>): String? {
        if (removeAll) return if (edits.isEmpty()) null else Xmp.applyEdits(null, edits)
        val names = plan.removeFields.filter { it.startsWith("xmp:") }.map { it.removePrefix("xmp:") }.toSet()
        if (xml == null) return if (edits.isEmpty()) null else Xmp.applyEdits(null, edits)
        val cleaned = if (names.isEmpty()) xml else Xmp.remove(xml, names)
        return if (edits.isEmpty()) cleaned else Xmp.applyEdits(cleaned, edits)
    }

    private fun writeSeg(w: Buf, marker: Int, payload: ByteArray) {
        w.u8(0xFF).u8(marker).u16(payload.size + 2).bytes(payload)
    }

    /** Shifts the offsets of the secondary images in an MPF segment (whole segment including marker). */
    private fun fixMpf(seg: ByteArray, delta: Long): ByteArray {
        if (delta == 0L) return seg
        val t = 4 + 4 // marker+length, then "MPF\0"; TIFF header starts here
        if (seg.size < t + 8) return seg
        val be = seg.u8(t) == 'M'.code
        fun u16(i: Int) = if (be) seg.u16be(i) else seg.u16le(i)
        fun u32(i: Int) = if (be) seg.u32be(i) else seg.u32le(i)
        val ifd = t + u32(t + 4).toInt()
        if (ifd + 2 > seg.size) return seg
        val n = u16(ifd)
        for (k in 0 until n) {
            val e = ifd + 2 + k * 12
            if (e + 12 > seg.size || u16(e) != 0xB002) continue
            val count = u32(e + 4).toInt(); val off = t + u32(e + 8).toInt()
            for (m in 0 until count / 16) {
                val entry = off + m * 16
                if (entry + 16 > seg.size) break
                val imgOff = u32(entry + 8)
                if (imgOff == 0L) continue
                val nv = imgOff + delta
                val pos = entry + 8
                if (be) { seg[pos] = (nv ushr 24).toByte(); seg[pos + 1] = (nv ushr 16).toByte(); seg[pos + 2] = (nv ushr 8).toByte(); seg[pos + 3] = nv.toByte() }
                else { seg[pos] = nv.toByte(); seg[pos + 1] = (nv ushr 8).toByte(); seg[pos + 2] = (nv ushr 16).toByte(); seg[pos + 3] = (nv ushr 24).toByte() }
            }
        }
        return seg
    }

    /** EXIF orientation of a JPEG, used when re-encoding. */
    fun orientation(b: ByteArray): Int? = runCatching {
        val j = parse(b)
        val s = j.segments.firstOrNull { j.kind(it) == Kind.EXIF } ?: return null
        ExifData.parse(b.copyOfRange(s.payloadStart + 6, s.end)).orientation()
    }.getOrNull()

    /** The ICC profile (joined from its pieces), used to carry colors over when re-encoding. */
    fun iccProfile(b: ByteArray): ByteArray? = runCatching {
        val j = parse(b)
        iccBytes(j).takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** EXIF (TIFF bytes) and XMP text of a JPEG. */
    fun exifAndXmp(b: ByteArray): Pair<ByteArray?, String?> = runCatching {
        val j = parse(b)
        val e = j.segments.firstOrNull { j.kind(it) == Kind.EXIF }?.let { b.copyOfRange(it.payloadStart + 6, it.end) }
        val x = j.segments.firstOrNull { j.kind(it) == Kind.XMP }?.let { String(b, it.payloadStart + XMP.size, it.end - it.payloadStart - XMP.size, Charsets.UTF_8) }
        e to x
    }.getOrDefault(null to null)

    /** Writes EXIF and XMP into a freshly encoded JPEG, replacing any it has. */
    fun insertMeta(b: ByteArray, exifTiff: ByteArray?, xmp: String?): ByteArray {
        val j = parse(b)
        val w = Buf()
        w.u8(0xFF).u8(0xD8)
        j.segments.filter { j.kind(it) == Kind.JFIF }.forEach { w.bytes(b, it.start, it.end - it.start) }
        if (exifTiff != null && exifTiff.size + 8 <= 65533) writeSeg(w, 0xE1, EXIF + exifTiff)
        if (xmp != null) { val p = XMP + xmp.toByteArray(Charsets.UTF_8); if (p.size <= 65533) writeSeg(w, 0xE1, p) }
        j.segments.filter { j.kind(it) !in setOf(Kind.JFIF, Kind.EXIF, Kind.XMP) }.forEach { w.bytes(b, it.start, it.end - it.start) }
        w.bytes(b, j.dataStart, b.size - j.dataStart)
        return w.toByteArray()
    }

    /** Puts an ICC profile into a JPEG that has none (after re-encoding). */
    fun insertIcc(b: ByteArray, icc: ByteArray): ByteArray {
        val j = parse(b)
        val w = Buf()
        w.u8(0xFF).u8(0xD8)
        val first = j.segments.takeWhile { j.kind(it) == Kind.JFIF || j.kind(it) == Kind.EXIF }
        first.forEach { w.bytes(b, it.start, it.end - it.start) }
        val chunk = 65519
        val parts = (icc.size + chunk - 1) / chunk
        for (k in 0 until parts) {
            val piece = icc.copyOfRange(k * chunk, minOf(icc.size, (k + 1) * chunk))
            writeSeg(w, 0xE2, ICC + byteArrayOf((k + 1).toByte(), parts.toByte()) + piece)
        }
        j.segments.drop(first.size).filter { j.kind(it) != Kind.ICC }.forEach { w.bytes(b, it.start, it.end - it.start) }
        w.bytes(b, j.dataStart, b.size - j.dataStart)
        return w.toByteArray()
    }
}
