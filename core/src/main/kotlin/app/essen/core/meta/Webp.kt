package app.essen.core.meta

import app.essen.core.io.Buf
import app.essen.core.io.FormatException
import app.essen.core.io.ascii
import app.essen.core.io.u16le
import app.essen.core.io.u32le
import app.essen.core.io.u8
import java.io.OutputStream

/** WebP (RIFF) metadata: EXIF, XMP, ICCP and unknown chunks. */
internal object Webp {
    class Chunk(val fourcc: String, val start: Int, val dataStart: Int, val size: Int) {
        val end get() = dataStart + size + (size and 1)
        fun data(b: ByteArray) = b.copyOfRange(dataStart, dataStart + size)
    }

    private val IMAGE = setOf("VP8 ", "VP8L", "ALPH", "ANIM", "ANMF", "VP8X")

    fun parse(b: ByteArray): List<Chunk> {
        if (b.size < 12 || b.ascii(0, 4) != "RIFF" || b.ascii(8, 4) != "WEBP") throw FormatException("Not a WebP")
        val out = mutableListOf<Chunk>()
        var p = 12
        val end = minOf(b.size.toLong(), 8 + b.u32le(4)).toInt()
        while (p + 8 <= end) {
            val size = b.u32le(p + 4)
            if (size > end - p - 8) throw FormatException("Damaged WebP chunk")
            val c = Chunk(b.ascii(p, 4), p, p + 8, size.toInt())
            out += c
            p = c.end
        }
        return out
    }

    private fun exifTiff(d: ByteArray) = if (d.size > 6 && d.ascii(0, 4) == "Exif") d.copyOfRange(6, d.size) else d

    fun inspect(b: ByteArray): List<MetaBlock> {
        val chunks = parse(b)
        val blocks = mutableListOf<MetaBlock>()
        chunks.forEachIndexed { i, c ->
            val size = (c.end - c.start).toLong()
            when (c.fourcc) {
                in IMAGE -> Unit
                "ICCP" -> blocks += MetaBlock("webp:$i", "Color profile: ${Icc.description(c.data(b))}", Category.COLOR, size,
                    keepByDefault = true, note = "Keeps colors accurate. Rarely personal.")
                "EXIF" -> {
                    val fields = runCatching { ExifReader.fields("exif", ExifData.parse(exifTiff(c.data(b)))) }.getOrElse { emptyList() }
                    blocks += Jpeg.exifBlock(fields, size)
                }
                "XMP " -> blocks += Jpeg.xmpBlock("xmp", String(c.data(b), Charsets.UTF_8), size)
                "C2PA" -> blocks += MetaBlock("webp:$i", "Content Credentials (C2PA)", Category.AI, size,
                    listOf(MetaField("webp:$i:m", "Manifest", AiMarkers.describeC2pa(c.data(b)), Category.AI, removable = false)))
                else -> blocks += MetaBlock("webp:$i", "Extra data chunk \"${c.fourcc.trim()}\"", Category.TECHNICAL, size)
            }
        }
        return blocks
    }

    fun apply(b: ByteArray, plan: CleanPlan, edits: Map<EditKey, String>, out: OutputStream): CleanResult {
        val chunks = parse(b)
        val blocks = inspect(b)
        val removed = blocks.filter { plan.removesBlock(it) }.map { it.id }.toSet()
        val notes = mutableListOf<String>()
        val exifC = chunks.firstOrNull { it.fourcc == "EXIF" }
        val xmpC = chunks.firstOrNull { it.fourcc == "XMP " }
        val exifOut = ExifEdits.output(exifC?.let { exifTiff(it.data(b)) }, "exif" in removed, plan, edits, notes)
        val xmpOut = Jpeg.xmpOutput(xmpC?.let { String(it.data(b), Charsets.UTF_8) }, "xmp" in removed, plan, edits)

        val kept = chunks.withIndex().filter { (i, c) ->
            when (c.fourcc) {
                in IMAGE -> true
                "EXIF", "XMP " -> false
                else -> "webp:$i" !in removed
            }
        }.map { it.value }
        val hasIcc = kept.any { it.fourcc == "ICCP" }
        val needsX = exifOut != null || xmpOut != null || hasIcc || kept.any { it.fourcc !in setOf("VP8 ", "VP8L") }

        val body = Buf(bigEndian = false)
        body.ascii("WEBP")
        val vp8x = kept.firstOrNull { it.fourcc == "VP8X" }
        if (needsX) {
            val flagsBase = vp8x?.let { b.u8(it.dataStart) and (0x10 or 0x02) } ?: alphaFlag(b, kept)
            var flags = flagsBase
            if (hasIcc) flags = flags or 0x20
            if (exifOut != null) flags = flags or 0x08
            if (xmpOut != null) flags = flags or 0x04
            val (w, h) = vp8x?.let { ((b.u32le(it.dataStart + 4) and 0xFFFFFF) + 1) to ((b.u32le(it.dataStart + 7) and 0xFFFFFF) + 1) }
                ?: canvas(b, kept)
            val x = Buf(false).u8(flags).pad(3)
            x.u8((w - 1).toInt()).u8(((w - 1) shr 8).toInt()).u8(((w - 1) shr 16).toInt())
            x.u8((h - 1).toInt()).u8(((h - 1) shr 8).toInt()).u8(((h - 1) shr 16).toInt())
            chunk(body, "VP8X", x.toByteArray())
        }
        // Spec order: VP8X, ICCP, ANIM, image data, EXIF, XMP, unknown.
        kept.filter { it.fourcc == "ICCP" }.forEach { body.bytes(b, it.start, it.end - it.start) }
        kept.filter { it.fourcc != "VP8X" && it.fourcc != "ICCP" && (it.fourcc in IMAGE) }.forEach { body.bytes(b, it.start, it.end - it.start) }
        if (exifOut != null) chunk(body, "EXIF", exifOut)
        if (xmpOut != null) chunk(body, "XMP ", xmpOut.toByteArray(Charsets.UTF_8))
        kept.filter { it.fourcc !in IMAGE && it.fourcc != "ICCP" }.forEach { body.bytes(b, it.start, it.end - it.start) }

        val payload = body.toByteArray()
        val w = Buf(false).ascii("RIFF").u32(payload.size.toLong()).bytes(payload).toByteArray()
        out.write(w)
        return CleanResult(removed.size, (b.size - w.size).toLong().coerceAtLeast(0), notes)
    }

    private fun alphaFlag(b: ByteArray, kept: List<Chunk>): Int {
        if (kept.any { it.fourcc == "ALPH" }) return 0x10
        val l = kept.firstOrNull { it.fourcc == "VP8L" } ?: return 0
        return if (((b.u32le(l.dataStart + 1) shr 28) and 1L) == 1L) 0x10 else 0
    }

    private fun canvas(b: ByteArray, kept: List<Chunk>): Pair<Long, Long> {
        kept.firstOrNull { it.fourcc == "VP8L" }?.let {
            val bits = b.u32le(it.dataStart + 1)
            return ((bits and 0x3FFF) + 1) to (((bits shr 14) and 0x3FFF) + 1)
        }
        kept.firstOrNull { it.fourcc == "VP8 " }?.let {
            val d = it.dataStart
            return (b.u16le(d + 6) and 0x3FFF).toLong() to (b.u16le(d + 8) and 0x3FFF).toLong()
        }
        throw FormatException("WebP has no image data")
    }

    private fun chunk(w: Buf, fourcc: String, data: ByteArray) {
        w.ascii(fourcc).u32(data.size.toLong()).bytes(data)
        if (data.size and 1 == 1) w.u8(0)
    }

    fun exifAndXmp(b: ByteArray): Pair<ByteArray?, String?> = runCatching {
        val chunks = parse(b)
        chunks.firstOrNull { it.fourcc == "EXIF" }?.let { exifTiff(it.data(b)) } to
            chunks.firstOrNull { it.fourcc == "XMP " }?.let { String(it.data(b), Charsets.UTF_8) }
    }.getOrDefault(null to null)

    fun orientation(b: ByteArray): Int? = runCatching {
        val c = parse(b).firstOrNull { it.fourcc == "EXIF" } ?: return null
        ExifData.parse(exifTiff(c.data(b))).orientation()
    }.getOrNull()
}
