package io.github.xiaoyuto233.quotadeck.ui.account

/**
 * Smart mobile clipboard parser for Alibaba Cloud / Volcengine AccessKey pairs.
 * Supports JSON, CSV exports, key:value lines, or raw 2-line copies (`LTAI...` / `AKLT...`).
 */
object AkSkClipboardParser {

    data class ParsedPair(
        val accessKeyId: String,
        val accessKeySecret: String,
    )

    fun parse(raw: String?): ParsedPair? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null

        // 1. Key-value / JSON pattern matching
        val akPattern = Regex(
            """(?i)(?:access[_\s-]?key[_\s-]?id|ak)\s*["':=\t, ]+\s*["']?([A-Za-z0-9+/=_-]{12,80})["']?""",
        )
        val skPattern = Regex(
            """(?i)(?:access[_\s-]?key[_\s-]?secret|secret[_\s-]?access[_\s-]?key|secret[_\s-]?key|sk)\s*["':=\t, ]+\s*["']?([A-Za-z0-9+/=_-]{16,120})["']?""",
        )
        val akMatch = akPattern.find(text)?.groupValues?.getOrNull(1)
        val skMatch = skPattern.find(text)?.groupValues?.getOrNull(1)
        if (!akMatch.isNullOrBlank() && !skMatch.isNullOrBlank()) {
            return ParsedPair(akMatch, skMatch)
        }

        // 2. CSV row (e.g. header row + data row: "LTAI...,secret...")
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (line in lines.asReversed()) {
            val cols = line.split(',', '\t').map { it.trim().trim('"') }.filter { it.isNotEmpty() }
            if (cols.size >= 2 &&
                !cols[0].contains("AccessKey", ignoreCase = true) &&
                cols[0].length >= 12 &&
                cols[1].length >= 16
            ) {
                return ParsedPair(cols[0], cols[1])
            }
        }

        // 3. Plain 2-line clipboard paste
        if (lines.size == 2 && lines[0].length >= 12 && lines[1].length >= 16 &&
            !lines[0].contains(' ') && !lines[1].contains(' ')
        ) {
            return ParsedPair(lines[0], lines[1])
        }

        return null
    }
}
