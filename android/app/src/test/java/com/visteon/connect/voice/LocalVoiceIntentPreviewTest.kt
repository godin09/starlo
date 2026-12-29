package com.visteon.connect.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalVoiceIntentPreviewTest {
    @Test
    fun conversationalRequestsOnlySuggestPlaces() {
        for ((phrase, query) in mapOf(
            "Where can I get petrol?" to "petrol station",
            "I'm hungry" to "restaurant",
            "Where can I get biryani?" to "biryani",
            "Is there a hospital nearby?" to "hospital",
        )) {
            assertEquals(VoiceCommandIntent.SearchPlace(query), LocalVoiceIntentPreview.parse(phrase).intent)
        }
        assertFalse(LocalVoiceIntentPreview.parse("I am not hungry").accepted)
        assertFalse(LocalVoiceIntentPreview.parse("I need petrol and call home").accepted)
    }

    @Test
    fun acceptsClosedMusicCommands() {
        assertTrue(LocalVoiceIntentPreview.parse("Play music!").accepted)
        assertTrue(LocalVoiceIntentPreview.parse("pause").accepted)
        assertTrue(LocalVoiceIntentPreview.parse("skip song").accepted)
        assertTrue(LocalVoiceIntentPreview.parse("previous track").accepted)
        assertTrue(LocalVoiceIntentPreview.parse("volume up").accepted)
        assertTrue(LocalVoiceIntentPreview.parse("volume 35 percent").accepted)
        assertTrue(LocalVoiceIntentPreview.parse("mute speaker").accepted)
    }

    @Test
    fun parsesNavigationSearchAndEnforcesUtf8Limit() {
        val hospital = LocalVoiceIntentPreview.parse("Find a hospital")
        assertTrue(hospital.accepted)
        assertEquals(VoiceCommandIntent.SearchPlace("hospital"), hospital.intent)

        val place = LocalVoiceIntentPreview.parse("Search for Gandhipuram")
        assertTrue(place.accepted)
        assertEquals(VoiceCommandIntent.SearchPlace("gandhipuram"), place.intent)

        val tooLong = LocalVoiceIntentPreview.parse("search for " + "a".repeat(49))
        assertFalse(tooLong.accepted)
    }

    @Test
    fun parsesCallPreviewAndBlocksPowerCommands() {
        val call = LocalVoiceIntentPreview.parse("Call Mom")
        assertTrue(call.accepted)
        assertEquals(VoiceCommandIntent.CallContact("mom"), call.intent)

        val powerOff = LocalVoiceIntentPreview.parse("Power off")
        assertFalse(powerOff.accepted)
        assertTrue(powerOff.intent is VoiceCommandIntent.PowerBlocked)

        val restart = LocalVoiceIntentPreview.parse("Restart")
        assertFalse(restart.accepted)
        assertTrue(restart.intent is VoiceCommandIntent.PowerBlocked)
    }

    @Test
    fun rejectsNegationAmbiguityInvalidAndUnsupported() {
        assertFalse(LocalVoiceIntentPreview.parse("don't pause").accepted)
        assertFalse(LocalVoiceIntentPreview.parse("pause and mute").accepted)
        assertFalse(LocalVoiceIntentPreview.parse("stop").accepted)
        assertFalse(LocalVoiceIntentPreview.parse("volume 105 percent").accepted)
        assertFalse(LocalVoiceIntentPreview.parse("play kesariya").accepted)
        assertFalse(LocalVoiceIntentPreview.parse("mute navigation voice").accepted)
    }
}