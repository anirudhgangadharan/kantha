package com.pocketflow.dictation

import java.util.Locale

internal data class EditOptions(val format: Boolean = true, val fillers: Boolean = false, val vocabulary: Boolean = true)
internal data class TermRule(val heard: String, val preferred: String, val enabled: Boolean = true)
internal data class TranscriptDraft(val raw: String, val processed: String) {
    val changed get() = raw != processed
    fun text(original: Boolean) = if (original) raw else processed
}

internal object TranscriptEditing {
    // Keep literal speech, code, links and addresses as protected spans.
    private val literals = Regex("""https?://\S+|[\w.+-]+@[\w.-]+\.[A-Za-z]{2,}|`[^`]*`|"[^"\n]*"|“[^”\n]*”|(?<![\p{L}\p{N}])'[^'\n]+'(?![\p{L}\p{N}])""")
    private val filler = Regex("""(?<![\p{L}\p{N}_@./:'’+#-])(?:[Uu]m|[Uu]h|[Ee]rm)(?![\p{L}\p{N}_@./:'’+#-])(?:,\s*)?(?:[ \t]+|$)?""")
    private val standaloneI = Regex("""(?<![\p{L}\p{N}_./@+#-])i(?![\p{L}\p{N}_./@+#-])""")
    private val spacing = Regex("""[ \t]+([,!?;]|\.(?![0-9]))""")
    private val extraSpace = Regex("""[ \t]{2,}""")
    private val sentenceLead = Regex("""(^|[!?]|\.(?=\s))([ \t]*)([a-z]+)\b""")
    private val safeLeads = setOf(
        "a", "an", "the", "please", "thanks", "hello", "hi", "yes", "no",
        "we", "you", "he", "she", "it", "they", "this", "that", "there", "do", "don't",
        "can", "could", "will", "would", "when", "where", "what", "why", "how", "are", "is", "thank",
        "check", "call", "send", "keep", "meet", "open", "save", "read", "take",
    )

    fun edit(raw: String, options: EditOptions, rules: List<TermRule> = emptyList()): TranscriptDraft {
        if (raw.isBlank()) return TranscriptDraft(raw, raw)
        val map = if (options.vocabulary) rules.filter { it.enabled }.associate { it.heard.lowercase(Locale.ROOT) to it.preferred } else emptyMap()
        val replace = if (map.isEmpty()) null else Regex(
            "(?<![\\p{L}\\p{N}_])(?:"
                + map.keys.sortedByDescending(String::length).joinToString("|", transform = Regex::escape)
                + ")(?![\\p{L}\\p{N}_])",
            RegexOption.IGNORE_CASE,
        )
        fun plain(text: String, first: Boolean): String {
            var out = text
            if (options.fillers) out = filler.replace(out, "")
            if (options.format) {
                out = spacing.replace(out, "$1")
                out = extraSpace.replace(out, " ")
                out = standaloneI.replace(out, "I")
                out = sentenceLead.replace(out) { match ->
                    val prefix = match.groupValues[1]
                    val word = match.groupValues[3]
                    if ((prefix.isNotEmpty() || first) && word in safeLeads) {
                        prefix + match.groupValues[2] + word.replaceFirstChar { it.titlecase(Locale.ROOT) }
                    } else match.value
                }
            }
            if (replace != null) out = replace.replace(out) { map[it.value.lowercase(Locale.ROOT)] ?: it.value }
            return out
        }
        val result = buildString {
            var position = 0
            for (part in literals.findAll(raw)) {
                append(plain(raw.substring(position, part.range.first), position == 0))
                append(part.value)
                position = part.range.last + 1
            }
            append(plain(raw.substring(position), position == 0))
        }
        return TranscriptDraft(raw, if (options.format || options.fillers) result.trim() else result)
    }
}
