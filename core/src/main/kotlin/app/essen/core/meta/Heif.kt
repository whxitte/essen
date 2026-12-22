package app.essen.core.meta

import app.essen.core.io.Buf
import app.essen.core.io.FormatException
import app.essen.core.io.ascii
import app.essen.core.io.u16be
import app.essen.core.io.u32be
import app.essen.core.io.u64be
import app.essen.core.io.u8
import java.io.OutputStream

/**
 * HEIC / HEIF / AVIF still images. EXIF and XMP are items whose bytes sit in mdat or idat; cleaning
 * overwrites those bytes in place so no offsets change. Orientation lives in the irot/imir properties, so it survives.
 */
internal object Heif {
    class Item(val id: Long, val type: String, val name: String, val contentType: String)
    class Extent(val offset: Long, val length: Long)
    class Loc(val id: Long, val method: Int, val extents: List<Extent>)

    class Parsed(val items: List<Item>, val locs: Map<Long, Loc>, val idatStart: Int, val metaEnd: Int)

    private fun readUint(b: ByteArray, p: Int, size: Int): Long = when (size) {
        0 -> 0; 4 -> b.u32be(p); 8 -> b.u64be(p); 2 -> b.u16be(p).toLong(); else -> throw FormatException("Bad iloc size")
    }

    fun parse(b: ByteArray): Parsed {
        var p = 0
        var meta: Pair<Int, Int>? = null
        while (p + 8 <= b.size) {
            var size = b.u32be(p); val type = b.ascii(p + 4, 4); var h = 8
            if (size == 1L) { size = b.u64be(p + 8); h = 16 }
            if (size == 0L) size = (b.size - p).toLong()
            if (size < h || p + size > b.size) break
            if (type == "meta") meta = (p + h) to (p + size.toInt())
            p += size.toInt()
        }
        val (ms, me) = meta ?: throw FormatException("HEIF without a meta box")
        val items = mutableListOf<Item>()
        val locs = HashMap<Long, Loc>()
        var idat = -1
        var q = ms + 4 // full box
        while (q + 8 <= me) {
            val size = b.u32be(q).toInt(); val type = b.ascii(q + 4, 4)
            if (size < 8 || q + size > me) break
            val d = q + 8
            when (type) {
                "iinf" -> {
                    val v = b.u8(d)
                    var r = d + 4 + (if (v == 0) 2 else 4)
                    while (r + 8 <= q + size) {
                        val es = b.u32be(r).toInt()
                        if (es < 8 || r + es > q + size) break
                        if (b.ascii(r + 4, 4) == "infe") items += parseInfe(b, r + 8, r + es)
                        r += es
                    }
                }
                "iloc" -> parseIloc(b, d, q + size).forEach { locs[it.id] = it }
                "idat" -> idat = d
            }
            q += size
        }
        return Parsed(items, locs, idat, me)
    }

    private fun cstr(b: ByteArray, from: Int, to: Int): Pair<String, Int> {
        var e = from
        while (e < to && b[e].toInt() != 0) e++
        return String(b, from, e - from, Charsets.UTF_8) to minOf(e + 1, to)
    }

    private fun parseInfe(b: ByteArray, d: Int, end: Int): Item {
        val v = b.u8(d)
        if (v < 2) return Item(b.u16be(d + 4).toLong(), "", "", "")
        var p = d + 4
        val id = if (v == 2) b.u16be(p).toLong().also { p += 2 } else b.u32be(p).also { p += 4 }
        p += 2 // protection index
        val type = b.ascii(p, 4); p += 4
        val (name, p2) = cstr(b, p, end)
        val ct = if (type == "mime") cstr(b, p2, end).first else ""
        return Item(id, type, name, ct)
    }

    private fun parseIloc(b: ByteArray, d: Int, end: Int): List<Loc> {
        val v = b.u8(d)
        var p = d + 4
        val offSize = b.u8(p) shr 4; val lenSize = b.u8(p) and 15
        val baseSize = b.u8(p + 1) shr 4; val idxSize = if (v >= 1) b.u8(p + 1) and 15 else 0
        p += 2
        val count = if (v < 2) b.u16be(p).toLong().also { p += 2 } else b.u32be(p).also { p += 4 }
        val out = mutableListOf<Loc>()
        repeat(count.toInt()) {
            if (p + 4 > end) return out
            val id = if (v < 2) b.u16be(p).toLong().also { p += 2 } else b.u32be(p).also { p += 4 }
            val method = if (v >= 1) (b.u16be(p) and 15).also { p += 2 } else 0
            p += 2 // data reference index
            val base = readUint(b, p, baseSize); p += baseSize
            val n = b.u16be(p); p += 2
            val ext = mutableListOf<Extent>()
            repeat(n) {
                if (idxSize > 0) p += idxSize
                val off = readUint(b, p, offSize); p += offSize
                val len = readUint(b, p, lenSize); p += lenSize
                ext += Extent(base + off, len)
            }
            out += Loc(id, method, ext)
        }
        return out
    }

    private fun isXmp(i: Item) = i.type == "mime" && ("rdf+xml" in i.contentType || "xmp" in i.contentType.lowercase())
    private fun isC2pa(i: Item) = i.type == "c2pa" || (i.type == "mime" && "c2pa" in i.contentType)

    private fun itemBytes(b: ByteArray, h: Parsed, i: Item): ByteArray? {
        val loc = h.locs[i.id] ?: return null
        val base = if (loc.method == 1) h.idatStart.toLong() else if (loc.method == 0) 0L else return null
        if (loc.method == 1 && h.idatStart < 0) return null
        val out = Buf()
        for (e in loc.extents) {
            val s = base + e.offset
            val len = if (e.length == 0L) b.size - s else e.length
            if (s < 0 || s + len > b.size) return null
            out.bytes(b, s.toInt(), len.toInt())
        }
        return out.toByteArray()
    }

    fun inspect(b: ByteArray): List<MetaBlock> {
        val h = parse(b)
        val blocks = mutableListOf<MetaBlock>()
        for (i in h.items) {
            val data = itemBytes(b, h, i) ?: continue
            when {
                i.type == "Exif" && data.size > 4 -> {
                    val off = 4 + data.u32be(0).toInt()
                    val fields = runCatching { ExifReader.fields("exif", ExifData.parse(data.copyOfRange(off, data.size))) }.getOrElse { emptyList() }
                    if (fields.isNotEmpty()) blocks += MetaBlock("heif:exif:${i.id}", "EXIF", Jpeg.worst(fields, Category.CAMERA), data.size.toLong(), fields)
                }
                isXmp(i) -> if (Xmp.props(String(data, Charsets.UTF_8)).isNotEmpty()) blocks += Jpeg.xmpBlock("heif:xmp:${i.id}", String(data, Charsets.UTF_8), data.size.toLong()).copy(fieldLevel = false)
                isC2pa(i) -> blocks += MetaBlock("heif:c2pa:${i.id}", "Content Credentials (C2PA)", Category.AI, data.size.toLong(),
                    listOf(MetaField("heif:c2pa:${i.id}:m", "Manifest", AiMarkers.describeC2pa(data), Category.AI, false)))
            }
        }
        topUuids(b).forEach { (i, start, size, uuid) ->
            val payload = b.copyOfRange(start + 24, start + size)
            blocks += when {
                uuid.contentEquals(Bmff.C2PA_UUID) -> MetaBlock("heif:top:$i", "Content Credentials (C2PA)", Category.AI, size.toLong(),
                    listOf(MetaField("heif:top:$i:m", "Manifest", AiMarkers.describeC2pa(payload), Category.AI, false)))
                uuid.contentEquals(Bmff.XMP_UUID) -> Jpeg.xmpBlock("heif:top:$i", String(payload, Charsets.UTF_8), size.toLong()).copy(fieldLevel = false)
                else -> MetaBlock("heif:top:$i", "Maker data (uuid)", Category.DEVICE, size.toLong())
            }
        }
        return blocks
    }

    fun exifAndXmp(b: ByteArray): Pair<ByteArray?, String?> = runCatching {
        val h = parse(b)
        val exif = h.items.firstOrNull { it.type == "Exif" }?.let { itemBytes(b, h, it) }?.let { d ->
            val off = 4 + d.u32be(0).toInt(); if (off < d.size) d.copyOfRange(off, d.size) else null
        }
        val xmp = h.items.firstOrNull { isXmp(it) }?.let { itemBytes(b, h, it) }?.let { String(it, Charsets.UTF_8) }
        exif to xmp
    }.getOrDefault(null to null)

    private data class TopUuid(val index: Int, val start: Int, val size: Int, val uuid: ByteArray)

    private fun topUuids(b: ByteArray): List<TopUuid> {
        val out = mutableListOf<TopUuid>()
        var p = 0; var i = 0
        while (p + 8 <= b.size) {
            val size = b.u32be(p).toInt(); val type = b.ascii(p + 4, 4)
            if (size < 8 || p + size > b.size) break
            if (type == "uuid" && size >= 24) out += TopUuid(i, p, size, b.copyOfRange(p + 8, p + 24))
            p += size; i++
        }
        return out
    }

    private val EMPTY_EXIF = Buf().u32(6).ascii("Exif").u8(0).u8(0).ascii("MM").u16(42).u32(8).u16(0).u32(0).toByteArray()
    private const val EMPTY_XMP = """<?xpacket begin="" id="W5M0MpCehiHzreSzNTczkc9d"?><x:xmpmeta xmlns:x="adobe:ns:meta/"/><?xpacket end="w"?>"""

    fun apply(b: ByteArray, plan: CleanPlan, edits: Map<EditKey, String>, out: OutputStream): CleanResult {
        val h = parse(b)
        val blocks = inspect(b)
        val removed = blocks.filter { plan.removesBlock(it) }
        val notes = mutableListOf<String>()
        if (edits.isNotEmpty()) notes += "Adding metadata to HEIC/AVIF is not supported yet. Convert to JPEG to add it."
        val copy = b.copyOf()
        var count = 0
        for (blk in removed) {
            val id = blk.id
            when {
                id.startsWith("heif:top:") -> {
                    val idx = id.substringAfterLast(':').toInt()
                    topUuids(b).firstOrNull { it.index == idx }?.let { u ->
                        "free".toByteArray().copyInto(copy, u.start + 4)
                        for (k in u.start + 8 until u.start + u.size) copy[k] = 0
                        count++
                    }
                }
                else -> {
                    val itemId = id.substringAfterLast(':').toLong()
                    val item = h.items.firstOrNull { it.id == itemId } ?: continue
                    val loc = h.locs[itemId] ?: continue
                    val filler = when {
                        item.type == "Exif" -> EMPTY_EXIF
                        isXmp(item) -> EMPTY_XMP.toByteArray()
                        else -> ByteArray(0)
                    }
                    var written = 0
                    val base = if (loc.method == 1) h.idatStart.toLong() else 0L
                    for (e in loc.extents) {
                        val s = (base + e.offset).toInt()
                        val len = e.length.toInt()
                        for (k in 0 until len) {
                            copy[s + k] = when {
                                written < filler.size -> filler[written]
                                isXmp(item) -> ' '.code.toByte()
                                else -> 0
                            }
                            written++
                        }
                    }
                    count++
                }
            }
        }
        out.write(copy)
        return CleanResult(count, removed.sumOf { it.sizeBytes }, notes)
    }
}
