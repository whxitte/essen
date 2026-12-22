package app.essen.core.meta

import app.essen.core.io.Buf
import app.essen.core.io.ByteSource
import app.essen.core.io.FormatException
import app.essen.core.io.ascii
import app.essen.core.io.copyExactly
import app.essen.core.io.putU32be
import app.essen.core.io.putU64be
import app.essen.core.io.readExactly
import app.essen.core.io.u32be
import app.essen.core.io.u64be
import java.io.InputStream
import java.io.OutputStream

/** MP4 / MOV metadata. The moov box is edited in memory; media data is streamed through untouched. */
internal object Mp4 {
    class Top(val type: String, val offset: Long, val header: Int, val size: Long, val uuid: ByteArray?, var payload: ByteArray? = null)

    private const val LOAD_LIMIT = 64L shl 20

    fun scan(src: ByteSource): List<Top> = src.open().use { inp ->
        val tops = mutableListOf<Top>()
        var pos = 0L
        val total = src.size
        while (pos + 8 <= total) {
            val h = inp.readExactly(8)
            var size = h.u32be(0)
            val type = h.ascii(4, 4)
            var header = 8
            if (size == 1L) { size = inp.readExactly(8).u64be(0); header = 16 }
            if (size == 0L) size = total - pos
            if (size < header || pos + size > total) {
                if (tops.isEmpty()) throw FormatException("Not an MP4/MOV file")
                break // trailing garbage: copied as is
            }
            var uuid: ByteArray? = null
            if (type == "uuid" && size >= header + 16) { uuid = inp.readExactly(16); header += 16 }
            val t = Top(type, pos, header, size, uuid)
            val payloadLen = size - header
            val load = type == "moov" || ((type in setOf("uuid", "udta", "meta", "free", "skip")) && payloadLen <= LOAD_LIMIT)
            if (load) {
                if (payloadLen > Int.MAX_VALUE - 64) throw FormatException("Metadata box too large")
                t.payload = inp.readExactly(payloadLen.toInt())
            } else skipFully(inp, payloadLen)
            tops += t
            pos += size
        }
        if (tops.none { it.type == "moov" }) throw FormatException("MP4/MOV without a movie header (moov)")
        tops
    }

    private fun skipFully(inp: InputStream, n: Long) {
        var left = n
        val scratch = ByteArray(8192)
        while (left > 0) {
            val s = inp.skip(left)
            if (s > 0) { left -= s; continue }
            val r = inp.read(scratch, 0, minOf(scratch.size.toLong(), left).toInt())
            if (r < 0) throw FormatException("File ended early")
            left -= r
        }
    }

    fun moovOf(tops: List<Top>): Node {
        val m = tops.first { it.type == "moov" }
        val (kids, tail) = Bmff.parseChildren(m.payload!!, 0, m.payload!!.size, "moov")
        return Node("moov", children = kids, tail = tail)
    }

    fun inspect(src: ByteSource): List<MetaBlock> = blocks(scan(src))

    private fun traks(moov: Node) = moov.children!!.withIndex().filter { it.value.type == "trak" }

    fun blocks(tops: List<Top>): List<MetaBlock> {
        val moov = moovOf(tops)
        val blocks = mutableListOf<MetaBlock>()

        moov.child("udta")?.let { udta ->
            val fields = mutableListOf<MetaField>()
            udta.children!!.forEachIndexed { i, c ->
                when (c.type) {
                    "meta" -> c.child("ilst")?.children?.forEachIndexed { k, item ->
                        val (label, cat) = Bmff.describeKey(item.type)
                        val v = Bmff.itemValue(item)
                        fields += MetaField("mp4:udta:ilst:$k", label, v, if (AiMarkers.textSignals(v).isNotEmpty()) Category.AI else cat)
                    }
                    "XMP_" -> {
                        val props = Xmp.props(String(c.data ?: ByteArray(0), Charsets.UTF_8))
                        fields += MetaField("mp4:udta:$i", "XMP packet", "${props.size} properties", Jpeg.worst(
                            props.map { MetaField("", "", it.value, Xmp.category(it)) }, Category.CONTENT))
                        props.forEach { p -> fields += MetaField("mp4:udta:$i:${p.ns}:${p.name}", "${p.ns}:${p.name}", p.value.take(300), Xmp.category(p), removable = false) }
                    }
                    else -> {
                        val (label, cat) = Bmff.describeKey(c.type)
                        val v = Bmff.qtText(c) ?: "${c.data?.size ?: c.payloadSize()} bytes"
                        fields += MetaField("mp4:udta:$i", label, v, if (AiMarkers.textSignals(v).isNotEmpty()) Category.AI else cat)
                    }
                }
            }
            if (fields.isNotEmpty() || udta.payloadSize() > 4)
                blocks += MetaBlock("mp4:udta", "User data (udta)", Jpeg.worst(fields, Category.CONTENT), udta.size(), fields, fieldLevel = true)
        }

        moov.child("meta")?.let { meta ->
            val keys = Bmff.keys(meta.child("keys"))
            val fields = meta.child("ilst")?.children?.mapIndexed { k, item ->
                val idx = item.type.toByteArray(Charsets.ISO_8859_1).let { if (it.size == 4) it.u32be(0).toInt() else 0 }
                val key = keys.getOrNull(idx - 1) ?: item.type
                val (label, cat) = Bmff.describeKey(key)
                val v = Bmff.itemValue(item)
                MetaField("mp4:meta:$k", label, v, if (AiMarkers.textSignals(v).isNotEmpty()) Category.AI else cat)
            } ?: emptyList()
            blocks += MetaBlock("mp4:meta", "QuickTime metadata", Jpeg.worst(fields, Category.CONTENT), meta.size(), fields, fieldLevel = true)
        }

        moov.children!!.forEachIndexed { i, c -> if (c.type == "uuid") blocks += uuidBlock("mp4:moovuuid:$i", c.uuid, c.data, c.size()) }

        val trakMeta = mutableListOf<MetaField>()
        var trakMetaSize = 0L
        traks(moov).forEach { (i, t) ->
            listOfNotNull(t.child("udta"), t.child("meta")).forEach { m ->
                trakMetaSize += m.size()
                m.children?.forEach { c ->
                    val (label, cat) = Bmff.describeKey(c.type)
                    trakMeta += MetaField("mp4:trakmeta:$i:${c.type}", label, Bmff.qtText(c) ?: "${c.payloadSize()} bytes", cat, removable = false)
                }
            }
            val handler = Bmff.handler(t)
            if (handler == "meta" || handler == "mdta" || handler == "camm") {
                val fmt = Bmff.sampleFormat(t) ?: "?"
                val gps = fmt in setOf("gpmd", "camm") || handler == "camm"
                blocks += MetaBlock("mp4:trak:$i", "Timed metadata track ($fmt)", if (gps) Category.LOCATION else Category.DEVICE, t.size(),
                    note = if (gps) "Sensor data recorded with the video, including GPS position over time." else
                        "Data recorded alongside the video by the camera or phone (e.g. focus, motion, Live Photo info).")
            }
        }
        if (trakMetaSize > 0) blocks += MetaBlock("mp4:trakmeta", "Track metadata", Jpeg.worst(trakMeta, Category.CONTENT), trakMetaSize, trakMeta)

        val names = mutableListOf<MetaField>()
        traks(moov).forEachIndexed { n, (i, t) ->
            t.path("mdia", "hdlr")?.let { h -> Bmff.handlerName(h)?.let { names += MetaField("mp4:names:h$i", "Track ${n + 1} handler", it, Category.DEVICE, false) } }
            t.path("mdia", "minf", "stbl", "stsd")?.let { s ->
                if (Bmff.handler(t) == "vide") Bmff.compressorName(s)?.let { names += MetaField("mp4:names:c$i", "Track ${n + 1} encoder name", it, Category.DEVICE, false) }
            }
        }
        if (names.isNotEmpty()) blocks += MetaBlock("mp4:names", "Encoder & handler names", Category.DEVICE, 0, names,
            note = "Names written by the recording device or app, e.g. \"GoPro AVC encoder\".")

        val created = moov.child("mvhd")?.let { Bmff.mp4Time(Bmff.creationTime(it)) }
        if (created != null) blocks += MetaBlock("mp4:times", "Recording timestamps", Category.TIME, 0,
            listOf(MetaField("mp4:times:c", "Created", created, Category.TIME, false)),
            note = "Creation and modification times in the movie and track headers.")

        tops.forEachIndexed { i, t ->
            val id = "mp4:top:$i"
            when (t.type) {
                "uuid" -> blocks += uuidBlock(id, t.uuid, t.payload, t.size)
                "udta", "meta" -> blocks += MetaBlock(id, "File-level ${t.type}", Category.CONTENT, t.size,
                    note = "Metadata stored outside the movie header.")
                "free", "skip" -> if (t.size - t.header > 64 && t.payload?.any { it.toInt() != 0 } != false) blocks += MetaBlock(id, "Free space (${t.size - t.header} bytes)", Category.TECHNICAL, t.size,
                    note = "Unused space; it can hold leftovers of earlier versions of the file. Cleaning fills it with zeros.")
            }
        }
        return blocks
    }

    private fun uuidBlock(id: String, uuid: ByteArray?, data: ByteArray?, size: Long): MetaBlock = when {
        uuid != null && uuid.contentEquals(Bmff.XMP_UUID) && data != null ->
            Jpeg.xmpBlock(id, String(data, Charsets.UTF_8), size).copy(id = id, fieldLevel = false)
        uuid != null && uuid.contentEquals(Bmff.C2PA_UUID) -> MetaBlock(id, "Content Credentials (C2PA)", Category.AI, size,
            listOf(MetaField("$id:m", "Manifest", data?.let { AiMarkers.describeC2pa(it) } ?: "Present", Category.AI, false)))
        else -> MetaBlock(id, "Maker data (uuid ${uuid?.joinToString("") { "%02x".format(it) }?.take(8) ?: "?"})", Category.DEVICE, size,
            note = "Data a camera or app stored for itself, often model and serial numbers.")
    }

    fun apply(src: ByteSource, plan: CleanPlan, edits: Map<EditKey, String>, out: OutputStream): CleanResult {
        val tops = scan(src)
        val blocks = blocks(tops)
        val removed = blocks.filter { plan.removesBlock(it) }.map { it.id }.toSet()
        val notes = mutableListOf<String>()
        val moovTop = tops.first { it.type == "moov" }
        val moov = moovOf(tops)
        val kids = moov.children!!

        // Whole boxes inside moov
        val trakIdx = removed.filter { it.startsWith("mp4:trak:") }.mapNotNull { it.substringAfterLast(':').toIntOrNull() }.toSet()
        val uuidIdx = removed.filter { it.startsWith("mp4:moovuuid:") }.mapNotNull { it.substringAfterLast(':').toIntOrNull() }.toSet()
        val newKids = kids.withIndex().filterNot { (i, c) ->
            i in trakIdx || i in uuidIdx || (c.type == "udta" && "mp4:udta" in removed) || (c.type == "meta" && "mp4:meta" in removed) ||
                (plan.complete && (c.type == "free" || c.type == "skip"))
        }.map { it.value }.toMutableList()
        moov.children = newKids

        // Single fields
        moov.child("udta")?.let { udta ->
            val ilstIdx = plan.removeFields.filter { it.startsWith("mp4:udta:ilst:") }.mapNotNull { it.substringAfterLast(':').toIntOrNull() }.toSet()
            val childIdx = plan.removeFields.filter { Regex("""mp4:udta:\d+""").matches(it) }.mapNotNull { it.substringAfterLast(':').toIntOrNull() }.toSet()
            udta.child("meta")?.child("ilst")?.let { il -> il.children = il.children!!.filterIndexed { k, _ -> k !in ilstIdx }.toMutableList() }
            udta.children = udta.children!!.filterIndexed { i, _ -> i !in childIdx }.toMutableList()
        }
        moov.child("meta")?.child("ilst")?.let { il ->
            val idx = plan.removeFields.filter { it.startsWith("mp4:meta:") }.mapNotNull { it.substringAfterLast(':').toIntOrNull() }.toSet()
            il.children = il.children!!.filterIndexed { k, _ -> k !in idx }.toMutableList()
        }
        if ("mp4:trakmeta" in removed) moov.children!!.filter { it.type == "trak" }.forEach { t ->
            t.children = t.children!!.filterNot { it.type == "udta" || it.type == "meta" }.toMutableList()
        }
        if ("mp4:names" in removed) moov.children!!.filter { it.type == "trak" }.forEach { t ->
            t.path("mdia", "hdlr")?.let { h -> h.data?.let { d -> if (d.size > 24) h.data = d.copyOf(25).also { it[24] = 0 } } }
            if (Bmff.handler(t) == "vide") t.path("mdia", "minf", "stbl", "stsd")?.data?.let { d ->
                val at = 8 + 50
                if (d.size >= at + 32) for (k in at until at + 32) d[k] = 0
            }
        }
        if ("mp4:times" in removed) moov.walk({ n, _ -> if (n.type in setOf("mvhd", "tkhd", "mdhd")) Bmff.zeroTimes(n) })

        val fragmented = tops.any { it.type == "moof" } || moov.child("mvex") != null
        if (edits.isNotEmpty()) {
            if (fragmented) notes += "This video is stored in fragments; new metadata was not written."
            else applyEdits(moov, edits)
        }

        // Drop empty containers left behind
        moov.child("udta")?.let { u -> if (u.children!!.all { it.type == "meta" && it.child("ilst")?.children?.isEmpty() == true }) moov.children!!.remove(u) }

        var newMoov = moov.toBytes()
        val oldSize = moovTop.size
        val delta = newMoov.size - oldSize
        if (delta != 0L) {
            if (fragmented) {
                val gap = -delta
                if (gap >= 8) {
                    moov.children!!.add(Node("free", data = ByteArray((gap - 8).toInt())))
                    newMoov = moov.toBytes()
                } else {
                    notes += "Could not resize the header of this fragmented video; it was left as it was."
                    newMoov = Node("moov", children = moovOf(tops).children).toBytes()
                }
            } else {
                val oldEnd = moovTop.offset + oldSize
                shiftOffsets(newMoov, oldEnd, delta)
            }
        }

        val blankTops = tops.withIndex().filter { (i, _) -> "mp4:top:$i" in removed }.map { it.value }.toSet()
        var written = 0L
        src.open().use { inp ->
            for (t in tops) {
                when {
                    t.type == "moov" -> { skipFully(inp, t.size); out.write(newMoov); written += newMoov.size }
                    t in blankTops -> {
                        skipFully(inp, t.size)
                        val h = Buf()
                        val base = t.header - (if (t.uuid != null) 16 else 0)
                        if (base == 16) h.u32(1).ascii("free").u64(t.size) else h.u32(t.size).ascii("free")
                        out.write(h.toByteArray())
                        writeZeros(out, t.size - h.size)
                        written += t.size
                    }
                    else -> { inp.copyExactly(out, t.size); written += t.size }
                }
            }
            val rest = inp.copyTo(out)
            written += rest
        }
        return CleanResult(removed.size, (src.size - written).coerceAtLeast(0), notes)
    }

    private fun writeZeros(out: OutputStream, n: Long) {
        val z = ByteArray(65536)
        var left = n
        while (left > 0) { val k = minOf(left, z.size.toLong()).toInt(); out.write(z, 0, k); left -= k }
    }

    /** Moves every chunk offset that points past the old end of moov by [delta]. Works on serialised moov bytes. */
    private fun shiftOffsets(moov: ByteArray, oldEnd: Long, delta: Long) {
        fun walk(from: Int, to: Int) {
            var p = from
            while (p + 8 <= to) {
                var size = moov.u32be(p)
                val type = moov.ascii(p + 4, 4)
                var h = 8
                if (size == 1L) { size = moov.u64be(p + 8); h = 16 }
                if (size < h || p + size > to) return
                val s = size.toInt()
                when (type) {
                    "trak", "mdia", "minf", "stbl" -> walk(p + h, p + s)
                    "stco" -> {
                        val n = moov.u32be(p + h + 4).toInt()
                        for (k in 0 until n) {
                            val at = p + h + 8 + k * 4
                            if (at + 4 > p + s) break
                            val v = moov.u32be(at)
                            if (v >= oldEnd) putU32be(moov, at, v + delta)
                        }
                    }
                    "co64" -> {
                        val n = moov.u32be(p + h + 4).toInt()
                        for (k in 0 until n) {
                            val at = p + h + 8 + k * 8
                            if (at + 8 > p + s) break
                            val v = moov.u64be(at)
                            if (v >= oldEnd) putU64be(moov, at, v + delta)
                        }
                    }
                }
                p += s
            }
        }
        walk(8, moov.size)
    }

    private fun applyEdits(moov: Node, edits: Map<EditKey, String>) {
        val udta = moov.child("udta") ?: Node("udta", children = mutableListOf()).also { moov.children!!.add(it) }
        var meta = udta.child("meta")
        if (meta == null) {
            val hdlr = Node("hdlr", data = Buf().u32(0).u32(0).ascii("mdir").ascii("appl").u32(0).u32(0).u8(0).toByteArray())
            meta = Node("meta", vf = ByteArray(4), children = mutableListOf(hdlr, Node("ilst", children = mutableListOf())))
            udta.children!!.add(0, meta)
        }
        val ilst = meta.child("ilst") ?: Node("ilst", children = mutableListOf()).also { meta.children!!.add(it) }
        fun set(code: String, value: String) {
            ilst.children!!.removeAll { it.type == code }
            ilst.children!!.add(Node(code, children = mutableListOf(Bmff.textData(value))))
        }
        for ((k, v) in edits) when (k) {
            EditKey.TITLE -> set("©nam", v)
            EditKey.AUTHOR -> set("©ART", v)
            EditKey.DESCRIPTION -> { set("©des", v); set("©cmt", v) }
            EditKey.COPYRIGHT -> set("cprt", v)
            EditKey.DATE_TAKEN -> set("©day", v.replace(' ', 'T'))
            EditKey.SOFTWARE -> set("©too", v)
            EditKey.KEYWORDS -> set("keyw", v)
            EditKey.RATING -> set("rate", v)
            EditKey.LOCATION -> {
                udta.children!!.removeAll { it.type == "©xyz" }
                udta.children!!.add(Bmff.qtTextAtom("©xyz", Bmff.iso6709(v)))
            }
        }
    }
}
