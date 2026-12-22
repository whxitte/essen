package app.essen.core.meta

import app.essen.core.meta.Category.CAMERA
import app.essen.core.meta.Category.CONTENT
import app.essen.core.meta.Category.DEVICE
import app.essen.core.meta.Category.PERSON
import app.essen.core.meta.Category.SOFTWARE
import app.essen.core.meta.Category.TECHNICAL
import app.essen.core.meta.Category.TIME
import java.util.Locale

/** Names and privacy categories for EXIF tags. */
internal object ExifTags {
    private val main: Map<Int, Pair<String, Category>> = mapOf(
        0x010E to ("Description" to CONTENT),
        0x010F to ("Camera maker" to DEVICE),
        0x0110 to ("Camera model" to DEVICE),
        0x0112 to ("Orientation" to TECHNICAL),
        0x011A to ("X resolution" to TECHNICAL),
        0x011B to ("Y resolution" to TECHNICAL),
        0x0128 to ("Resolution unit" to TECHNICAL),
        0x0131 to ("Software" to SOFTWARE),
        0x0132 to ("Date modified" to TIME),
        0x013B to ("Artist" to PERSON),
        0x013C to ("Host computer" to DEVICE),
        0x0213 to ("YCbCr positioning" to TECHNICAL),
        0x0100 to ("Image width" to TECHNICAL),
        0x0101 to ("Image height" to TECHNICAL),
        0x0103 to ("Compression" to TECHNICAL),
        0x0106 to ("Photometric" to TECHNICAL),
        0x0115 to ("Samples per pixel" to TECHNICAL),
        0x02BC to ("XMP (inside EXIF)" to CONTENT),
        0x4746 to ("Rating" to CONTENT),
        0x4749 to ("Rating percent" to CONTENT),
        0x8298 to ("Copyright" to PERSON),
        0x83BB to ("IPTC (inside EXIF)" to CONTENT),
        0x8773 to ("Color profile (inside EXIF)" to Category.COLOR),
        0x9C9B to ("Windows title" to CONTENT),
        0x9C9C to ("Windows comment" to CONTENT),
        0x9C9D to ("Windows author" to PERSON),
        0x9C9E to ("Windows keywords" to CONTENT),
        0x9C9F to ("Windows subject" to CONTENT),
        0xA401 to ("Custom rendered" to CAMERA),
        // Exif IFD
        0x829A to ("Exposure time" to CAMERA),
        0x829D to ("F-number" to CAMERA),
        0x8822 to ("Exposure program" to CAMERA),
        0x8827 to ("ISO" to CAMERA),
        0x8830 to ("Sensitivity type" to CAMERA),
        0x9000 to ("EXIF version" to TECHNICAL),
        0x9003 to ("Date taken" to TIME),
        0x9004 to ("Date digitized" to TIME),
        0x9010 to ("Time zone (modified)" to TIME),
        0x9011 to ("Time zone (taken)" to TIME),
        0x9012 to ("Time zone (digitized)" to TIME),
        0x9101 to ("Components" to TECHNICAL),
        0x9201 to ("Shutter speed" to CAMERA),
        0x9202 to ("Aperture" to CAMERA),
        0x9203 to ("Brightness" to CAMERA),
        0x9204 to ("Exposure bias" to CAMERA),
        0x9205 to ("Max aperture" to CAMERA),
        0x9206 to ("Subject distance" to CAMERA),
        0x9207 to ("Metering mode" to CAMERA),
        0x9208 to ("Light source" to CAMERA),
        0x9209 to ("Flash" to CAMERA),
        0x920A to ("Focal length" to CAMERA),
        0x9214 to ("Subject area" to CAMERA),
        0x927C to ("Maker notes (manufacturer data)" to DEVICE),
        0x9286 to ("User comment" to CONTENT),
        0x9290 to ("Sub-second (modified)" to TIME),
        0x9291 to ("Sub-second (taken)" to TIME),
        0x9292 to ("Sub-second (digitized)" to TIME),
        0xA000 to ("FlashPix version" to TECHNICAL),
        0xA001 to ("Color space" to TECHNICAL),
        0xA002 to ("Pixel width" to TECHNICAL),
        0xA003 to ("Pixel height" to TECHNICAL),
        0xA20E to ("Focal plane X resolution" to CAMERA),
        0xA20F to ("Focal plane Y resolution" to CAMERA),
        0xA210 to ("Focal plane unit" to CAMERA),
        0xA217 to ("Sensing method" to CAMERA),
        0xA300 to ("File source" to TECHNICAL),
        0xA301 to ("Scene type" to CAMERA),
        0xA402 to ("Exposure mode" to CAMERA),
        0xA403 to ("White balance" to CAMERA),
        0xA404 to ("Digital zoom" to CAMERA),
        0xA405 to ("Focal length (35mm)" to CAMERA),
        0xA406 to ("Scene capture type" to CAMERA),
        0xA407 to ("Gain control" to CAMERA),
        0xA408 to ("Contrast" to CAMERA),
        0xA409 to ("Saturation" to CAMERA),
        0xA40A to ("Sharpness" to CAMERA),
        0xA40C to ("Subject distance range" to CAMERA),
        0xA420 to ("Unique image ID" to DEVICE),
        0xA430 to ("Camera owner name" to PERSON),
        0xA431 to ("Camera serial number" to DEVICE),
        0xA432 to ("Lens specification" to DEVICE),
        0xA433 to ("Lens maker" to DEVICE),
        0xA434 to ("Lens model" to DEVICE),
        0xA435 to ("Lens serial number" to DEVICE),
        0xA460 to ("Composite image" to CAMERA),
        0xA500 to ("Gamma" to TECHNICAL),
    )

    private val gps: Map<Int, String> = mapOf(
        0 to "GPS version", 1 to "Latitude ref", 2 to "Latitude", 3 to "Longitude ref", 4 to "Longitude",
        5 to "Altitude ref", 6 to "Altitude", 7 to "GPS time (UTC)", 8 to "Satellites", 9 to "GPS status",
        10 to "Measure mode", 11 to "Position accuracy (DOP)", 12 to "Speed unit", 13 to "Speed", 14 to "Track ref",
        15 to "Direction of movement", 16 to "Image direction ref", 17 to "Image direction (compass)",
        18 to "Map datum", 19 to "Destination latitude ref", 20 to "Destination latitude", 21 to "Destination longitude ref",
        22 to "Destination longitude", 23 to "Destination bearing ref", 24 to "Destination bearing", 27 to "Positioning method",
        28 to "Area name", 29 to "GPS date", 30 to "Differential", 31 to "Horizontal accuracy (m)",
    )

    fun describe(ifd: Ifd, tag: Int): Pair<String, Category> = when (ifd) {
        Ifd.GPS -> (gps[tag] ?: "GPS tag ${hex(tag)}") to Category.LOCATION
        Ifd.INTEROP -> (if (tag == 1) "Interoperability index" else "Interop tag ${hex(tag)}") to TECHNICAL
        else -> main[tag] ?: ("Tag ${hex(tag)}" to TECHNICAL)
    }

    private fun hex(t: Int) = "0x" + t.toString(16).uppercase(Locale.ROOT).padStart(4, '0')

    private val orientations = mapOf(
        "1" to "Normal", "2" to "Mirrored", "3" to "Rotated 180°", "4" to "Mirrored vertically",
        "5" to "Mirrored + rotated 90°", "6" to "Rotated 90° clockwise", "7" to "Mirrored + rotated 270°",
        "8" to "Rotated 90° counter-clockwise",
    )

    fun pretty(ifd: Ifd, tag: Int, text: String, rationals: List<Double>): String {
        if (ifd == Ifd.GPS) return when (tag) {
            2, 4, 20, 22 -> if (rationals.size >= 3) String.format(Locale.ROOT, "%.0f° %.0f' %.2f\"", rationals[0], rationals[1], rationals[2]) else text
            6 -> rationals.firstOrNull()?.let { String.format(Locale.ROOT, "%.1f m", it) } ?: text
            7 -> if (rationals.size >= 3) String.format(Locale.ROOT, "%02.0f:%02.0f:%02.0f", rationals[0], rationals[1], rationals[2]) else text
            else -> text
        }
        return when (tag) {
            0x0112 -> orientations[text] ?: text
            0x829A -> rationals.firstOrNull()?.let { if (it in 0.0..0.5 && it > 0) "1/${Math.round(1 / it)} s" else String.format(Locale.ROOT, "%.2g s", it) } ?: text
            0x829D, 0x9202, 0x9205 -> rationals.firstOrNull()?.let { String.format(Locale.ROOT, "f/%.1f", it) } ?: text
            0x920A -> rationals.firstOrNull()?.let { String.format(Locale.ROOT, "%.1f mm", it) } ?: text
            0x9209 -> text.toIntOrNull()?.let { if (it and 1 == 1) "Fired" else "Did not fire" } ?: text
            0x9C9B, 0x9C9C, 0x9C9D, 0x9C9E, 0x9C9F -> text
            else -> text
        }
    }
}
