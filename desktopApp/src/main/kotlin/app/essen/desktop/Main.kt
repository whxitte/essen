package app.essen.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.essen.platform.DesktopPlatform
import app.essen.ui.EssenApp
import java.io.File

fun main(args: Array<String>) {
    val platform = DesktopPlatform()
    if ("--self-test" in args) {
        // Used by CI and for support: prints what this install can do, then exits.
        val c = platform.capabilities
        println("ESSEN ${platform.appVersion} on ${platform.name}")
        println("engine: ${c.engineInfo}")
        println("bundled ffmpeg: ${platform.bundledFfmpeg}")
        println("video: ${c.videoCodecs.joinToString { it.label }}")
        println("photos: ${c.imageFormats.joinToString { it.label }}")
        println("problem: ${c.videoProblem ?: "none"}")
        kotlin.system.exitProcess(if (c.videoProblem == null) 0 else 1)
    }
    // Files passed on the command line ("Open with", drag onto the app icon on Linux/Windows).
    platform.incoming += platform.itemsFrom(args.filterNot { it.startsWith("--") }.map(::File).filter { it.exists() })
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "ESSEN",
            icon = remember { BitmapPainter(Thread.currentThread().contextClassLoader.getResourceAsStream("essen-icon.png")!!.use { loadImageBitmap(it) }) },
            state = rememberWindowState(size = DpSize(1240.dp, 820.dp)),
        ) {
            window.minimumSize = java.awt.Dimension(420, 560)
            EssenApp(platform)
        }
    }
}
