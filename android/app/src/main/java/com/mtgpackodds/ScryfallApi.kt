package com.mtgpackodds

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** One printing of a card, as resolved from Scryfall. */
data class CardPrint(
    val scryfallId: String,
    val name: String,
    val setCode: String,
    val setName: String,
    val collectorNumber: String,
    val rarity: String,
    val finishes: List<String>,
    val priceNonfoil: Double?,
    val priceFoil: Double?,
    val priceEtched: Double?,
    val imageUrl: String?,
    /** Printed reskin name when it differs from [name] (e.g. SDS
     *  "Benny Russell, Dreamer" for Mikaeus, the Lunarch). */
    val flavorName: String? = null,
    /** Scryfall frame_effects (e.g. "showcase", "extendedart",
     *  "shatteredglass") — used by Break Watch to classify a pulled
     *  card into a tracker category. */
    val frameEffects: List<String> = emptyList(),
    /** Scryfall border_color ("borderless", "black", ...). */
    val borderColor: String = "",
    /** Scryfall language code ("en", "ja", ...). */
    val lang: String = "en",
    val fullArt: Boolean = false,
) {
    fun priceFor(finish: String): Double? = when (finish) {
        "foil" -> priceFoil
        "etched" -> priceEtched
        else -> priceNonfoil
    }

    /** Best finish to assume when the user's session default is not
     *  offered by this printing: keep the default if available, else
     *  foil if it exists, else whatever the printing has. */
    fun resolveFinish(preferred: String): String = when {
        finishes.contains(preferred) -> preferred
        finishes.contains("foil") -> "foil"
        else -> finishes.firstOrNull() ?: "nonfoil"
    }
}

/**
 * Minimal Scryfall client (no third-party HTTP/JSON deps — plain
 * HttpURLConnection + org.json, on the IO dispatcher).
 *
 * Prices are Scryfall's, which mirror TCGplayer market price.
 * Scryfall asks API clients to send an identifying User-Agent and to
 * keep request rates modest; batch price refresh uses /cards/collection
 * (75 identifiers per call) for exactly that reason.
 */
object ScryfallApi {

    private const val BASE = "https://api.scryfall.com"
    private const val USER_AGENT = "MtgPackOdds/0.2 (personal collection app)"

    /** Exact printing by set code + collector number. Null on 404. */
    suspend fun bySetNumber(setCode: String, collectorNumber: String): CardPrint? {
        val set = URLEncoder.encode(setCode.lowercase(), "UTF-8")
        val num = URLEncoder.encode(collectorNumber.lowercase(), "UTF-8")
        val json = get("$BASE/cards/$set/$num") ?: return null
        return parseCard(json)
    }

    /** Best single match for a (possibly imperfect OCR) card name. */
    suspend fun byFuzzyName(name: String): CardPrint? {
        val q = URLEncoder.encode(name, "UTF-8")
        val json = get("$BASE/cards/named?fuzzy=$q") ?: return null
        return parseCard(json)
    }

    /** All printings of an exact card name, newest first. */
    suspend fun printingsOf(name: String): List<CardPrint> {
        val q = URLEncoder.encode("!\"$name\"", "UTF-8")
        val json = get("$BASE/cards/search?q=$q&unique=prints&order=released&dir=desc")
            ?: return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { i ->
            data.optJSONObject(i)?.let { parseCard(it) }
        }
    }

    /**
     * Batch price/fetch for many printings at once.
     * Keys of the returned map are "set|number" (lowercase).
     */
    suspend fun fetchCollection(
        identifiers: List<Pair<String, String>>,
    ): Map<String, CardPrint> = withContext(Dispatchers.IO) {
        val out = mutableMapOf<String, CardPrint>()
        for (chunk in identifiers.chunked(75)) {
            val body = JSONObject().apply {
                put("identifiers", JSONArray().apply {
                    for ((set, num) in chunk) {
                        put(JSONObject().apply {
                            put("set", set.lowercase())
                            put("collector_number", num)
                        })
                    }
                })
            }
            val json = post("$BASE/cards/collection", body.toString()) ?: continue
            val data = json.optJSONArray("data") ?: continue
            for (i in 0 until data.length()) {
                val card = data.optJSONObject(i)?.let { parseCard(it) } ?: continue
                out["${card.setCode}|${card.collectorNumber.lowercase()}"] = card
            }
        }
        out
    }

    private fun stringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            arr.optString(i).takeIf { it.isNotEmpty() }?.let { out.add(it) }
        }
        return out
    }

    private fun parseCard(json: JSONObject): CardPrint {
        val prices = json.optJSONObject("prices")
        fun price(key: String): Double? {
            val v = prices?.optString(key, "") ?: ""
            return v.toDoubleOrNull()
        }
        var image = json.optJSONObject("image_uris")?.optString("normal")
        if (image.isNullOrEmpty()) {
            val faces = json.optJSONArray("card_faces")
            image = faces?.optJSONObject(0)?.optJSONObject("image_uris")
                ?.optString("normal")
        }
        val finishesJson = json.optJSONArray("finishes")
        val finishes = mutableListOf<String>()
        if (finishesJson != null) {
            for (i in 0 until finishesJson.length()) {
                finishesJson.optString(i).takeIf { it.isNotEmpty() }?.let { finishes.add(it) }
            }
        }
        return CardPrint(
            scryfallId = json.optString("id"),
            name = json.optString("name"),
            setCode = json.optString("set"),
            setName = json.optString("set_name"),
            collectorNumber = json.optString("collector_number"),
            rarity = json.optString("rarity"),
            finishes = finishes.ifEmpty { listOf("nonfoil") },
            priceNonfoil = price("usd"),
            priceFoil = price("usd_foil"),
            priceEtched = price("usd_etched"),
            imageUrl = image?.takeIf { it.isNotEmpty() },
            flavorName = json.optString("flavor_name").takeIf { it.isNotEmpty() }
                ?: json.optString("printed_name").takeIf { it.isNotEmpty() },
            frameEffects = stringList(json.optJSONArray("frame_effects")),
            borderColor = json.optString("border_color"),
            lang = json.optString("lang", "en"),
            fullArt = json.optBoolean("full_art", false),
        )
    }

    private suspend fun get(url: String): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
                connectTimeout = 15_000
                readTimeout = 15_000
            }
            if (conn.responseCode != 200) return@runCatching null
            val text = BufferedReader(InputStreamReader(conn.inputStream)).readText()
            JSONObject(text)
        }.getOrNull()
    }

    private suspend fun post(url: String, body: String): JSONObject? =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json")
                    connectTimeout = 15_000
                    readTimeout = 20_000
                }
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode != 200) return@runCatching null
                val text = BufferedReader(InputStreamReader(conn.inputStream)).readText()
                JSONObject(text)
            }.getOrNull()
        }
}
