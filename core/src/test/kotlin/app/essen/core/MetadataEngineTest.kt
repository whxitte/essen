package app.essen.core

import app.essen.core.io.FileSource
import app.essen.core.meta.Category
import app.essen.core.meta.CleanPlan
import app.essen.core.meta.EditKey
import app.essen.core.meta.MetadataEngine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class MetadataEngineTest {
    private val fixtures = File(javaClass.getResource("/fixtures/rich.jpg")!!.toURI()).parentFile
    private val tmp = kotlin.io.path.createTempDirectory("essen-test").toFile()
    private val all = listOf("rich.jpg", "rich.png", "rich.webp", "rich.heic", "rich.mp4", "rich.mov")

    private fun tool(vararg cmd: String): Pair<Int, String>? = try {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor() to out
    } catch (e: Exception) { null }

    private fun exif(f: File): JsonObject {
        val (_, out) = tool("exiftool", "-j", "-G1", "-a", "-u", f.path) ?: return JsonObject(emptyMap())
        return (Json.parseToJsonElement(out) as JsonArray)[0].jsonObject
    }

    private fun decodes(f: File): Boolean {
        val r = tool("ffmpeg", "-v", "error", "-i", f.path, "-f", "null", "-") ?: return true
        return r.first == 0 && r.second.isBlank()
    }

    private fun clean(name: String, plan: CleanPlan = CleanPlan.COMPLETE, edits: Map<EditKey, String> = emptyMap(), src: File = File(fixtures, name)): File {
        val out = File(tmp, "out-" + src.name)
        out.outputStream().use { MetadataEngine.apply(FileSource(src), it, plan, edits) }
        return out
    }

    private val forbidden = Regex("(?i)gps|serial|^.*:make$|model|artist|title|creatortool|digitalsource|keywords|city|thumbnailimage|copyright|datetimeoriginal|^.*:software$|comment")

    @Test fun `every fixture reports location and is not clean`() {
        for (n in all) {
            val r = MetadataEngine.inspect(FileSource(File(fixtures, n)))
            assertFalse(r.isClean, "$n should have metadata")
            assertTrue(Category.LOCATION in r.categories, "$n should report location; got ${r.categories}")
        }
    }

    @Test fun `AI markers are found in images and video`() {
        for (n in listOf("rich.jpg", "rich.png", "rich.webp", "rich.heic", "rich.mp4")) {
            val r = MetadataEngine.inspect(FileSource(File(fixtures, n)))
            assertTrue(r.aiMarkers.isNotEmpty(), "$n should report AI markers; blocks=${r.blocks.map { it.title }}")
        }
    }

    @Test fun `complete removal leaves nothing personal and the file still decodes`() {
        for (n in all) {
            val out = clean(n)
            assertTrue(decodes(out), "$n no longer decodes")
            val leftover = exif(out).keys.filter { k -> forbidden.containsMatchIn(k.substringAfter(':')) && !k.startsWith("File:") && !k.startsWith("System:") && !k.startsWith("ICC") }
            assertTrue(leftover.isEmpty(), "$n still has $leftover")
            val again = MetadataEngine.inspect(FileSource(out))
            assertTrue(again.isClean, "$n re-inspected still has ${again.blocks.filterNot { it.keepByDefault }.map { it.title }}")
        }
    }

    @Test fun `jpeg keeps orientation, color profile and identical image data`() {
        val out = clean("rich.jpg")
        val e = exif(out)
        assertEquals("Rotate 90 CW", e["IFD0:Orientation"]?.toString()?.trim('"'))
        assertTrue(e.keys.any { it.startsWith("ICC") }, "ICC profile should be kept")
        val a = File(fixtures, "rich.jpg").readBytes(); val b = out.readBytes()
        val sa = scanData(a); val sb = scanData(b)
        assertTrue(sa.contentEquals(sb), "compressed image data must be byte-identical")
    }

    @Test fun `strict removal drops orientation and color profile too`() {
        val out = clean("rich.jpg", CleanPlan(keepOrientation = false, keepColorProfile = false))
        val e = exif(out)
        assertFalse(e.keys.any { it.endsWith(":Orientation") || it.startsWith("ICC") }, "left: ${e.keys}")
    }

    private fun scanData(b: ByteArray): ByteArray {
        var i = 2
        while (i < b.size) {
            if ((b[i].toInt() and 0xFF) == 0xFF && (b[i + 1].toInt() and 0xFF) == 0xDA) return b.copyOfRange(i, b.size)
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            i += 2 + len
        }
        fail("no SOS")
    }

    @Test fun `manual removal of only GPS keeps the camera maker`() {
        val out = clean("rich.jpg", CleanPlan(complete = false, removeFields = setOf("exif:gps:*")))
        val e = exif(out)
        assertFalse(e.keys.any { it.startsWith("GPS:") }, "GPS left: ${e.keys.filter { it.contains("GPS") }}")
        assertEquals("TestCam", e["IFD0:Make"]?.toString()?.trim('"'))
    }

    @Test fun `manual removal of one XMP property`() {
        val out = clean("rich.jpg", CleanPlan(complete = false, removeFields = setOf("xmp:xmp:CreatorTool")))
        val e = exif(out)
        assertFalse(e.containsKey("XMP-xmp:CreatorTool"))
        assertTrue(e.containsKey("XMP-dc:Title"))
    }

    @Test fun `edits are written and readable by exiftool`() {
        val edits = mapOf(
            EditKey.TITLE to "Beach day", EditKey.AUTHOR to "Sam", EditKey.COPYRIGHT to "© Sam",
            EditKey.LOCATION to "12.5, -45.25", EditKey.DATE_TAKEN to "2025-01-02 03:04:05", EditKey.KEYWORDS to "sea, sand",
        )
        for (n in listOf("rich.jpg", "rich.png", "rich.webp", "rich.mp4", "rich.mov")) {
            val cleaned = clean(n)
            val renamed = File(tmp, "c-" + n).also { cleaned.copyTo(it, overwrite = true) }
            val out = clean(n, CleanPlan.NOTHING, edits, renamed)
            assertTrue(decodes(out), "$n no longer decodes after edit")
            val e = exif(out)
            val flat = e.entries.joinToString("\n") { "${it.key}=${it.value}" }
            assertTrue(flat.contains("Beach day"), "$n title missing:\n$flat")
            assertTrue(flat.contains("Sam"), "$n author missing:\n$flat")
            assertTrue(Regex("12[. ]").containsMatchIn(flat) && flat.contains("45"), "$n location missing:\n$flat")
        }
    }

    @Test fun `report counts and categories make sense for heic`() {
        val r = MetadataEngine.inspect(FileSource(File(fixtures, "rich.heic")))
        assertTrue(r.blocks.any { it.title == "EXIF" })
        assertTrue(r.blocks.any { it.title == "XMP" })
    }
}
