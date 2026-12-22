package app.essen.desktop

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UploadFile
import java.io.File

/** Developer tool: writes the few Material icons ESSEN uses into EssenIcons.kt, so the 36 MB icon library is not shipped. */
fun main(args: Array<String>) {
    val icons = listOf(
        "Add" to Icons.Outlined.Add,
        "AutoAwesome" to Icons.Outlined.AutoAwesome,
        "Build" to Icons.Outlined.Build,
        "CheckCircle" to Icons.Outlined.CheckCircle,
        "Close" to Icons.Outlined.Close,
        "Compare" to Icons.Outlined.Compare,
        "Compress" to Icons.Outlined.Compress,
        "Delete" to Icons.Outlined.Delete,
        "Description" to Icons.Outlined.Description,
        "Edit" to Icons.Outlined.Edit,
        "ErrorOutline" to Icons.Outlined.ErrorOutline,
        "ExpandLess" to Icons.Outlined.ExpandLess,
        "ExpandMore" to Icons.Outlined.ExpandMore,
        "FolderOpen" to Icons.Outlined.FolderOpen,
        "Image" to Icons.Outlined.Image,
        "Info" to Icons.Outlined.Info,
        "InsertDriveFile" to Icons.Outlined.InsertDriveFile,
        "LocationOn" to Icons.Outlined.LocationOn,
        "Lock" to Icons.Outlined.Lock,
        "Movie" to Icons.Outlined.Movie,
        "OpenInNew" to Icons.Outlined.OpenInNew,
        "Palette" to Icons.Outlined.Palette,
        "Person" to Icons.Outlined.Person,
        "PhotoCamera" to Icons.Outlined.PhotoCamera,
        "PhotoLibrary" to Icons.Outlined.PhotoLibrary,
        "Schedule" to Icons.Outlined.Schedule,
        "Settings" to Icons.Outlined.Settings,
        "Share" to Icons.Outlined.Share,
        "Shield" to Icons.Outlined.Shield,
        "Smartphone" to Icons.Outlined.Smartphone,
        "Tune" to Icons.Outlined.Tune,
        "UploadFile" to Icons.Outlined.UploadFile
    )
    fun f(v: Float) = if (v == v.toLong().toFloat()) v.toLong().toString() else v.toString()
    fun node(n: PathNode): String = when (n) {
        is PathNode.MoveTo -> "M${f(n.x)} ${f(n.y)}"
        is PathNode.RelativeMoveTo -> "m${f(n.dx)} ${f(n.dy)}"
        is PathNode.LineTo -> "L${f(n.x)} ${f(n.y)}"
        is PathNode.RelativeLineTo -> "l${f(n.dx)} ${f(n.dy)}"
        is PathNode.HorizontalTo -> "H${f(n.x)}"
        is PathNode.RelativeHorizontalTo -> "h${f(n.dx)}"
        is PathNode.VerticalTo -> "V${f(n.y)}"
        is PathNode.RelativeVerticalTo -> "v${f(n.dy)}"
        is PathNode.CurveTo -> "C${f(n.x1)} ${f(n.y1)} ${f(n.x2)} ${f(n.y2)} ${f(n.x3)} ${f(n.y3)}"
        is PathNode.RelativeCurveTo -> "c${f(n.dx1)} ${f(n.dy1)} ${f(n.dx2)} ${f(n.dy2)} ${f(n.dx3)} ${f(n.dy3)}"
        is PathNode.ReflectiveCurveTo -> "S${f(n.x1)} ${f(n.y1)} ${f(n.x2)} ${f(n.y2)}"
        is PathNode.RelativeReflectiveCurveTo -> "s${f(n.dx1)} ${f(n.dy1)} ${f(n.dx2)} ${f(n.dy2)}"
        is PathNode.QuadTo -> "Q${f(n.x1)} ${f(n.y1)} ${f(n.x2)} ${f(n.y2)}"
        is PathNode.RelativeQuadTo -> "q${f(n.dx1)} ${f(n.dy1)} ${f(n.dx2)} ${f(n.dy2)}"
        is PathNode.ReflectiveQuadTo -> "T${f(n.x)} ${f(n.y)}"
        is PathNode.RelativeReflectiveQuadTo -> "t${f(n.dx)} ${f(n.dy)}"
        is PathNode.ArcTo -> "A${f(n.horizontalEllipseRadius)} ${f(n.verticalEllipseRadius)} ${f(n.theta)} ${if (n.isMoreThanHalf) 1 else 0} ${if (n.isPositiveArc) 1 else 0} ${f(n.arcStartX)} ${f(n.arcStartY)}"
        is PathNode.RelativeArcTo -> "a${f(n.horizontalEllipseRadius)} ${f(n.verticalEllipseRadius)} ${f(n.theta)} ${if (n.isMoreThanHalf) 1 else 0} ${if (n.isPositiveArc) 1 else 0} ${f(n.arcStartDx)} ${f(n.arcStartDy)}"
        PathNode.Close -> "Z"
    }
    fun paths(g: VectorNode): List<String> = when (g) {
        is VectorGroup -> g.flatMap { paths(it) }
        is VectorPath -> listOf(g.pathData.joinToString("") { node(it) })
        else -> emptyList()
    }
    val out = StringBuilder()
    out.appendLine("package app.essen.ui")
    out.appendLine()
    out.appendLine("import androidx.compose.ui.graphics.SolidColor")
    out.appendLine("import androidx.compose.ui.graphics.vector.ImageVector")
    out.appendLine("import androidx.compose.ui.graphics.vector.PathParser")
    out.appendLine("import androidx.compose.ui.unit.dp")
    out.appendLine()
    out.appendLine("// Generated by desktopApp IconDump.kt from Material Icons (Outlined), Apache License 2.0, (c) Google.")
    out.appendLine("// Only the icons ESSEN uses are included, so the full icon library is not shipped.")
    out.appendLine("object EssenIcons {")
    for ((name, v) in icons) {
        val ps = paths(v.root).joinToString(", ") { "\"" + it + "\"" }
        out.appendLine("    val $name: ImageVector by lazy { icon(\"$name\", $ps) }")
    }
    out.appendLine()
    out.appendLine("    private fun icon(name: String, vararg paths: String): ImageVector =")
    out.appendLine("        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {")
    out.appendLine("            paths.forEach { addPath(PathParser().parsePathString(it).toNodes(), fill = SolidColor(androidx.compose.ui.graphics.Color.Black)) }")
    out.appendLine("        }.build()")
    out.appendLine("}")
    File(args[0]).writeText(out.toString())
    println("wrote ${icons.size} icons to ${args[0]}")
}
