package com.mrrwhoo1.multidl

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode

object FfmpegBridge {
    /**
     * New API: runs FFmpeg with already-split arguments.
     * Prefer this over the command-string form to avoid quoting/escaping issues.
     */
    @JvmStatic
    fun executeArguments(arguments: List<String>): String {
        val session = FFmpegKit.executeWithArguments(arguments.toTypedArray())
        val output = session.output ?: ""
        val code = session.returnCode

        return if (ReturnCode.isSuccess(code)) {
            "SUCCESS\n$output"
        } else {
            "FAILED: ${session.failStackTrace ?: output}"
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
            "FAILED: ${session.failStackTrace ?: output}"
        }
    }
}
