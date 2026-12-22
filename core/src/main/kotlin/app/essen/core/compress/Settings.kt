package app.essen.core.compress

import kotlinx.serialization.Serializable

@Serializable
enum class VideoCodec(val label: String, val note: String) {
    H264("H.264", "Plays everywhere"),
    H265("H.265 / HEVC", "About 40% smaller at the same quality; newer devices"),
    AV1("AV1", "Smallest files; slow to make, newest devices"),
    COPY("Keep original", "No re-encoding: only the container and metadata change"),
}

@Serializable
enum class RateMode(val label: String) { QUALITY("Constant quality"), TARGET_SIZE("Target file size"), BITRATE("Fixed bitrate") }

@Serializable
enum class Speed(val label: String, val x264: String, val svt: Int) {
    FAST("Fast", "veryfast", 10), BALANCED("Balanced", "medium", 8), SMALLEST("Smallest file", "slow", 5)
}

@Serializable
enum class AudioMode(val label: String) { AAC("Compress (AAC)"), COPY("Keep original"), REMOVE("Remove audio") }

@Serializable
data class VideoSettings(
    /** Shorter side in pixels (720 = "720p" whether portrait or landscape); null keeps the size. Never upscales. */
    val shortSide: Int? = 720,
    /** Frames per second; null keeps the original. Never raises it. */
    val fps: Int? = 30,
    val codec: VideoCodec = VideoCodec.H264,
    val rateMode: RateMode = RateMode.QUALITY,
    /** Constant-rate factor: lower is sharper. 18 ≈ visually lossless, 26 ≈ great for sharing, 32 ≈ small. */
    val crf: Int = 26,
    val targetSizeMb: Double = 25.0,
    val bitrateKbps: Int = 2500,
    val speed: Speed = Speed.BALANCED,
    val audio: AudioMode = AudioMode.AAC,
    val audioKbps: Int = 96,
    val mono: Boolean = false,
    val trimStart: Double? = null,
    val trimEnd: Double? = null,
    /** Extra rotation clockwise in degrees: 0, 90, 180, 270. */
    val rotate: Int = 0,
    val hardware: Boolean = false,
)

@Serializable
enum class ImageFormat(val label: String, val ext: String, val mime: String) {
    KEEP("Same as original", "", ""),
    JPEG("JPEG", "jpg", "image/jpeg"),
    WEBP("WebP", "webp", "image/webp"),
    AVIF("AVIF", "avif", "image/avif"),
    PNG("PNG (lossless)", "png", "image/png"),
}

@Serializable
data class ImageSettings(
    val format: ImageFormat = ImageFormat.JPEG,
    /** 1-100; ignored for PNG. */
    val quality: Int = 82,
    /** Longer side in pixels; null keeps the size. Never upscales. */
    val longSide: Int? = 2560,
    /** When false the picture is not re-encoded at all; only metadata is handled. */
    val reencode: Boolean = true,
)

@Serializable
data class Preset(
    val id: String,
    val name: String,
    val description: String,
    val video: VideoSettings,
    val image: ImageSettings,
    val removeMetadata: Boolean = true,
    val builtIn: Boolean = true,
    /** Keep the original when compressing would not make the file smaller. */
    val neverBigger: Boolean = true,
)

object Presets {
    val SMART = Preset(
        "smart", "Smart share", "Big savings, looks the same. 720p 30fps H.264 for video, JPEG 82 for photos.",
        VideoSettings(shortSide = 720, fps = 30, codec = VideoCodec.H264, crf = 26, audioKbps = 96),
        ImageSettings(ImageFormat.JPEG, 82, 2560),
    )
    val BALANCED = Preset(
        "balanced", "Balanced HD", "Full HD that still saves a lot. 1080p H.264, JPEG 88.",
        VideoSettings(shortSide = 1080, fps = 30, crf = 23, audioKbps = 128),
        ImageSettings(ImageFormat.JPEG, 88, 3840),
    )
    val QUALITY = Preset(
        "quality", "Best quality", "Keeps size and frame rate; H.265 for video, JPEG 92 for photos.",
        VideoSettings(shortSide = null, fps = null, codec = VideoCodec.H265, crf = 22, speed = Speed.SMALLEST, audio = AudioMode.COPY),
        ImageSettings(ImageFormat.JPEG, 92, null),
    )
    val TINY = Preset(
        "tiny", "Tiny", "For chats and slow connections. 480p 24fps, WebP 70 at 1280 px.",
        VideoSettings(shortSide = 480, fps = 24, crf = 30, audioKbps = 64, mono = true),
        ImageSettings(ImageFormat.WEBP, 70, 1280),
    )
    val EMAIL = Preset(
        "email", "Fit 25 MB", "Fits an email attachment: videos are sized to 25 MB, photos to 2048 px.",
        VideoSettings(shortSide = 720, fps = 30, rateMode = RateMode.TARGET_SIZE, targetSizeMb = 24.0, audioKbps = 96),
        ImageSettings(ImageFormat.JPEG, 80, 2048),
    )
    val WEB = Preset(
        "web", "Web", "Fast-loading files for websites. 1080p H.264, WebP 80 at 2048 px.",
        VideoSettings(shortSide = 1080, fps = 30, crf = 24, audioKbps = 128),
        ImageSettings(ImageFormat.WEBP, 80, 2048),
    )
    val CLEAN = Preset(
        "clean", "Clean only", "No quality change at all: only removes metadata.",
        VideoSettings(shortSide = null, fps = null, codec = VideoCodec.COPY, audio = AudioMode.COPY),
        ImageSettings(ImageFormat.KEEP, 100, null, reencode = false),
        neverBigger = false,
    )
    val ALL = listOf(SMART, BALANCED, QUALITY, TINY, EMAIL, WEB, CLEAN)
}

/** What the platform learned about a video before compressing it. */
@Serializable
data class VideoInfo(
    val durationSec: Double,
    val width: Int,
    val height: Int,
    /** Rotation from the display matrix (0/90/180/270): the picture is shown turned by this much. */
    val rotation: Int = 0,
    val fps: Double = 30.0,
    val videoCodec: String = "",
    val pixFmt: String = "",
    val hasAudio: Boolean = true,
    val audioCodec: String = "",
    val bitrateKbps: Int = 0,
) {
    val displayWidth get() = if (rotation % 180 != 0) height else width
    val displayHeight get() = if (rotation % 180 != 0) width else height
    val isTenBit get() = "10" in pixFmt || "p010" in pixFmt
}

object SizeMath {
    /** Output size (display orientation) for a short-side limit, rounded to even numbers. Never upscales. */
    fun fit(w: Int, h: Int, shortSide: Int?): Pair<Int, Int> {
        if (shortSide == null || minOf(w, h) <= shortSide) return even(w) to even(h)
        val scale = shortSide.toDouble() / minOf(w, h)
        return even((w * scale).toInt()) to even((h * scale).toInt())
    }

    fun fitLong(w: Int, h: Int, longSide: Int?): Pair<Int, Int> {
        if (longSide == null || maxOf(w, h) <= longSide) return w to h
        val scale = longSide.toDouble() / maxOf(w, h)
        return maxOf(1, Math.round(w * scale).toInt()) to maxOf(1, Math.round(h * scale).toInt())
    }

    private fun even(v: Int) = maxOf(2, v - (v and 1))

    /** Video bitrate (kbit/s) that makes a file of [targetMb] for [durationSec], leaving room for audio and the container. */
    fun bitrateForSize(targetMb: Double, durationSec: Double, audioKbps: Int): Int {
        val totalKbits = targetMb * 8 * 1024 * 0.97
        val v = (totalKbits / durationSec.coerceAtLeast(0.5)) - audioKbps
        return v.toInt().coerceAtLeast(80)
    }

    /**
     * Bitrate a hardware encoder needs to look like x264 at [crf]; hardware encoders have no constant-quality
     * mode on most phones, so quality is expressed as bits per pixel.
     */
    fun bitrateForQuality(w: Int, h: Int, fps: Double, crf: Int, codec: VideoCodec): Int {
        val bpp = 0.10 * Math.pow(2.0, (23 - crf) / 6.0) * when (codec) { VideoCodec.H265 -> 0.65; VideoCodec.AV1 -> 0.5; else -> 1.0 }
        return (w.toLong() * h * fps.coerceIn(1.0, 120.0) * bpp / 1000).toInt().coerceIn(150, 80_000)
    }

    /** Rough size estimate in bytes for the UI, before compressing. */
    fun estimateVideo(info: VideoInfo, s: VideoSettings): Long? {
        if (s.codec == VideoCodec.COPY) return null
        val dur = ((s.trimEnd ?: info.durationSec) - (s.trimStart ?: 0.0)).coerceAtLeast(0.1)
        val (w, h) = fit(info.displayWidth, info.displayHeight, s.shortSide)
        val fps = s.fps?.toDouble()?.let { minOf(it, info.fps) } ?: info.fps
        val vk = when (s.rateMode) {
            RateMode.TARGET_SIZE -> return (s.targetSizeMb * 1024 * 1024).toLong()
            RateMode.BITRATE -> s.bitrateKbps
            // x264 at the same CRF is about 45% of the "hardware" bits-per-pixel figure for screen-like content
            RateMode.QUALITY -> (bitrateForQuality(w, h, fps, s.crf, s.codec) * 0.45).toInt()
        }
        val ak = when { !info.hasAudio || s.audio == AudioMode.REMOVE -> 0; s.audio == AudioMode.COPY -> 128; else -> s.audioKbps }
        return ((vk + ak) * 1000L / 8 * dur).toLong()
    }
}
