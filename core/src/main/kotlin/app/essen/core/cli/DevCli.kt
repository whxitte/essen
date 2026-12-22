package app.essen.core.cli

import app.essen.core.io.FileSource
import app.essen.core.io.humanSize
import app.essen.core.meta.CleanPlan
import app.essen.core.meta.MetadataEngine
import java.io.File

/** Developer tool: `inspect <file>` or `clean <in> <out>`. */
fun main(args: Array<String>) {
    when (args.getOrNull(0)) {
        "inspect" -> {
            val r = MetadataEngine.inspect(FileSource(File(args[1])))
            println("${r.format.label}, ${humanSize(r.fileSize)}, categories: ${r.categories.map { it.label }}")
            for (b in r.blocks) {
                println("• [${b.id}] ${b.title} — ${b.category.label}, ${humanSize(b.sizeBytes)}${if (b.keepByDefault) " (kept)" else ""}")
                b.fields.take(25).forEach { println("    ${it.label}: ${it.value.take(90)}") }
            }
            r.notes.forEach { println("note: $it") }
        }
        "clean" -> {
            val t = System.nanoTime()
            val res = File(args[2]).outputStream().buffered().use { MetadataEngine.apply(FileSource(File(args[1])), it, CleanPlan.COMPLETE) }
            println("removed ${res.removedBlocks} blocks, ${humanSize(res.bytesRemoved)} in ${(System.nanoTime() - t) / 1_000_000} ms ${res.notes}")
        }
        else -> println("usage: inspect <file> | clean <in> <out>")
    }
}
