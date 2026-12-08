package com.reelcounter.data

import com.reelcounter.analytics.ActivityHandoff
import com.reelcounter.analytics.ForegroundState
import com.reelcounter.analytics.Visit
import org.json.JSONException
import org.json.JSONObject

internal object ForegroundStateCodec {
    fun encode(state: ForegroundState): String = JSONObject().apply {
        put("candidates", JSONObject(state.candidates))
        put("entries", JSONObject(state.entries))
        state.interactive?.let { put("interactive", it) }
        state.locked?.let { put("locked", it) }
        put("known", state.known)
        state.visit?.let { put("visit", encodeVisit(it)) }
        state.handoff?.let {
            put("handoff", JSONObject().put("visit", encodeVisit(it.visit))
                .put("activity", it.activity).put("pausedAt", it.pausedAt))
        }
    }.toString()

    private fun encodeVisit(visit: Visit) =
        JSONObject().put("package", visit.packageId).put("start", visit.start).put("open", visit.open)

    private fun decodeVisit(json: JSONObject) = Visit(json.getString("package"), json.getLong("start"), json.getBoolean("open"))

    fun decode(encoded: String): ForegroundState = try {
        decodeState(encoded)
    } catch (_: JSONException) {
        ForegroundState()
    }

    private fun decodeState(encoded: String): ForegroundState {
        if (encoded.isBlank()) return ForegroundState()
        val json = JSONObject(encoded)
        val candidates = json.getJSONObject("candidates")
        val entries = json.getJSONObject("entries")
        return ForegroundState(
            candidates.keys().asSequence().associateWith(candidates::getString),
            json.optBoolean("interactive").takeIf { json.has("interactive") },
            json.optBoolean("locked").takeIf { json.has("locked") },
            json.optBoolean("known"),
            json.optJSONObject("visit")?.let(::decodeVisit),
            entries.keys().asSequence().associateWith(entries::getLong),
            json.optJSONObject("handoff")?.let {
                ActivityHandoff(decodeVisit(it.getJSONObject("visit")), it.getString("activity"), it.getLong("pausedAt"))
            },
        )
    }
}
