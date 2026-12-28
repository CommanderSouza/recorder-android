package local.recorder.core

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object Names {
    private val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss")
    private const val LONGEST = 120

    /** `Recording 2026-12-27 14.05.33`; [word] is the place instead when that is known. */
    fun of(word: String, at: LocalDateTime): String = "${clean(word) ?: "Recording"} ${time.format(at)}"

    /** [name] as a file can have it, or null when nothing is left of it. */
    fun clean(name: String): String? = name.map { if (it.isISOControl() || it in "/\\:*?\"<>|") ' ' else it }.joinToString("")
        .replace(Regex("\\s+"), " ").trim().trimStart('.').trim().let { if (it.length <= LONGEST) it else cut(it) }.ifEmpty { null }

    /** Never cuts an emoji in two. */
    private fun cut(name: String) = name.substring(0, if (name[LONGEST - 1].isHighSurrogate()) LONGEST - 1 else LONGEST).trim()
}
