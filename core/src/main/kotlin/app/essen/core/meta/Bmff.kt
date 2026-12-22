package app.essen.core.meta

import app.essen.core.io.Buf
import app.essen.core.io.FormatException
import app.essen.core.io.ascii
import app.essen.core.io.u16be
import app.essen.core.io.u32be
import app.essen.core.io.u64be
import app.essen.core.io.u8

/**
 * A box of an ISO base media file (MP4, MOV, HEIC, AVIF) held in memory. Containers keep their
 * children; leaves keep their payload. Sizes are recomputed on write.
 */
internal class Node(
    var type: String,
    var uuid: ByteArray? = null,
    /** Version and flags of "full boxes" that are parsed as containers (meta). */
    var vf: ByteArray? = null,
    var children: MutableList<Node>? = null,
    var data: ByteArray? = null,
    /** Bytes after the last child that are not a box (QuickTime puts 4 zero bytes at the end of udta). */
    var tail: ByteArray = ByteArray(0),
) {
    fun payloadSize(): Long = (uuid?.size ?: 0) + (vf?.size ?: 0) +
        (children?.sumOf { it.size() } ?: data!!.size.toLong()) + tail.size

    fun size(): Long = payloadSize().let { if (it + 8 > 0xFFFFFFFFL) it + 16 else it + 8 }

    fun write(w: Buf) {
        val p = payloadSize()
        if (p + 8 > 0xFFFFFFFFL) w.u32(1).ascii4(type).u64(p + 16) else w.u32(p + 8).ascii4(type)
        uuid?.let { w.bytes(it) }
        vf?.let { w.bytes(it) }
        children?.forEach { it.write(w) } ?: w.bytes(data!!)
        w.bytes(tail)
    }

    fun toBytes(): ByteArray = Buf().also { write(it) }.toByteArray()

    fun child(t: String): Node? = children?.firstOrNull { it.type == t }
    fun path(vararg t: String): Node? {
        var n: Node? = this
        for (x in t) n = n?.child(x)
        return n
    }

    fun walk(f: (Node, Node?) -> Unit, parent: Node? = null) {
        f(this, parent)
        children?.toList()?.forEach { it.walk(f, this) }
    }
}

private fun Buf.ascii4(t: String) = bytes(t.toByteArray(Charsets.ISO_8859_1).copyOf(4))

internal object Bmff {
    private val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl", "udta", "edts", "dinf", "mvex", "moof", "traf",
        "ilst", "iprp", "ipco", "tref", "sinf", "schi", "gmhd")
    val XMP_UUID = hex("BE7ACFCB97A942E89C71999491E3AFAC")
    val C2PA_UUID = hex("D8FEC3D61B0E483C92975828877EC481")

    fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** Parses the boxes in b[from, to). Throws when sizes do not fit. */
    fun parseChildren(b: ByteArray, from: Int, to: Int, parentType: String = ""): Pair<MutableList<Node>, ByteArray> {
        val out = mutableListOf<Node>()
        var p = from
        while (p + 8 <= to) {
            var size = b.u32be(p)
            val type = b.ascii(p + 4, 4)
            var h = 8
            if (size == 1L) { if (p + 16 > to) break; size = b.u64be(p + 8); h = 16 }
            if (size == 0L) size = (to - p).toLong()
            if (size < h || p + size > to) {
                if (parentType == "udta" || size == 0L) break
                throw FormatException("Damaged box '$type'")
            }
            out += parseNode(b, p, h, size.toInt(), type, parentType)
            p += size.toInt()
        }
        return out to b.copyOfRange(p, to)
    }

    private fun parseNode(b: ByteArray, start: Int, h: Int, size: Int, type: String, parent: String): Node {
        var p = start + h
        val end = start + size
        val uuid = if (type == "uuid" && p + 16 <= end) b.copyOfRange(p, p + 16).also { p += 16 } else null
        val isContainer = type in CONTAINERS || type == "meta" || parent == "ilst"
        if (!isContainer) return Node(type, uuid, data = b.copyOfRange(p, end))
        var vf: ByteArray? = null
        if (type == "meta") {
            // ISO "meta" is a full box; QuickTime "meta" is a plain container.
            val plain = p + 8 <= end && b.ascii(p + 4, 4) == "hdlr"
            if (!plain && p + 4 <= end) { vf = b.copyOfRange(p, p + 4); p += 4 }
        }
        return try {
            val (kids, tail) = parseChildren(b, p, end, type)
            Node(type, uuid, vf, kids, tail = tail)
        } catch (e: FormatException) {
            Node(type, uuid, data = b.copyOfRange(start + h + (uuid?.size ?: 0), end))
        }
    }

    fun parseBox(b: ByteArray): Node {
        val (kids, _) = parseChildren(b, 0, b.size)
        return kids.firstOrNull() ?: throw FormatException("Empty box")
    }

    // ---- readable values ----

    fun handler(trak: Node): String? = trak.path("mdia", "hdlr")?.data?.takeIf { it.size >= 12 }?.ascii(8, 4)

    fun sampleFormat(trak: Node): String? =
        trak.path("mdia", "minf", "stbl", "stsd")?.data?.takeIf { it.size >= 16 }?.ascii(12, 4)

    fun handlerName(hdlr: Node): String? {
        val d = hdlr.data ?: return null
        if (d.size <= 24) return null
        val raw = d.copyOfRange(24, d.size)
        // QuickTime uses a counted string, ISO a zero-terminated one.
        val s = if (raw.isNotEmpty() && raw.u8(0) == raw.size - 1 && raw.size > 1) String(raw, 1, raw.size - 1, Charsets.UTF_8)
        else String(raw, Charsets.UTF_8).trimEnd('\u0000')
        return s.trim().takeIf { it.isNotEmpty() }
    }

    fun compressorName(stsd: Node): String? {
        val d = stsd.data ?: return null
        val at = 8 + 50
        if (d.size < at + 32) return null
        val len = d.u8(at).coerceAtMost(31)
        return String(d, at + 1, len, Charsets.ISO_8859_1).trim().takeIf { it.isNotEmpty() }
    }

    fun mp4Time(secondsSince1904: Long): String? {
        if (secondsSince1904 <= 0) return null
        val epoch = secondsSince1904 - 2082844800L
        if (epoch < 0) return null
        return java.time.Instant.ofEpochSecond(epoch).toString().replace("T", " ").removeSuffix("Z") + " UTC"
    }

    fun creationTime(hd: Node): Long {
        val d = hd.data ?: return 0
        if (d.size < 12) return 0
        return if (d.u8(0) == 1 && d.size >= 20) d.u64be(4) else d.u32be(4)
    }

    /** Zeroes creation/modification times of mvhd/tkhd/mdhd. */
    fun zeroTimes(hd: Node) {
        val d = hd.data ?: return
        if (d.size < 12) return
        val n = if (d.u8(0) == 1) 16 else 8
        if (d.size >= 4 + n) for (i in 4 until 4 + n) d[i] = 0
    }

    private val ITEM_NAMES = mapOf(
        "©nam" to ("Title" to Category.CONTENT), "©ART" to ("Artist / author" to Category.PERSON),
        "aART" to ("Album artist" to Category.PERSON), "©alb" to ("Album" to Category.CONTENT),
        "©cmt" to ("Comment" to Category.CONTENT), "©des" to ("Description" to Category.CONTENT), "desc" to ("Description" to Category.CONTENT),
        "©day" to ("Date" to Category.TIME), "©too" to ("Encoder" to Category.SOFTWARE), "©swr" to ("Software" to Category.SOFTWARE),
        "©xyz" to ("GPS location" to Category.LOCATION), "©mak" to ("Device maker" to Category.DEVICE), "©mod" to ("Device model" to Category.DEVICE),
        "cprt" to ("Copyright" to Category.PERSON), "©cpy" to ("Copyright" to Category.PERSON), "©gen" to ("Genre" to Category.CONTENT),
        "covr" to ("Cover image" to Category.THUMBNAIL), "©wrt" to ("Writer" to Category.PERSON), "©aut" to ("Author" to Category.PERSON),
        "keyw" to ("Keywords" to Category.CONTENT), "titl" to ("Title" to Category.CONTENT), "auth" to ("Author" to Category.PERSON),
        "loci" to ("Location" to Category.LOCATION), "©enc" to ("Encoded by" to Category.SOFTWARE), "©fmt" to ("Format" to Category.TECHNICAL),
        "©inf" to ("Information" to Category.CONTENT), "©req" to ("Requirements" to Category.TECHNICAL), "©prd" to ("Producer" to Category.PERSON),
        "©dir" to ("Director" to Category.PERSON), "©lyr" to ("Lyrics" to Category.CONTENT), "©grp" to ("Grouping" to Category.CONTENT),
        "tool" to ("Encoder" to Category.SOFTWARE), "©hst" to ("Host computer" to Category.DEVICE), "©dte" to ("Date" to Category.TIME),
        "smta" to ("Samsung metadata" to Category.DEVICE), "SDLN" to ("Samsung info" to Category.DEVICE), "XMP_" to ("XMP" to Category.CONTENT),
        "AllF" to ("Camera data" to Category.DEVICE), "CNTH" to ("Canon thumbnail" to Category.THUMBNAIL), "CNCV" to ("Canon version" to Category.DEVICE),
        "FIRM" to ("Firmware" to Category.DEVICE), "LENS" to ("Lens" to Category.DEVICE), "CAME" to ("Camera serial" to Category.DEVICE),
        "MUID" to ("Media unique ID" to Category.DEVICE), "GPMF" to ("GoPro sensor data" to Category.LOCATION),
        "meta" to ("Metadata" to Category.CONTENT), "date" to ("Recording date" to Category.TIME), "dscp" to ("Description" to Category.CONTENT),
        "perf" to ("Performer" to Category.PERSON), "albm" to ("Album" to Category.CONTENT), "yrrc" to ("Year" to Category.TIME), "hinf" to ("Hint info" to Category.TECHNICAL), "name" to ("Name" to Category.CONTENT),
    )

    fun describeKey(key: String): Pair<String, Category> {
        ITEM_NAMES[key]?.let { return it }
        val k = key.lowercase()
        return when {
            "location" in k || "iso6709" in k || "gps" in k -> key.substringAfterLast('.') to Category.LOCATION
            "make" in k || "model" in k || "serial" in k || "camera" in k || "lens" in k || "device" in k -> key.substringAfterLast('.') to Category.DEVICE
            "software" in k || "encoder" in k -> key.substringAfterLast('.') to Category.SOFTWARE
            "date" in k || "time" in k -> key.substringAfterLast('.') to Category.TIME
            "author" in k || "artist" in k || "copyright" in k || "owner" in k -> key.substringAfterLast('.') to Category.PERSON
            "ai" == k || "generat" in k -> key to Category.AI
            else -> key.substringAfterLast('.') to Category.CONTENT
        }
    }

    /** Value of an ilst item (from its 'data' child). */
    fun itemValue(item: Node): String {
        val data = item.child("data")?.data ?: item.data ?: return ""
        if (item.child("data") == null) return "${data.size} bytes"
        if (data.size < 8) return ""
        val type = data.u32be(0).toInt() and 0xFFFFFF
        val v = data.copyOfRange(8, data.size)
        return when (type) {
            1 -> String(v, Charsets.UTF_8)
            2 -> String(v, Charsets.UTF_16BE)
            13 -> "JPEG image (${v.size / 1024} KB)"
            14 -> "PNG image (${v.size / 1024} KB)"
            21 -> when (v.size) { 1 -> v[0].toString(); 2 -> v.u16be(0).toShort().toString(); 4 -> v.u32be(0).toInt().toString(); 8 -> v.u64be(0).toString(); else -> "${v.size} bytes" }
            22 -> when (v.size) { 1 -> v.u8(0).toString(); 2 -> v.u16be(0).toString(); 4 -> v.u32be(0).toString(); else -> "${v.size} bytes" }
            23 -> if (v.size == 4) java.lang.Float.intBitsToFloat(v.u32be(0).toInt()).toString() else ""
            24 -> if (v.size == 8) java.lang.Double.longBitsToDouble(v.u64be(0)).toString() else ""
            0 -> if (v.all { it in 0x20..0x7E }) String(v, Charsets.ISO_8859_1) else "${v.size} bytes"
            else -> "${v.size} bytes"
        }.take(300)
    }

    /** Text of a QuickTime "©xxx" user-data atom: [len u16][lang u16][text]... */
    fun qtText(n: Node): String? {
        val d = n.data ?: return null
        if (d.size < 4) return null
        fun printable(b: ByteArray) = b.isNotEmpty() && b.all { it.toInt() == 0 || it.toInt() >= 0x20 || it.toInt() < 0 || it.toInt() == 9 || it.toInt() == 10 }
        val len = d.u16be(0)
        // QuickTime "©xxx": [len u16][lang u16][text]
        if (n.type.startsWith("©") && len in 1..(d.size - 4)) return String(d, 4, len, Charsets.UTF_8).trimEnd('\u0000')
        // 3GPP (titl, auth, dscp, cprt...): [version+flags][lang u16][text\0]
        if (d.size > 6 && d[0].toInt() == 0 && printable(d.copyOfRange(6, d.size)))
            return String(d, 6, d.size - 6, Charsets.UTF_8).trimEnd('\u0000').trim().takeIf { it.isNotEmpty() }
        if (printable(d)) return String(d, Charsets.UTF_8).trimEnd('\u0000').trim()
        return null
    }

    /** mdta key names from a QuickTime 'keys' box (1-based index). */
    fun keys(keys: Node?): List<String> {
        val d = keys?.data ?: return emptyList()
        if (d.size < 8) return emptyList()
        val n = d.u32be(4).toInt()
        val out = mutableListOf<String>()
        var p = 8
        repeat(n) {
            if (p + 8 > d.size) return out
            val s = d.u32be(p).toInt()
            if (s < 8 || p + s > d.size) return out
            out += String(d, p + 8, s - 8, Charsets.UTF_8)
            p += s
        }
        return out
    }

    fun textData(value: String): Node = Node("data", data = Buf().u32(1).u32(0).utf8(value).toByteArray())

    fun qtTextAtom(type: String, value: String): Node {
        val t = value.toByteArray(Charsets.UTF_8)
        return Node(type, data = Buf().u16(t.size).u16(0x55C4).bytes(t).toByteArray())
    }

    fun iso6709(latLon: String): String {
        val (la, lo) = latLon.split(',').map { it.toDouble() }
        return String.format(java.util.Locale.ROOT, "%+08.4f%+09.4f/", la, lo)
    }
}
