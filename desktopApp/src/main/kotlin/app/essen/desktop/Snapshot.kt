package app.essen.desktop

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.essen.platform.DesktopPlatform
import app.essen.platform.ThemeMode
import app.essen.ui.AppState
import app.essen.ui.EssenApp
import app.essen.ui.MetaMode
import app.essen.ui.Status
import app.essen.ui.Tab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/**
 * Developer tool: renders the real UI off-screen to PNGs and runs the real engine, without opening a window.
 * Usage: Snapshot <outDir> <files...>
 */
fun main(args: Array<String>) {
    val out = File(args[0]).also { it.mkdirs() }
    val platform = DesktopPlatform()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val state = AppState(platform, scope)
    state.updateSettings { it.copy(theme = ThemeMode.LIGHT) }
    state.add(platform.itemsFrom(args.drop(1).map(::File)))
    waitFor(60_000) { !state.loading && state.files.all { !it.isVideo || it.videoInfo != null } }

    fun shot(name: String, w: Int = 1240, h: Int = 820, scale: Float = 2f) {
        Snapshot.sendApplyNotifications()
        val scene = ImageComposeScene((w * scale).toInt(), (h * scale).toInt(), Density(scale)) { EssenApp(platform, state) }
        var img = scene.render(0)
        repeat(8) { i -> Snapshot.sendApplyNotifications(); img = scene.render((i + 1) * 100_000_000L) }
        File(out, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
        println("saved $name")
    }

    state.select(state.files.first { it.item.name == "rich.jpg" })
    val widths = listOf(360 to 2.5f, 412 to 2.5f, 800 to 2f, 1024 to 2f, 1440 to 1.5f)
    for ((w, sc) in widths) {
        state.tab = Tab.COMPRESS; state.customizeOpen = false
        shot("w$w-a-compress", w = w, h = if (w < 600) 2200 else 1100, scale = sc)
        state.customizeOpen = true
        shot("w$w-b-customize", w = w, h = if (w < 600) 4400 else 2400, scale = sc)
        state.customizeOpen = false
        state.tab = Tab.METADATA; state.metaMode = MetaMode.COMPLETE
        shot("w$w-c-meta-all", w = w, h = if (w < 600) 2600 else 1300, scale = sc)
        state.metaMode = MetaMode.MANUAL
        shot("w$w-d-meta-manual", w = w, h = if (w < 600) 4800 else 3000, scale = sc)
    }
    state.tab = Tab.COMPRESS
    state.files.clear()
    shot("w412-e-empty", w = 412, h = 900, scale = 2.5f)
    shot("w1024-e-empty", w = 1024, h = 720, scale = 2f)
    state.add(platform.itemsFrom(args.drop(1).map(::File)))
    waitFor(60_000) { !state.loading && state.files.all { !it.isVideo || it.videoInfo != null } }
    state.select(state.files.first())

    if (System.getenv("ESSEN_RUN") == "1") {
        val t = System.currentTimeMillis()
        state.compressAll()
        waitFor(900_000) { !state.busy }
        println("compress took ${(System.currentTimeMillis() - t) / 1000}s")
        state.files.forEach { e ->
            val s = e.status
            println("${e.item.name}: " + when (s) { is Status.Done -> "${s.before} -> ${s.output.size} ${s.output.name} ${s.note ?: ""}"; is Status.Failed -> "FAILED ${s.message}"; else -> s.toString() })
        }
        shot("08-compress-done", h = 1100)
        state.tab = Tab.METADATA
        state.files.forEach { it.status = Status.Idle }
        state.cleanAll()
        waitFor(300_000) { !state.busy }
        state.files.forEach { e -> val s = e.status; println("clean ${e.item.name}: " + if (s is Status.Done) "${s.before} -> ${s.output.size} ${s.output.name}" else s.toString()) }
        shot("09-clean-done", h = 1100)
    }
    kotlin.system.exitProcess(0)
}

private fun waitFor(ms: Long, cond: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (!cond() && System.currentTimeMillis() < end) Thread.sleep(100)
}
