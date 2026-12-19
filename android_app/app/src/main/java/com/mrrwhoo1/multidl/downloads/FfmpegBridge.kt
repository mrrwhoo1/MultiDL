package com.mrrwhoo1.multidl

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode

object FfmpegBridge {
    /**
     * New API: runs FFmpeg with already-split arguments.
     * Prefer this over the command-string form to avoid quoting/escaping issues.
     */
    // Chaquopy converts a Python list to a Java array automatically, but not to a
    // java.util.List. Keep the parameter as an array so Python callers work.
    @JvmStatic
    fun executeArguments(arguments: Array<String>): String {
        val session = FFmpegKit.executeWithArguments(arguments)
        val output = session.output ?: ""
        val code = session.returnCode

        return if (ReturnCode.isSuccess(code)) {
            "SUCCESS\n$output"
        } else {
            // Return raw output; Python parses it for the real error line. The
            // failStackTrace field sometimes contains only the build banner.
            "FAILED: $output"
        }
    }

    /**
     * Compatibility wrapper kept for older Python callers that pass a single command string.
     */
    @JvmStatic
    fun execute(command: String): String {
        val session = FFmpegKit.execute(command)
        val output = session.output ?: ""
        val code = session.returnCode

        return if (ReturnCode.isSuccess(code)) {
            "SUCCESS\n$output"
        } else {
            "FAILED: $output"
        }
    }
}
