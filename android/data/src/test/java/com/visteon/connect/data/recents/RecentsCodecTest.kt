package com.visteon.connect.data.recents

import com.visteon.connect.domain.model.GeoPoint
import com.visteon.connect.domain.model.Place
import org.junit.Assert.assertEquals
import org.junit.Test

class RecentsCodecTest {
    private fun place(id: String, lat: Double) = Place(id, "Name $id", "Addr", GeoPoint(lat, 4.0), "cafe")

    @Test
    fun roundTrip() {
        val list = listOf(place("a", 52.0), place("b", 53.0).copy(category = null))
        assertEquals(list, RecentsCodec.decode(RecentsCodec.encode(list)))
    }

    @Test
    fun newestFirstDedupedAndCapped() {
        var list = emptyList<Place>()
        list = RecentsCodec.merge(list, place("a", 50.0), 3)
        list = RecentsCodec.merge(list, place("b", 51.0), 3)
        list = RecentsCodec.merge(list, place("a", 50.0), 3) // same id → moves to front
        assertEquals(listOf("a", "b"), list.map { it.id })
        list = RecentsCodec.merge(list, place("c", 51.00001), 3) // same spot as b → replaces it
        assertEquals(listOf("c", "a"), list.map { it.id })
        list = RecentsCodec.merge(list, place("d", 60.0), 3)
        list = RecentsCodec.merge(list, place("e", 61.0), 3)
        assertEquals(listOf("e", "d", "c"), list.map { it.id })
    }

    @Test
    fun corruptDataDecodesToEmpty() {
        assertEquals(emptyList<Place>(), RecentsCodec.decode("not json"))
    }
}
