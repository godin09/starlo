package com.visteon.connect.voice

sealed interface VoiceCommandIntent {
    data class Music(val action: String, val detail: String) : VoiceCommandIntent
    data class SearchPlace(val query: String) : VoiceCommandIntent
    data class CallContact(val contactQuery: String) : VoiceCommandIntent
    data class PowerBlocked(val actionName: String) : VoiceCommandIntent
    data class Rejected(val reason: String) : VoiceCommandIntent
}

data class LocalIntentPreview(
    val accepted: Boolean,
    val summary: String,
    val intent: VoiceCommandIntent,
)

object LocalVoiceIntentPreview {
    private val wsRe = Regex("""\s+""")
    private val negRe = Regex("""\b(don'?t|do not|cannot|can'?t|never|not|no|cancel|abort)\b""")
    private val sepRe = Regex("""(,|;|&|\+|\b(and|then|or)\b)""")
    private val navVoiceRe = Regex("""\b(navigation\s+voice|nav\s+voice|guidance\s+voice|voice\s+guidance|assistant)\b""")
    private val volPrefixRe = Regex("""^(?:set\s+)?(?:speaker\s+)?volume(?:\s+to)?\s+(.+)$""")
    private val searchPrefixRe = Regex("""^(?:find|search(?:\s+for)?|navigate\s+to|take\s+me\s+to|directions\s+to)\s+(.+)$""")
    private val callPrefixRe = Regex("""^(?:call|dial|phone)\s+(.+)$""")
    private val intRe = Regex("""^[0-9]{1,3}$""")

    private fun ok(summary: String, intent: VoiceCommandIntent) =
        LocalIntentPreview(true, summary, intent)

    private fun reject(reason: String) =
        LocalIntentPreview(false, reason, VoiceCommandIntent.Rejected(reason))

    fun parse(raw: String): LocalIntentPreview {
        var s = raw.trim().lowercase()
        while (s.isNotEmpty() && (s.endsWith('.') || s.endsWith('!') || s.endsWith('?'))) {
            s = s.dropLast(1)
        }
        s = s.replace(wsRe, " ").trim()

        if (s.isEmpty()) return reject("Rejected: empty transcript.")
        if (negRe.containsMatchIn(s)) return reject("Rejected: negated command.")
        if (sepRe.containsMatchIn(s)) return reject("Rejected: only one action per utterance.")
        if (navVoiceRe.containsMatchIn(s) || (s.contains("mute") && (s.contains("navigation") || s.contains("voice") || s.contains("guidance")))) {
            return reject("Unsupported: navigation voice mute is controlled separately from speaker audio.")
        }

        // Power commands: never executed over speech or BLE
        if (s in setOf("power off", "shut down", "shutdown", "turn off cluster", "turn off system")) {
            val msg = "Blocked: Power off requires deliberate confirmation on the Pi touchscreen (stationary bench mode)."
            return LocalIntentPreview(false, msg, VoiceCommandIntent.PowerBlocked("Power off"))
        }
        if (s in setOf("restart", "reboot", "restart cluster", "restart system", "reboot system")) {
            val msg = "Blocked: Restart requires deliberate confirmation on the Pi touchscreen (stationary bench mode)."
            return LocalIntentPreview(false, msg, VoiceCommandIntent.PowerBlocked("Restart"))
        }

        // Conversational requests resolve to a search. The user still picks a result.
        val nearbyQuery = when (s) {
            "where can i get petrol", "where can i refuel", "i need petrol" -> "petrol station"
            "where can i eat", "where can i get food", "i am hungry", "i'm hungry" -> "restaurant"
            "where can i get biryani" -> "biryani"
            "where is the nearest hospital", "is there a hospital nearby" -> "hospital"
            else -> null
        }
        if (nearbyQuery != null) {
            return ok("Search place: \"$nearbyQuery\"", VoiceCommandIntent.SearchPlace(nearbyQuery))
        }

        // Navigation search ("find a hospital", "search for [place]")
        searchPrefixRe.matchEntire(s)?.let { m ->
            var q = m.groupValues[1].trim()
            for (article in listOf("a ", "an ", "the ", "nearby ", "nearest ")) {
                if (q.startsWith(article) && q.length > article.length) {
                    q = q.removePrefix(article).trim()
                }
            }
            if (q.length < 2) return reject("Rejected: destination query is too short.")
            if (q.toByteArray(Charsets.UTF_8).size > 48) {
                return reject("Rejected: destination query exceeds 48 UTF-8 bytes.")
            }
            return ok("Search place: \"$q\"", VoiceCommandIntent.SearchPlace(q))
        }

        // Call contact ("call [name]") — local confirmation only, never auto-dials
        callPrefixRe.matchEntire(s)?.let { m ->
            val name = m.groupValues[1].trim()
            if (name.length < 2) return reject("Rejected: contact name is too short.")
            if (name.toByteArray(Charsets.UTF_8).size > 48) {
                return reject("Rejected: contact name exceeds 48 UTF-8 bytes.")
            }
            return ok("Call preview: \"$name\" (confirmation required; never auto-dials)", VoiceCommandIntent.CallContact(name))
        }

        // Closed music / volume / mute grammar
        return when {
            s in setOf("play", "play music", "resume", "resume music", "start music", "unpause", "unpause music") ->
                ok("MEDIA_CONTROL Play (phone audio)", VoiceCommandIntent.Music("MEDIA_CONTROL", "Play"))
            s.startsWith("play ") ->
                reject("Unsupported: playing a specific song is not supported; say 'play music' to resume.")
            s in setOf("pause", "pause music", "stop music") ->
                ok("MEDIA_CONTROL Pause (phone audio)", VoiceCommandIntent.Music("MEDIA_CONTROL", "Pause"))
            s == "stop" ->
                reject("Rejected: ambiguous 'stop'; say 'pause music'.")
            s in setOf("skip", "skip track", "skip song", "next", "next track", "next song") ->
                ok("MEDIA_CONTROL Next (phone audio)", VoiceCommandIntent.Music("MEDIA_CONTROL", "Next"))
            s in setOf("previous", "previous track", "previous song", "prev", "last song", "last track") ->
                ok("MEDIA_CONTROL Previous (phone audio)", VoiceCommandIntent.Music("MEDIA_CONTROL", "Previous"))
            s in setOf("mute", "mute speaker", "mute audio", "speaker mute") ->
                ok("SET_SPEAKER_MUTE true (phone audio)", VoiceCommandIntent.Music("SET_SPEAKER_MUTE", "true"))
            s in setOf("unmute", "unmute speaker", "unmute audio", "speaker unmute") ->
                ok("SET_SPEAKER_MUTE false (phone audio)", VoiceCommandIntent.Music("SET_SPEAKER_MUTE", "false"))
            s in setOf("volume up", "turn volume up", "turn up volume", "increase volume", "louder") ->
                ok("SET_SPEAKER_VOLUME +5% (phone audio)", VoiceCommandIntent.Music("SET_SPEAKER_VOLUME", "+5%"))
            s in setOf("volume down", "turn volume down", "turn down volume", "decrease volume", "lower volume", "quieter") ->
                ok("SET_SPEAKER_VOLUME -5% (phone audio)", VoiceCommandIntent.Music("SET_SPEAKER_VOLUME", "-5%"))
            else -> {
                val m = volPrefixRe.matchEntire(s)
                if (m != null) {
                    var arg = m.groupValues[1].trim()
                    if (arg.endsWith(" percent")) arg = arg.dropLast(8).trim()
                    else if (arg.endsWith("%")) arg = arg.dropLast(1).trim()
                    val v = if (intRe.matches(arg)) arg.toIntOrNull() else null
                    if (v == null || v !in 0..100) {
                        reject("Rejected: volume must be a whole number from 0 to 100.")
                    } else {
                        ok("SET_SPEAKER_VOLUME $v% (phone audio)", VoiceCommandIntent.Music("SET_SPEAKER_VOLUME", "$v%"))
                    }
                } else {
                    reject("Unsupported or unrecognized command.")
                }
            }
        }
    }
}