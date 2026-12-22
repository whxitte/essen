package app.essen.core.meta

import app.essen.core.io.u16be
import app.essen.core.io.u32be
import app.essen.core.io.u8

/** XMP packets: reading properties, removing chosen ones and adding new ones, all on the XML text. */
internal object Xmp {
    data class Prop(val ns: String, val name: String, val value: String)

    private val attr = Regex("""\s([A-Za-z][\w.-]*):([A-Za-z][\w.-]*)\s*=\s*"([^"]*)"""")
    private val element = Regex("""<(?!rdf:|x:|\?)([A-Za-z][\w.-]*):([A-Za-z][\w.-]*)(\s[^>]*?)?(/>|>(.*?)</\1:\2\s*>)""", RegexOption.DOT_MATCHES_ALL)
    private val descStart = Regex("""<rdf:Description\b[^>]*>""", RegexOption.DOT_MATCHES_ALL)
    private val tag = Regex("""<[^>]+>""")

    fun props(xml: String): List<Prop> {
        val out = mutableListOf<Prop>()
        for (d in descStart.findAll(xml)) {
            for (a in attr.findAll(d.value)) {
                val (ns, name, value) = a.destructured
                if (ns == "xmlns" || ns == "rdf" || ns == "xml") continue
                out += Prop(ns, name, unescape(value))
            }
        }
        for (m in element.findAll(xml)) {
            val ns = m.groupValues[1]; val name = m.groupValues[2]
            val inner = m.groupValues[5]
            val attrs = m.groupValues[3]
            val value = when {
                inner.contains("<rdf:li") -> Regex("""<rdf:li[^>]*>(.*?)</rdf:li>""", RegexOption.DOT_MATCHES_ALL)
                    .findAll(inner).map { clean(it.groupValues[1]) }.filter { it.isNotEmpty() }.joinToString(", ")
                inner.isNotEmpty() -> clean(inner)
                else -> attr.findAll(" $attrs").joinToString(", ") { "${it.groupValues[2]}=${it.groupValues[3]}" }
            }
            out += Prop(ns, name, unescape(value))
        }
        return out
    }

    private fun clean(s: String) = s.replace(tag, " ").replace(Regex("\\s+"), " ").trim()

    private fun unescape(s: String) =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    private fun escape(s: String) =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun category(p: Prop): Category {
        val key = "${p.ns}:${p.name}".lowercase()
        val v = p.value.lowercase()
        if (AiMarkers.textSignals(p.value).isNotEmpty() || "digitalsourcetype" in key && "algorithmic" in v) return Category.AI
        return when {
            "gps" in key || key in LOCATION_KEYS || "location" in key -> Category.LOCATION
            key.startsWith("dc:creator") || key.startsWith("dc:rights") || key.startsWith("xmprights") ||
                "author" in key || "owner" in key || "creatorcontact" in key || "credit" in key -> Category.PERSON
            "date" in key || "time" in key -> Category.TIME
            "serial" in key || key.startsWith("tiff:make") || key.startsWith("tiff:model") || key.startsWith("aux:lens") ||
                "documentid" in key || "instanceid" in key -> Category.DEVICE
            key.startsWith("xmp:creatortool") || key.startsWith("xmpmm:history") || key.startsWith("photoshop:history") ||
                key.startsWith("crs:") || key.startsWith("xmpmm:derivedfrom") -> Category.SOFTWARE
            key.startsWith("container:") || key.startsWith("gcamera:") || key.startsWith("gdepth:") || key.startsWith("gimage:") ||
                key.startsWith("hdrgainmap:") -> Category.THUMBNAIL
            key.startsWith("dc:") || key.startsWith("photoshop:headline") || key.startsWith("xmp:rating") ||
                key.startsWith("lr:") || key.startsWith("iptc4xmpcore:") -> Category.CONTENT
            key.startsWith("exif:") || key.startsWith("exifex:") || key.startsWith("aux:") -> Category.CAMERA
            else -> Category.TECHNICAL
        }
    }

    private val LOCATION_KEYS = setOf("photoshop:city", "photoshop:state", "photoshop:country", "iptc4xmpcore:countrycode")

    /** Removes the given properties (as "ns:name") from the packet. */
    fun remove(xml: String, names: Set<String>): String {
        var s = xml
        for (n in names) {
            val q = Regex.escape(n)
            s = s.replace(Regex("""\s$q\s*=\s*"[^"]*""""), "")
            s = s.replace(Regex("""<$q(\s[^>]*?)?/>""", RegexOption.DOT_MATCHES_ALL), "")
            s = s.replace(Regex("""<$q(\s[^>]*?)?>.*?</$q\s*>""", RegexOption.DOT_MATCHES_ALL), "")
        }
        return s
    }

    val NS = mapOf(
        "dc" to "http://purl.org/dc/elements/1.1/",
        "xmp" to "http://ns.adobe.com/xap/1.0/",
        "xmpRights" to "http://ns.adobe.com/xap/1.0/rights/",
        "photoshop" to "http://ns.adobe.com/photoshop/1.0/",
        "exif" to "http://ns.adobe.com/exif/1.0/",
    )

    /** XML for each edit, as (property, element body). */
    fun editElements(edits: Map<EditKey, String>): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        fun alt(v: String) = """<rdf:Alt><rdf:li xml:lang="x-default">${escape(v)}</rdf:li></rdf:Alt>"""
        for ((k, v) in edits) when (k) {
            EditKey.TITLE -> out += "dc:title" to alt(v)
            EditKey.DESCRIPTION -> out += "dc:description" to alt(v)
            EditKey.COPYRIGHT -> out += "dc:rights" to alt(v)
            EditKey.AUTHOR -> out += "dc:creator" to "<rdf:Seq><rdf:li>${escape(v)}</rdf:li></rdf:Seq>"
            EditKey.KEYWORDS -> out += "dc:subject" to "<rdf:Bag>" +
                v.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("") { "<rdf:li>${escape(it)}</rdf:li>" } + "</rdf:Bag>"
            EditKey.DATE_TAKEN -> out += "photoshop:DateCreated" to escape(v.replace(' ', 'T'))
            EditKey.SOFTWARE -> out += "xmp:CreatorTool" to escape(v)
            EditKey.RATING -> out += "xmp:Rating" to v
            EditKey.LOCATION -> {
                val (la, lo) = v.split(',').map { it.toDouble() }
                out += "exif:GPSLatitude" to gpsXmp(la, 'N', 'S')
                out += "exif:GPSLongitude" to gpsXmp(lo, 'E', 'W')
            }
        }
        return out
    }

    private fun gpsXmp(v: Double, pos: Char, neg: Char): String {
        val a = Math.abs(v); val d = a.toInt(); val m = (a - d) * 60
        return String.format(java.util.Locale.ROOT, "%d,%.6f%c", d, m, if (v >= 0) pos else neg)
    }

    /** Sets the edited properties in [xml] (replacing old values), or builds a new packet when [xml] is null. */
    fun applyEdits(xml: String?, edits: Map<EditKey, String>): String {
        val elems = editElements(edits)
        if (elems.isEmpty() && xml != null) return xml
        val names = elems.map { it.first }.toSet()
        val body = elems.joinToString("\n   ") { (n, v) -> "<$n>$v</$n>" }
        val nsDecl = elems.map { it.first.substringBefore(':') }.toSet().joinToString(" ") { """xmlns:$it="${NS.getValue(it)}"""" }
        if (xml == null || !xml.contains("<rdf:RDF")) {
            return """<?xpacket begin="﻿" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/">
 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
  <rdf:Description rdf:about="" $nsDecl>
   $body
  </rdf:Description>
 </rdf:RDF>
</x:xmpmeta>
<?xpacket end="w"?>"""
        }
        val stripped = remove(xml, names)
        val insert = """<rdf:Description rdf:about="" $nsDecl>
   $body
  </rdf:Description>
 """
        val at = stripped.indexOf("</rdf:RDF>")
        return stripped.substring(0, at) + insert + stripped.substring(at)
    }
}

/** IPTC-IIM records, found inside Photoshop "8BIM" resources. */
internal object Iptc {
    private val names = mapOf(
        5 to ("Object name" to Category.CONTENT), 25 to ("Keywords" to Category.CONTENT), 55 to ("Date created" to Category.TIME),
        60 to ("Time created" to Category.TIME), 62 to ("Digital creation date" to Category.TIME), 63 to ("Digital creation time" to Category.TIME),
        65 to ("Originating program" to Category.SOFTWARE), 80 to ("By-line (author)" to Category.PERSON),
        85 to ("By-line title" to Category.PERSON), 90 to ("City" to Category.LOCATION), 92 to ("Sub-location" to Category.LOCATION),
        95 to ("Province/State" to Category.LOCATION), 100 to ("Country code" to Category.LOCATION), 101 to ("Country" to Category.LOCATION),
        103 to ("Transmission reference" to Category.CONTENT), 105 to ("Headline" to Category.CONTENT), 110 to ("Credit" to Category.PERSON),
        115 to ("Source" to Category.PERSON), 116 to ("Copyright" to Category.PERSON), 118 to ("Contact" to Category.PERSON),
        120 to ("Caption" to Category.CONTENT), 122 to ("Caption writer" to Category.PERSON),
    )

    /** Photoshop image resources: (id, name, data). */
    fun resources(ps: ByteArray, start: Int): List<Triple<Int, String, ByteArray>> {
        val out = mutableListOf<Triple<Int, String, ByteArray>>()
        var p = start
        while (p + 12 <= ps.size && ps.u8(p) == '8'.code && ps.u8(p + 1) == 'B'.code) {
            val id = ps.u16be(p + 4)
            val nameLen = ps.u8(p + 6)
            var q = p + 7 + nameLen
            if ((nameLen + 1) and 1 == 1) q++
            if (q + 4 > ps.size) break
            val size = ps.u32be(q).toInt()
            q += 4
            if (size < 0 || q + size > ps.size) break
            out += Triple(id, String(ps, p + 7, nameLen, Charsets.ISO_8859_1), ps.copyOfRange(q, q + size))
            p = q + size + (size and 1)
        }
        return out
    }

    fun fields(prefix: String, iim: ByteArray): List<MetaField> {
        val out = mutableListOf<MetaField>()
        var p = 0
        while (p + 5 <= iim.size && iim.u8(p) == 0x1C) {
            val rec = iim.u8(p + 1); val ds = iim.u8(p + 2); val len = iim.u16be(p + 3)
            if (p + 5 + len > iim.size) break
            if (rec == 2 && ds != 0) {
                val (name, cat) = names[ds] ?: ("IPTC 2:$ds" to Category.CONTENT)
                out += MetaField("$prefix:$ds:${out.size}", name, String(iim, p + 5, len, Charsets.UTF_8).trim(), cat, removable = false)
            }
            p += 5 + len
        }
        return out
    }
}

internal object Icc {
    fun description(icc: ByteArray): String {
        if (icc.size < 132) return "Color profile"
        val n = icc.u32be(128).toInt().coerceAtMost(200)
        for (k in 0 until n) {
            val e = 132 + k * 12
            if (e + 12 > icc.size) break
            if (icc.copyOfRange(e, e + 4).toString(Charsets.ISO_8859_1) != "desc") continue
            val off = icc.u32be(e + 4).toInt(); val size = icc.u32be(e + 8).toInt()
            if (off < 0 || off + size > icc.size || size < 12) break
            val type = String(icc, off, 4, Charsets.ISO_8859_1)
            return when (type) {
                "desc" -> String(icc, off + 12, (icc.u32be(off + 8).toInt() - 1).coerceIn(0, size - 12), Charsets.ISO_8859_1).trim()
                "mluc" -> {
                    val len = icc.u32be(off + 20).toInt(); val o = icc.u32be(off + 24).toInt()
                    if (off + o + len <= icc.size) String(icc, off + o, len, Charsets.UTF_16BE).trim() else "Color profile"
                }
                else -> "Color profile"
            }
        }
        return "Color profile"
    }
}

/** Finds signs that a file was made or changed by generative AI, or carries Content Credentials (C2PA). */
object AiMarkers {
    private val known = listOf(
        "trainedAlgorithmicMedia" to "Marked as made by a trained AI model (IPTC Digital Source Type)",
        "compositeWithTrainedAlgorithmicMedia" to "Marked as partly made with AI (IPTC Digital Source Type)",
        "algorithmicMedia" to "Marked as computer-generated (IPTC Digital Source Type)",
        "c2pa" to "Content Credentials (C2PA) manifest",
        "OpenAI" to "Mentions OpenAI (ChatGPT / DALL·E)",
        "DALL-E" to "Mentions DALL·E", "DALL·E" to "Mentions DALL·E", "ChatGPT" to "Mentions ChatGPT",
        "Adobe Firefly" to "Mentions Adobe Firefly", "Midjourney" to "Mentions Midjourney",
        "Stable Diffusion" to "Mentions Stable Diffusion", "Imagen" to "Mentions Google Imagen", "Gemini" to "Mentions Google Gemini",
        "SynthID" to "Mentions SynthID", "Made with AI" to "\"Made with AI\" label", "Generative" to "Mentions generative tools",
        "ComfyUI" to "Mentions ComfyUI", "Microsoft Designer" to "Mentions Microsoft Designer", "Bing Image Creator" to "Mentions Bing Image Creator",
        "Grok" to "Mentions Grok", "Flux" to "Mentions Flux", "Sora" to "Mentions Sora", "Runway" to "Mentions Runway", "Veo" to "Mentions Google Veo",
    )

    /** Signals found in readable text (a field value). */
    fun textSignals(text: String): List<String> = known.filter { (k, _) ->
        if (k.length <= 5) Regex("""\b${Regex.escape(k)}\b""").containsMatchIn(text) else text.contains(k, ignoreCase = true)
    }.map { it.second }.distinct()

    /** Signals found anywhere in raw bytes (C2PA manifests are binary CBOR). */
    fun byteSignals(bytes: ByteArray): List<String> = textSignals(String(bytes, Charsets.ISO_8859_1))

    /** The "claim_generator" string of a C2PA manifest, e.g. "ChatGPT" or "Adobe_Photoshop/26.0". */
    fun claimGenerator(bytes: ByteArray): String? {
        val s = String(bytes, Charsets.ISO_8859_1)
        val i = s.indexOf("claim_generator")
        if (i < 0) return null
        var p = i + "claim_generator".length
        if (s.startsWith("_info", p)) return null
        if (p >= bytes.size) return null
        val head = bytes.u8(p)
        if (head shr 5 != 3) return null // CBOR text string
        val small = head and 0x1F
        val (len, start) = when {
            small < 24 -> small to p + 1
            small == 24 && p + 1 < bytes.size -> bytes.u8(p + 1) to p + 2
            small == 25 && p + 2 < bytes.size -> bytes.u16be(p + 1) to p + 3
            else -> return null
        }
        if (start + len > bytes.size) return null
        return String(bytes, start, len, Charsets.UTF_8).take(120)
    }

    /** A readable summary for a C2PA/JUMBF block. */
    fun describeC2pa(bytes: ByteArray): String {
        val gen = claimGenerator(bytes)
        val extra = byteSignals(bytes).filterNot { it.startsWith("Content Credentials") }
        return buildString {
            append("Content Credentials manifest")
            if (gen != null) append(" from \"").append(gen).append('"')
            if (extra.isNotEmpty()) append(" · ").append(extra.joinToString("; "))
        }
    }
}
