package com.crameuiro.dormancy.data

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 本地运行日志：只写在自己应用目录里，不联网、不上传，用于排查“闹钟到底有没有响”这类
 * 在界面上看不见的问题。条目很小，超过上限时只保留最后若干行。
 */
object DiagLog {

    const val FILE_NAME = "dormancy.log"

    // 一晚上大约 400 行：1200 行能留住最近两三天的记录，足够查“昨晚为什么没开”。
    private const val MAX_BYTES = 256 * 1024
    private const val KEEP_LINES = 1200
    private val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

    @Synchronized
    fun append(context: Context, message: String) {
        runCatching {
            val file = file(context)
            if (file.length() > MAX_BYTES) trim(file)
            file.appendText(LocalDateTime.now().format(FORMAT) + " " + message + "\n")
        }
    }

    /** 最近的若干行，新行在后。 */
    fun read(context: Context, lines: Int = KEEP_LINES): String = runCatching {
        val file = file(context)
        if (!file.exists()) {
            ""
        } else {
            file.readLines().takeLast(lines).joinToString("\n")
        }
    }.getOrDefault("")

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }

    private fun file(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    private fun trim(file: File) {
        val kept = file.readLines().takeLast(KEEP_LINES)
        file.writeText(kept.joinToString("\n", postfix = "\n"))
    }
}
