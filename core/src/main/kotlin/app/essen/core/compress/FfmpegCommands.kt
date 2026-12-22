package app.essen.core.compress

import java.util.Locale

/** What the local ffmpeg can do, learned from `ffmpeg -encoders`. */
data class FfmpegCaps(val encoders: Set<String>) {
    val x264 get() = "libx264" in encoders
    val x265 get() = "libx265" in encoders
    val svtAv1 get() = "libsvtav1" in encoders
    val aom get() = "libaom-av1" in encoders
    val webp get() = "libwebp" in encoders
    val opus get() = "libopus" in encoders
    val videoToolbox get() = "h264_videotoolbox" in encoders
    val nvenc get() = "h264_nvenc" in encoders
    val qsv get() = "h264_qsv" in encoders

    companion object {
        fun parse(encodersOutput: String): FfmpegCaps = FfmpegCaps(
            encodersOutput.lines().mapNotNull { l ->
                val t = l.trim().split(Regex("\\s+"))
                if (t.size >= 2 && t[0].length == 6 && t[0][0] in "VAS") t[1] else null
            }.toSet(),
        )
    }
}

/** Builds ffmpeg argument lists (no shell quoting needed: they are passed straight to the process). */
object FfmpegCommands {
    private fun fmt(d: Double) = String.format(Locale.ROOT, "%.3f", d)

    /** Video filters: rotation, scaling and frame rate. */
    fun videoFilters(info: VideoInfo, s: VideoSettings): String? {
        val f = mutableListOf<String>()
        when (((s.rotate % 360) + 360) % 360) {
            90 -> f += "transpose=1"
            180 -> f += "hflip,vflip"
            270 -> f += "transpose=2"
        }
        val rotatedW = if (s.rotate % 180 != 0) info.displayHeight else info.displayWidth
        val rotatedH = if (s.rotate % 180 != 0) info.displayWidth else info.displayHeight
        val (w, h) = SizeMath.fit(rotatedW, rotatedH, s.shortSide)
        if (w != rotatedW || h != rotatedH) f += "scale=$w:$h:flags=lanczos"
        val fps = s.fps
        if (fps != null && info.fps > fps + 0.5) f += "fps=$fps"
        return f.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    /**
     * Arguments for one encode. [pass] is 0 for single pass, 1 or 2 for two-pass target size.
     * [nullOutput] is "/dev/null" or "NUL" for the first pass.
     */
    fun video(
        input: String, output: String, info: VideoInfo, s: VideoSettings, caps: FfmpegCaps,
        pass: Int = 0, passLog: String? = null, nullOutput: String = "/dev/null",
    ): List<String> {
        val a = mutableListOf("-hide_banner", "-nostdin", "-y")
        s.trimStart?.takeIf { it > 0 }?.let { a += listOf("-ss", fmt(it)) }
        a += listOf("-i", input)
        val dur = s.trimEnd?.let { it - (s.trimStart ?: 0.0) }
        dur?.takeIf { it > 0 }?.let { a += listOf("-t", fmt(it)) }
        a += listOf("-map", "0:v:0")
        val audioOn = s.audio != AudioMode.REMOVE && info.hasAudio && pass != 1
        if (audioOn) a += listOf("-map", "0:a:0?")

        if (s.codec == VideoCodec.COPY) {
            a += listOf("-c:v", "copy")
        } else {
            videoFilters(info, s)?.let { a += listOf("-vf", it) }
            val hw = s.hardware && caps.videoToolbox && s.codec != VideoCodec.AV1
            val effectiveDuration = dur ?: info.durationSec
            when (s.codec) {
                VideoCodec.H264 -> a += if (hw) listOf("-c:v", "h264_videotoolbox") else listOf("-c:v", "libx264", "-preset", s.speed.x264)
                VideoCodec.H265 -> a += if (hw) listOf("-c:v", "hevc_videotoolbox", "-tag:v", "hvc1")
                else listOf("-c:v", "libx265", "-preset", s.speed.x264, "-tag:v", "hvc1", "-x265-params", "log-level=error")
                VideoCodec.AV1 -> a += if (caps.svtAv1) listOf("-c:v", "libsvtav1", "-preset", s.speed.svt.toString())
                else listOf("-c:v", "libaom-av1", "-cpu-used", "6", "-row-mt", "1")
                VideoCodec.COPY -> Unit
            }
            when (s.rateMode) {
                RateMode.QUALITY -> if (hw) {
                    val (w, h) = SizeMath.fit(info.displayWidth, info.displayHeight, s.shortSide)
                    val fps = s.fps?.toDouble()?.let { minOf(it, info.fps) } ?: info.fps
                    a += listOf("-b:v", "${SizeMath.bitrateForQuality(w, h, fps, s.crf, s.codec)}k")
                } else a += listOf("-crf", s.crf.toString())
                RateMode.BITRATE -> a += listOf("-b:v", "${s.bitrateKbps}k", "-maxrate", "${s.bitrateKbps * 3 / 2}k", "-bufsize", "${s.bitrateKbps * 2}k")
                RateMode.TARGET_SIZE -> {
                    val ak = if (s.audio == AudioMode.REMOVE || !info.hasAudio) 0 else if (s.audio == AudioMode.COPY) 160 else s.audioKbps
                    val vk = SizeMath.bitrateForSize(s.targetSizeMb, effectiveDuration, ak)
                    a += listOf("-b:v", "${vk}k", "-maxrate", "${vk * 2}k", "-bufsize", "${vk * 2}k")
                }
            }
            if (pass > 0 && !hw) {
                a += listOf("-pass", pass.toString())
                passLog?.let { a += listOf("-passlogfile", it) }
                if (s.codec == VideoCodec.H265) a[a.indexOf("log-level=error")] = "log-level=error:pass=$pass" +
                    (passLog?.let { ":stats=$it.x265" } ?: "")
            }
            // 10-bit HEVC/AV1 keeps HDR sources 10-bit; H.264 is made 8-bit for compatibility.
            a += listOf("-pix_fmt", if (s.codec != VideoCodec.H264 && info.isTenBit) "yuv420p10le" else "yuv420p")
        }

        if (pass == 1) {
            a += listOf("-an", "-f", "mp4", nullOutput)
            return a
        }
        if (audioOn) {
            when {
                s.audio == AudioMode.COPY -> a += listOf("-c:a", "copy")
                else -> {
                    a += listOf("-c:a", "aac", "-b:a", "${s.audioKbps}k")
                    if (s.mono) a += listOf("-ac", "1")
                }
            }
        } else a += "-an"
        a += listOf(
            "-map_metadata", "-1", "-map_chapters", "-1",
            "-fflags", "+bitexact", "-flags:v", "+bitexact", "-flags:a", "+bitexact",
            "-movflags", "+faststart",
            "-progress", "pipe:1", "-nostats",
            output,
        )
        return a
    }

    /** Video filters that turn an image upright from its EXIF orientation. */
    fun orientationFilter(orientation: Int?): String? = when (orientation) {
        2 -> "hflip"; 3 -> "hflip,vflip"; 4 -> "vflip"; 5 -> "transpose=0"; 6 -> "transpose=1"; 7 -> "transpose=3"; 8 -> "transpose=2"
        else -> null
    }

    /**
     * Image encode. [orientation] is applied explicitly (EXIF orientation), scaling keeps the aspect.
     * For JPEG output the caller usually asks for PNG here and encodes with ImageIO for better quality control.
     */
    fun image(input: String, output: String, s: ImageSettings, orientation: Int?, format: ImageFormat, caps: FfmpegCaps): List<String> {
        val a = mutableListOf("-hide_banner", "-nostdin", "-y", "-noautorotate", "-i", input, "-frames:v", "1")
        val f = mutableListOf<String>()
        orientationFilter(orientation)?.let { f += it }
        s.longSide?.let { L -> f += "scale='if(gt(iw,ih),min($L,iw),-2)':'if(gt(iw,ih),-2,min($L,ih))':flags=lanczos" }
        if (f.isNotEmpty()) a += listOf("-vf", f.joinToString(","))
        when (format) {
            ImageFormat.PNG -> a += listOf("-c:v", "png", "-pred", "mixed")
            ImageFormat.WEBP -> a += listOf("-c:v", "libwebp", "-quality", s.quality.toString(), "-compression_level", "6")
            ImageFormat.AVIF -> {
                val crf = (63 - s.quality * 0.55).toInt().coerceIn(10, 55)
                a += if (caps.svtAv1) listOf("-c:v", "libsvtav1", "-crf", crf.toString(), "-pix_fmt", "yuv420p", "-f", "avif")
                else listOf("-c:v", "libaom-av1", "-crf", crf.toString(), "-still-picture", "1", "-pix_fmt", "yuv420p", "-f", "avif")
            }
            ImageFormat.JPEG -> {
                val q = (2 + (100 - s.quality) * 29 / 100).coerceIn(2, 31)
                a += listOf("-c:v", "mjpeg", "-q:v", q.toString(), "-pix_fmt", "yuvj420p")
            }
            ImageFormat.KEEP -> Unit
        }
        a += listOf("-map_metadata", "-1", "-fflags", "+bitexact", output)
        return a
    }

    /** Parses `-progress pipe:1` lines; returns seconds encoded so far, or null. */
    fun progressSeconds(line: String): Double? {
        if (line.startsWith("out_time_us=") || line.startsWith("out_time_ms=")) {
            return line.substringAfter('=').toLongOrNull()?.let { it / 1_000_000.0 }
        }
        return null
    }
}
