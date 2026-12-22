package app.essen.core.io

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Thrown when a file does not follow its own format closely enough to be edited safely. */
class FormatException(message: String) : Exception(message)

/** Something that can be opened more than once: a file on desktop, a content Uri on Android. */
interface ByteSource {
    val name: String
    val size: Long
    fun open(): InputStream
    fun readAll(): ByteArray = open().use { it.readBytes() }
}

class FileSource(val file: java.io.File) : ByteSource {
    override val name: String get() = file.name
    override val size: Long get() = file.length()
    override fun open(): InputStream = file.inputStream().buffered()
}

class ArraySource(override val name: String, private val bytes: ByteArray) : ByteSource {
    override val size: Long get() = bytes.size.toLong()
    override fun open(): InputStream = bytes.inputStream()
    override fun readAll(): ByteArray = bytes
}

internal fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
internal fun ByteArray.u16be(i: Int): Int = (u8(i) shl 8) or u8(i + 1)
internal fun ByteArray.u16le(i: Int): Int = u8(i) or (u8(i + 1) shl 8)
internal fun ByteArray.u32be(i: Int): Long =
    (u8(i).toLong() shl 24) or (u8(i + 1).toLong() shl 16) or (u8(i + 2).toLong() shl 8) or u8(i + 3).toLong()
internal fun ByteArray.u32le(i: Int): Long =
    u8(i).toLong() or (u8(i + 1).toLong() shl 8) or (u8(i + 2).toLong() shl 16) or (u8(i + 3).toLong() shl 24)
internal fun ByteArray.u64be(i: Int): Long = (u32be(i) shl 32) or u32be(i + 4)
internal fun ByteArray.ascii(i: Int, n: Int): String =
    String(this, i, n.coerceAtMost(size - i).coerceAtLeast(0), Charsets.ISO_8859_1)
internal fun ByteArray.startsWith(prefix: ByteArray, at: Int = 0): Boolean {
    if (at < 0 || at + prefix.size > size) return false
    for (k in prefix.indices) if (this[at + k] != prefix[k]) return false
    return true
}
internal fun ByteArray.indexOf(needle: ByteArray, from: Int = 0): Int {
    if (needle.isEmpty()) return from
    outer@ for (i in from..size - needle.size) {
        for (k in needle.indices) if (this[i + k] != needle[k]) continue@outer
        return i
    }
    return -1
}

internal fun putU32be(b: ByteArray, i: Int, v: Long) {
    b[i] = (v ushr 24).toByte(); b[i + 1] = (v ushr 16).toByte(); b[i + 2] = (v ushr 8).toByte(); b[i + 3] = v.toByte()
}
internal fun putU64be(b: ByteArray, i: Int, v: Long) {
    putU32be(b, i, v ushr 32); putU32be(b, i + 4, v and 0xFFFFFFFFL)
}

/** Growable byte buffer with endian-aware writers. */
internal class Buf(var bigEndian: Boolean = true) {
    private val out = ByteArrayOutputStream()
    val size: Int get() = out.size()
    fun u8(v: Int) = apply { out.write(v and 0xFF) }
    fun u16(v: Int) = apply {
        if (bigEndian) { u8(v ushr 8); u8(v) } else { u8(v); u8(v ushr 8) }
    }
    fun u32(v: Long) = apply {
        if (bigEndian) { u8((v ushr 24).toInt()); u8((v ushr 16).toInt()); u8((v ushr 8).toInt()); u8(v.toInt()) }
        else { u8(v.toInt()); u8((v ushr 8).toInt()); u8((v ushr 16).toInt()); u8((v ushr 24).toInt()) }
    }
    fun u64(v: Long) = apply { if (bigEndian) { u32(v ushr 32); u32(v and 0xFFFFFFFFL) } else { u32(v and 0xFFFFFFFFL); u32(v ushr 32) } }
    fun bytes(b: ByteArray, off: Int = 0, len: Int = b.size - off) = apply { out.write(b, off, len) }
    fun ascii(s: String) = apply { bytes(s.toByteArray(Charsets.ISO_8859_1)) }
    fun utf8(s: String) = apply { bytes(s.toByteArray(Charsets.UTF_8)) }
    fun pad(n: Int) = apply { repeat(n) { u8(0) } }
    fun toByteArray(): ByteArray = out.toByteArray()
}

/** Copies exactly [n] bytes; fails if the stream ends early. */
internal fun InputStream.copyExactly(out: java.io.OutputStream, n: Long) {
    val buf = ByteArray(1 shl 16)
    var left = n
    while (left > 0) {
        val r = read(buf, 0, minOf(buf.size.toLong(), left).toInt())
        if (r < 0) throw FormatException("File ended early")
        out.write(buf, 0, r)
        left -= r
    }
}

internal fun InputStream.readExactly(n: Int): ByteArray {
    val b = ByteArray(n)
    var got = 0
    while (got < n) {
        val r = read(b, got, n - got)
        if (r < 0) throw FormatException("File ended early")
        got += r
    }
    return b
}

internal fun InputStream.readUpTo(n: Int): ByteArray {
    val b = ByteArray(n)
    var got = 0
    while (got < n) {
        val r = read(b, got, n - got)
        if (r < 0) break
        got += r
    }
    return if (got == n) b else b.copyOf(got)
}

fun humanSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(java.util.Locale.ROOT, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(java.util.Locale.ROOT, if (mb < 10) "%.1f MB" else "%.0f MB", mb)
    return String.format(java.util.Locale.ROOT, "%.2f GB", mb / 1024.0)
}
