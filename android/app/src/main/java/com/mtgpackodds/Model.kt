package com.mtgpackodds

import android.content.Context
import org.json.JSONObject

data class OutcomeOdds(
    val label: String,
    val pct: Double?,
    val pctText: String?,
    val pool: Int?,
    val poolLabel: String?,
    val note: String?
) {
    /** Display string for the published rate, exactly as WotC gives it. */
    fun pctDisplay(): String = when {
        pct != null -> formatPct(pct)
        pctText != null -> pctText
        else -> "—"
    }
}

data class SlotOdds(
    val name: String,
    val countText: String,
    val countValue: Double,
    val note: String?,
    val outcomes: List<OutcomeOdds>
)

data class PackOdds(
    val type: String,
    val cardsPerPack: Int,
    val packsPerBox: Int?,
    val msrp: Double?,
    val slots: List<SlotOdds>
)

data class OddsSet(
    val setCode: String,
    val setName: String,
    val releaseDate: String?,
    val articleUrl: String,
    val articleTitle: String?,
    val notes: List<String>,
    val packs: List<PackOdds>
)

fun formatPct(pct: Double): String {
    return if (pct == pct.toLong().toDouble()) {
        "${pct.toLong()}%"
    } else {
        "${trimZeros(pct)}%"
    }
}

fun trimZeros(v: Double): String {
    var s = String.format(java.util.Locale.US, "%.2f", v)
    if (s.contains(".")) {
        s = s.trimEnd('0').trimEnd('.')
    }
    return s
}

fun formatNum(v: Double): String = trimZeros(v)

private fun countValueOf(raw: Any?): Double {
    return when (raw) {
        is Number -> raw.toDouble()
        is String -> {
            val parts = raw.split("-").mapNotNull { it.trim().toDoubleOrNull() }
            when {
                parts.size == 2 -> (parts[0] + parts[1]) / 2.0
                parts.size == 1 -> parts[0]
                else -> 1.0
            }
        }
        else -> 1.0
    }
}

private fun countTextOf(raw: Any?): String {
    return when (raw) {
        is Number -> {
            val d = raw.toDouble()
            if (d == d.toLong().toDouble()) d.toLong().toString() else raw.toString()
        }
        is String -> raw
        else -> "1"
    }
}

private fun optStringOrNull(o: JSONObject, key: String): String? {
    if (!o.has(key) || o.isNull(key)) return null
    return o.optString(key, "").ifEmpty { null }
}

private fun parseOutcome(o: JSONObject): OutcomeOdds {
    val pct = if (o.has("pct") && !o.isNull("pct")) o.optDouble("pct") else null
    val pool = if (o.has("pool") && !o.isNull("pool")) o.optInt("pool") else null
    return OutcomeOdds(
        label = o.optString("label", ""),
        pct = pct,
        pctText = optStringOrNull(o, "pctText"),
        pool = pool,
        poolLabel = optStringOrNull(o, "poolLabel"),
        note = optStringOrNull(o, "note")
    )
}

private fun parseSlot(o: JSONObject): SlotOdds {
    val rawCount = o.opt("count")
    val outcomes = mutableListOf<OutcomeOdds>()
    val arr = o.optJSONArray("outcomes")
    if (arr != null) {
        for (i in 0 until arr.length()) outcomes.add(parseOutcome(arr.getJSONObject(i)))
    }
    return SlotOdds(
        name = o.optString("name", ""),
        countText = countTextOf(rawCount),
        countValue = countValueOf(rawCount),
        note = optStringOrNull(o, "note"),
        outcomes = outcomes
    )
}

private fun parsePack(o: JSONObject): PackOdds {
    val slots = mutableListOf<SlotOdds>()
    val arr = o.optJSONArray("slots")
    if (arr != null) {
        for (i in 0 until arr.length()) slots.add(parseSlot(arr.getJSONObject(i)))
    }
    return PackOdds(
        type = o.optString("type", ""),
        cardsPerPack = o.optInt("cardsPerPack", 0),
        packsPerBox = if (o.has("packsPerBox") && !o.isNull("packsPerBox")) o.optInt("packsPerBox") else null,
        msrp = if (o.has("msrp") && !o.isNull("msrp")) o.optDouble("msrp") else null,
        slots = slots
    )
}

fun parseSet(json: String): OddsSet {
    val o = JSONObject(json)
    val notes = mutableListOf<String>()
    val nArr = o.optJSONArray("notes")
    if (nArr != null) {
        for (i in 0 until nArr.length()) notes.add(nArr.optString(i))
    }
    val packs = mutableListOf<PackOdds>()
    val pArr = o.optJSONArray("packs")
    if (pArr != null) {
        for (i in 0 until pArr.length()) packs.add(parsePack(pArr.getJSONObject(i)))
    }
    return OddsSet(
        setCode = o.optString("setCode", ""),
        setName = o.optString("setName", ""),
        releaseDate = optStringOrNull(o, "releaseDate"),
        articleUrl = o.optString("articleUrl", ""),
        articleTitle = optStringOrNull(o, "articleTitle"),
        notes = notes,
        packs = packs
    )
}

object OddsRepository {
    @Volatile
    private var cached: List<OddsSet>? = null

    fun load(context: Context): List<OddsSet> {
        cached?.let { return it }
        val result = mutableListOf<OddsSet>()
        try {
            val indexText = context.assets.open("sets/index.json").bufferedReader().use { it.readText() }
            val files = JSONObject(indexText).optJSONArray("files")
            if (files != null) {
                for (i in 0 until files.length()) {
                    val name = files.optString(i)
                    try {
                        val text = context.assets.open("sets/$name").bufferedReader().use { it.readText() }
                        result.add(parseSet(text))
                    } catch (e: Exception) {
                        // Skip a malformed set file rather than failing the whole list.
                    }
                }
            }
        } catch (e: Exception) {
            // No index: app shows an empty list with a note.
        }
        val sorted = result.sortedByDescending { it.releaseDate ?: "" }
        cached = sorted
        return sorted
    }
}

// ---------- Expected value (Scryfall prices, precomputed per set) ----------

data class EvPack(
    val type: String,
    val evPerPack: Double,
    val evPerBox: Double?,
    val coveragePct: Int,
    val pricedOutcomes: Int,
    val totalOutcomes: Int
)

data class EvSet(
    val setCode: String,
    val generatedAt: String?,
    val packs: List<EvPack>
)

fun formatMoney(v: Double): String =
    "$" + String.format(java.util.Locale.US, "%,.2f", v)

object EvRepository {
    @Volatile
    private var cached: Map<String, EvSet>? = null

    fun load(context: Context): Map<String, EvSet> {
        cached?.let { return it }
        val result = mutableMapOf<String, EvSet>()
        try {
            val indexText = context.assets.open("ev/index.json").bufferedReader().use { it.readText() }
            val files = JSONObject(indexText).optJSONArray("files")
            if (files != null) {
                for (i in 0 until files.length()) {
                    val name = files.optString(i)
                    try {
                        val text = context.assets.open("ev/$name").bufferedReader().use { it.readText() }
                        val o = JSONObject(text)
                        val packs = mutableListOf<EvPack>()
                        val pArr = o.optJSONArray("packs")
                        if (pArr != null) {
                            for (j in 0 until pArr.length()) {
                                val p = pArr.getJSONObject(j)
                                packs.add(
                                    EvPack(
                                        type = p.optString("type", ""),
                                        evPerPack = p.optDouble("evPerPack", 0.0),
                                        evPerBox = if (p.has("evPerBox") && !p.isNull("evPerBox")) p.optDouble("evPerBox") else null,
                                        coveragePct = p.optInt("coveragePct", 0),
                                        pricedOutcomes = p.optInt("pricedOutcomes", 0),
                                        totalOutcomes = p.optInt("totalOutcomes", 0)
                                    )
                                )
                            }
                        }
                        val code = o.optString("setCode", "")
                        if (code.isNotEmpty()) {
                            result[code] = EvSet(code, optStringOrNull(o, "generatedAt"), packs)
                        }
                    } catch (e: Exception) {
                        // Skip a malformed EV file.
                    }
                }
            }
        } catch (e: Exception) {
            // No EV data bundled: cards simply don't show.
        }
        cached = result
        return result
    }
}
