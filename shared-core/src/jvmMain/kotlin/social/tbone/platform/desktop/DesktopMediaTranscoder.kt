package social.tbone.platform.desktop

import social.tbone.platform.PlatformMediaTranscoder
import java.io.File

class DesktopMediaTranscoder(
    private val ffmpegBinary: String = "ffmpeg",
) : PlatformMediaTranscoder {

    override fun isFfmpegAvailable(): Boolean = runCatching {
        val proc = ProcessBuilder(ffmpegBinary, "-version").redirectErrorStream(true).start()
        proc.waitFor() == 0
    }.getOrDefault(false)

    override fun buildTranscodeCommand(input: File, output: File, maxHeight: Int, crf: Int): List<String> = listOf(
        ffmpegBinary,
        "-y",
        "-i", input.path,
        "-vf", "scale=-2:min(ih\\,$maxHeight)",
        "-c:v", "libx264",
        "-preset", "medium",
        "-crf", crf.toString(),
        "-c:a", "aac",
        "-b:a", "128k",
        "-movflags", "+faststart",
        "-map_metadata", "-1",
        output.path,
    )
}
