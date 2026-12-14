package com.mtgpackodds

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * The live-box state shared by the Tracker screen and Break Watch:
 * which set/pack is being opened, how many packs are off the box, and
 * how many hits of each category have been logged. Persisted as a
 * small JSON file so a box survives the app being closed mid-break.
 */
data class TrackerState(
    val setCode: String,
    val packType: String,
    val opened: Int,
    val hits: Map<String, Int>
)

private fun trackerFile(context: Context): File = File(context.filesDir, "tracker.json")

fun loadTracker(context: Context): TrackerState? {
    return try {
        val f = trackerFile(context)
        if (!f.exists()) return null
        val o = JSONObject(f.readText())
        val hits = mutableMapOf<String, Int>()
        val h = o.optJSONObject("hits")
        if (h != null) {
            val keys = h.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                hits[k] = h.optInt(k)
            }
        }
        TrackerState(
            setCode = o.optString("setCode", ""),
            packType = o.optString("packType", ""),
            opened = o.optInt("opened", 0),
            hits = hits
        )
    } catch (e: Exception) {
        null
    }
}

fun saveTracker(context: Context, state: TrackerState) {
    try {
        val hits = JSONObject()
        for ((k, v) in state.hits) hits.put(k, v)
        val o = JSONObject()
        o.put("setCode", state.setCode)
        o.put("packType", state.packType)
        o.put("opened", state.opened)
        o.put("hits", hits)
        trackerFile(context).writeText(o.toString())
    } catch (e: Exception) {
        // Non-fatal: tracking still works in memory.
    }
}
