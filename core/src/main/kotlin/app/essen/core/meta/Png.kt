package app.essen.core.meta

import app.essen.core.io.Buf
import app.essen.core.io.FormatException
import app.essen.core.io.ascii
import app.essen.core.io.u32be
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Inflater

/** PNG metadata lives in ancillary chunks; the picture is in IHDR/PLTE/IDAT, which are never touched. */
internal object Png {
    val SIG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A)

    /** Chunks that change how the picture looks or plays (APNG). Always kept. */
    private val RENDER = setOf("IHDR", "PLTE", "IDAT", "IEND", "tRNS", "gAMA", "cHRM", "sRGB", "sBIT", "bKGD", "pHYs",
        "hIST", "sPLT", "acTL", "fcTL", "fdAT", "cICP", "mDCV", "cLLI")

    class Chunk(val type: String, val start: Int, val dataStart: Int, val length: Int) {
        val end get() = dataStart + length + 4
        fun data(b: ByteArray) = b.copyOfRange(dataStart, dataStart + length)
    }

    fun parse(b: ByteArray): List<Chunk> {
        if (b.size < 8 || !b.copyOfRange(0, 8).contentEquals(SIG)) throw FormatException("Not a PNG")
        val out = mutableListOf<Chunk>()
        var p = 8
        while (p + 12 <= b.size) {
            val len = b.u32be(p)
            if (len > b.size - p - 12) throw FormatException("Damaged PNG chunk")
            val c = Chunk(b.ascii(p + 4, 4), p, p + 8, len.toInt())
            out += c
            p = c.end
            if (c.type == "IEND") break
        }
        return out
    }

    class TextChunk(val keyword: String, val text: String)

    fun text(c: Chunk, b: ByteArray): TextChunk? = runCatching {
        val d = c.data(b)
        val z = d.indexOf(0)
        if (z <= 0) return null
        val key = String(d, 0, z, Charsets.ISO_8859_1)
        when (c.type) {
            "tEXt" -> TextChunk(key, String(d, z + 1, d.size - z - 1, Charsets.ISO_8859_1))
            "zTXt" -> TextChunk(key, String(inflate(d.copyOfRange(z + 2, d.size)), Charsets.ISO_8859_1))
            "iTXt" -> {
                val compressed = d[z + 1].toInt() != 0
                var p = z + 3
                val langEnd = d.indexOf(0, p); p = langEnd + 1
                val transEnd = d.indexOf(0, p); p = transEnd + 1
                val body = d.copyOfRange(p, d.size)
                TextChunk(key, String(if (compressed) inflate(body) else body, Charsets.UTF_8))
            }
            else -> null
        }
    }.getOrNull()

    private fun ByteArray.indexOf(v: Int, from: Int = 0): Int {
        for (i in from until size) if (this[i].toInt() == v) return i
        return size
    }

    private fun inflate(d: ByteArray): ByteArray {
        val inf = Inflater()
        inf.setInput(d)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var guard = 0
        while (!inf.finished() && guard++ < 100_000) {
            val n = inf.inflate(buf)
            if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
            out.write(buf, 0, n)
            if (out.size() > 32 shl 20) break
        }
        inf.end()
        return out.toByteArray()
    }

    private fun isXmp(t: TextChunk?) = t?.keyword == "XML:com.adobe.xmp"

    fun inspect(b: ByteArray): List<MetaBlock> {
        val chunks = parse(b)
        val blocks = mutableListOf<MetaBlock>()
        chunks.forEachIndexed { i, c ->
            val id = "png:$i"
            val size = (c.end - c.start).toLong()
            when {
                c.type in RENDER -> Unit
                c.type == "iCCP" -> {
                    val name = String(c.data(b), 0, c.data(b).indexOf(0).coerceAtMost(79), Charsets.ISO_8859_1)
                    blocks += MetaBlock(id, "Color profile: $name", Category.COLOR, size, keepByDefault = true,
                        note = "Keeps colors accurate. Rarely personal.")
                }
                c.type == "eXIf" -> {
                    val d = c.data(b).let { if (it.size > 6 && it.ascii(0, 4) == "Exif") it.copyOfRange(6, it.size) else it }
                    val fields = runCatching { ExifReader.fields("exif", ExifData.parse(d)) }.getOrElse { emptyList() }
                    blocks += Jpeg.exifBlock(fields, size)
                }
                c.type == "tIME" -> blocks += MetaBlock(id, "Last-modified time", Category.TIME, size,
                    listOf(MetaField("$id:t", "Modified", time(c.data(b)), Category.TIME, removable = false)))
                c.type == "caBX" -> blocks += MetaBlock(id, "Content Credentials (C2PA)", Category.AI, size,
                    listOf(MetaField("$id:m", "Manifest", AiMarkers.describeC2pa(c.data(b)), Category.AI, removable = false)))
                c.type in setOf("tEXt", "zTXt", "iTXt") -> {
                    val t = text(c, b)
                    if (isXmp(t)) blocks += Jpeg.xmpBlock("xmp", t!!.text, size)
                    else {
                        val key = t?.keyword ?: "?"
                        val cat = textCategory(key, t?.text ?: "")
                        val label = when (key.lowercase()) {
                            "parameters" -> "AI generation settings (prompt)"
                            "prompt", "workflow" -> "AI workflow ($key)"
                            else -> "Text: $key"
                        }
                        blocks += MetaBlock(id, label, cat, size,
                            listOf(MetaField("$id:v", key, (t?.text ?: "").take(400), cat, removable = false)))
                    }
                }
                else -> blocks += MetaBlock(id, "Extra data chunk \"${c.type}\"", Category.TECHNICAL, size,
                    note = "Not needed to show the picture.")
            }
        }
        return blocks
    }

    private fun textCategory(key: String, text: String): Category {
        val k = key.lowercase()
        return when {
            k in setOf("parameters", "prompt", "workflow", "negative_prompt", "sd-metadata", "invokeai_metadata", "dream") ||
                AiMarkers.textSignals(text).isNotEmpty() -> Category.AI
            k in setOf("author", "copyright", "disclaimer") -> Category.PERSON
            k in setOf("creation time", "date") -> Category.TIME
            k in setOf("software", "source") -> Category.SOFTWARE
            k in setOf("title", "description", "comment", "warning") -> Category.CONTENT
            k.contains("gps") || k.contains("location") -> Category.LOCATION
            else -> Category.CONTENT
        }
    }

    private fun time(d: ByteArray): String = if (d.size < 7) "?" else
        "%04d-%02d-%02d %02d:%02d:%02d".format(((d[0].toInt() and 0xFF) shl 8) or (d[1].toInt() and 0xFF),
            d[2].toInt(), d[3].toInt(), d[4].toInt(), d[5].toInt(), d[6].toInt())

    fun apply(b: ByteArray, plan: CleanPlan, edits: Map<EditKey, String>, out: OutputStream): CleanResult {
        val chunks = parse(b)
        val blocks = inspect(b)
        val removed = blocks.filter { plan.removesBlock(it) }.map { it.id }.toSet()
        val notes = mutableListOf<String>()

        val exifChunk = chunks.firstOrNull { it.type == "eXIf" }
        val xmpChunk = chunks.firstOrNull { it.type in setOf("iTXt", "tEXt", "zTXt") && isXmp(text(it, b)) }
        val exifIn = exifChunk?.data(b)?.let { if (it.size > 6 && it.ascii(0, 4) == "Exif") it.copyOfRange(6, it.size) else it }
        val exifOut = ExifEdits.output(exifIn, "exif" in removed, plan, edits, notes)
        val xmpOut = Jpeg.xmpOutput(xmpChunk?.let { text(it, b)?.text }, "xmp" in removed, plan, edits)
        val editedKeys = textKeys(edits).keys.map { it.lowercase() }.toSet()

        val w = Buf()
        w.bytes(SIG)
        var wroteMeta = false
        chunks.forEachIndexed { i, c ->
            if (c.type == "IDAT" && !wroteMeta) {
                wroteMeta = true
                if (exifOut != null) chunk(w, "eXIf", exifOut)
                if (xmpOut != null) chunk(w, "iTXt", itxt("XML:com.adobe.xmp", xmpOut))
                for ((k, v) in textKeys(edits)) chunk(w, "iTXt", itxt(k, v))
            }
            val skip = when {
                c === exifChunk || c === xmpChunk -> true
                c.type == "eXIf" -> true
                c.type in setOf("tEXt", "zTXt", "iTXt") && text(c, b)?.keyword?.lowercase() in editedKeys -> true
                c.type in RENDER -> false
                else -> "png:$i" in removed
            }
            if (!skip) w.bytes(b, c.start, c.end - c.start)
        }
        val bytes = w.toByteArray()
        out.write(bytes)
        return CleanResult(removed.size, (b.size - bytes.size).toLong().coerceAtLeast(0), notes)
    }

    /** Standard PNG text keywords for the edits. */
    private fun textKeys(edits: Map<EditKey, String>): Map<String, String> = buildMap {
        edits[EditKey.TITLE]?.let { put("Title", it) }
        edits[EditKey.AUTHOR]?.let { put("Author", it) }
        edits[EditKey.DESCRIPTION]?.let { put("Description", it) }
        edits[EditKey.COPYRIGHT]?.let { put("Copyright", it) }
        edits[EditKey.SOFTWARE]?.let { put("Software", it) }
        edits[EditKey.DATE_TAKEN]?.let { put("Creation Time", it) }
    }

    private fun itxt(key: String, text: String): ByteArray =
        Buf().ascii(key).u8(0).u8(0).u8(0).u8(0).u8(0).utf8(text).toByteArray()

    fun chunk(w: Buf, type: String, data: ByteArray) {
        val crc = CRC32()
        val t = type.toByteArray(Charsets.ISO_8859_1)
        crc.update(t); crc.update(data)
        w.u32(data.size.toLong()).bytes(t).bytes(data).u32(crc.value)
    }

    fun exifAndXmp(b: ByteArray): Pair<ByteArray?, String?> = runCatching {
        val chunks = parse(b)
        val e = chunks.firstOrNull { it.type == "eXIf" }?.data(b)?.let { if (it.size > 6 && it.ascii(0, 4) == "Exif") it.copyOfRange(6, it.size) else it }
        val x = chunks.firstNotNullOfOrNull { c -> if (c.type in setOf("iTXt", "tEXt", "zTXt")) text(c, b)?.takeIf { isXmp(it) }?.text else null }
        e to x
    }.getOrDefault(null to null)

    fun orientation(b: ByteArray): Int? = runCatching {
        val c = parse(b).firstOrNull { it.type == "eXIf" } ?: return null
        val d = c.data(b).let { if (it.size > 6 && it.ascii(0, 4) == "Exif") it.copyOfRange(6, it.size) else it }
        ExifData.parse(d).orientation()
    }.getOrNull()
}
