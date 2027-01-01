package com.pocketflow.dictation

import android.content.Context
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class HistoryEntry(val id: String, val draft: TranscriptDraft)
internal data class PersonalRecords(val rules: List<TermRule> = emptyList(), val history: List<HistoryEntry> = emptyList())

internal object Personalization {
    private val mutableLatest = MutableStateFlow<TranscriptDraft?>(null)
    val latest = mutableLatest.asStateFlow()
    private val lock = Any()
    // The decrypted records are shared only within the app process.
    private var cache: PersonalRecords? = null

    private fun preferences(context: Context) = context.getSharedPreferences("transcript_options", Context.MODE_PRIVATE)
    fun options(context: Context): EditOptions = preferences(context).let {
        EditOptions(it.getBoolean("format", true), it.getBoolean("fillers", false), it.getBoolean("vocabulary", true))
    }
    fun setOptions(context: Context, options: EditOptions) {
        preferences(context).edit().putBoolean("format", options.format).putBoolean("fillers", options.fillers)
            .putBoolean("vocabulary", options.vocabulary).apply()
    }

    fun historyEnabled(context: Context) = preferences(context).getBoolean("history", false)
    fun setHistory(context: Context, enabled: Boolean) {
        synchronized(lock) { preferences(context).edit().putBoolean("history", enabled).apply() }
    }

    fun draft(context: Context, raw: String): TranscriptDraft {
        val options = options(context)
        val rules = if (options.vocabulary) runCatching { records(context).rules }.getOrDefault(emptyList()) else emptyList()
        return TranscriptEditing.edit(raw, options, rules)
    }

    fun show(draft: TranscriptDraft) {
        if (draft.raw.isNotBlank()) mutableLatest.value = draft
    }

    fun dismiss() { mutableLatest.value = null }

    fun archive(context: Context, draft: TranscriptDraft) {
        if (draft.raw.isBlank()) return
        synchronized(lock) {
            if (!historyEnabled(context)) return
            val previous = records(context)
            write(context, previous.copy(history = listOf(HistoryEntry(UUID.randomUUID().toString(), draft)) + previous.history))
        }
    }

    fun saveRule(
        context: Context, heard: String, preferred: String, enabled: Boolean = true, original: TermRule? = null,
    ): PersonalRecords = synchronized(lock) {
        val rule = TermRule(heard.trim(), preferred.trim(), enabled)
        require(rule.heard.isNotBlank() && rule.preferred.isNotBlank() &&
            rule.heard != rule.preferred && '\n' !in rule.heard && '\n' !in rule.preferred) {
            "Enter a heard term and a different preferred spelling."
        }
        val previous = records(context)
        require(original == null || previous.rules.none { it != original && it.heard.equals(rule.heard, true) }) {
            "A correction for this phrase already exists."
        }
        val retained = previous.rules.filterNot { it == original || it.heard.equals(rule.heard, true) }
        write(context, previous.copy(rules = retained + rule))
    }

    fun removeRule(context: Context, rule: TermRule) = synchronized(lock) {
        val previous = records(context)
        write(context, previous.copy(rules = previous.rules - rule))
    }

    fun removeHistory(context: Context, id: String?) = synchronized(lock) {
        val previous = records(context)
        write(context, previous.copy(history = if (id == null) emptyList() else previous.history.filterNot { it.id == id }))
    }

    fun records(context: Context): PersonalRecords = synchronized(lock) {
        cache ?: (file(context).read()?.let { decode(JSONObject(it.toString(Charsets.UTF_8))) } ?: PersonalRecords())
            .also { cache = it }
    }

    private fun write(context: Context, records: PersonalRecords): PersonalRecords {
        if (records.rules.isEmpty() && records.history.isEmpty()) file(context).delete()
        else file(context).write(encode(records).toString().toByteArray())
        cache = records
        return records
    }

    private fun file(context: Context) = PrivateFile(context, "personalization.enc", "pocketflow-personalization-v1")

    private fun encode(records: PersonalRecords) = JSONObject().apply {
        put("rules", JSONArray(records.rules.map { JSONObject().put("heard", it.heard).put("preferred", it.preferred).put("enabled", it.enabled) }))
        put("history", JSONArray(records.history.map { JSONObject().put("id", it.id)
            .put("raw", it.draft.raw).put("processed", it.draft.processed) }))
    }

    private fun decode(json: JSONObject): PersonalRecords {
        val rules = json.getJSONArray("rules")
        val history = json.getJSONArray("history")
        return PersonalRecords(
            List(rules.length()) { rules.getJSONObject(it).let { rule -> TermRule(rule.getString("heard"), rule.getString("preferred"), rule.optBoolean("enabled", true)) } },
            List(history.length()) { history.getJSONObject(it).let { entry ->
                HistoryEntry(entry.getString("id"), TranscriptDraft(entry.getString("raw"), entry.getString("processed")))
            } },
        )
    }
}
