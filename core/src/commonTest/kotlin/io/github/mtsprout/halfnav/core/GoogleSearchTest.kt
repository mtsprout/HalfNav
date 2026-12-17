package io.github.mtsprout.halfnav.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoogleSearchTest {

    // Shaped like a Places API (New) Autocomplete response for "alamo" near San Antonio.
    private val alamoJson = """
        {"suggestions":[
          {"placePrediction":{"place":"places/A1","placeId":"A1",
            "text":{"text":"The Alamo, Alamo Plaza, San Antonio, TX, USA"},
            "structuredFormat":{"mainText":{"text":"The Alamo"},"secondaryText":{"text":"Alamo Plaza, San Antonio, TX, USA"}},
            "types":["historical_landmark","tourist_attraction","point_of_interest","establishment"],"distanceMeters":2310}},
          {"placePrediction":{"place":"places/A2","placeId":"A2",
            "text":{"text":"Alamo Heights, San Antonio, TX, USA"},
            "structuredFormat":{"mainText":{"text":"Alamo Heights"},"secondaryText":{"text":"San Antonio, TX, USA"}},
            "types":["neighborhood","political","geocode"],"distanceMeters":6100}},
          {"placePrediction":{"place":"places/A3","placeId":"A3",
            "text":{"text":"123 Alamo Street, Seguin, TX, USA"},
            "structuredFormat":{"mainText":{"text":"123 Alamo Street"},"secondaryText":{"text":"Seguin, TX, USA"}},
            "types":["street_address","geocode"]}},
          {"queryPrediction":{"text":{"text":"alamo rental"}}}
        ]}
    """

    @Test
    fun parsesSuggestions() {
        val s = GooglePlacesParser.parseAutocomplete(alamoJson)
        assertEquals(listOf("The Alamo", "Alamo Heights", "123 Alamo Street"), s.map { it.name })
        assertEquals(listOf(PlaceKind.BUSINESS, PlaceKind.CITY, PlaceKind.ADDRESS), s.map { it.kind })

        val alamo = s[0]
        assertEquals("A1", alamo.id)
        assertEquals("Alamo Plaza, San Antonio, TX", alamo.address)
        assertEquals("San Antonio, TX", alamo.locality)
        assertEquals("historical landmark", alamo.category)
        assertEquals(2310.0, alamo.distanceMeters)
        assertEquals("The Alamo, Alamo Plaza, San Antonio, TX", alamo.fullText)

        assertNull(s[1].category) // not a business
        assertNull(s[2].distanceMeters)
    }

    @Test
    fun emptyAndErrorResponses() {
        assertEquals(emptyList(), GooglePlacesParser.parseAutocomplete("{}"))
        val e = assertFailsWith<RouteException> {
            GooglePlacesParser.parseAutocomplete("""{"error":{"code":403,"message":"API key not valid.","status":"PERMISSION_DENIED"}}""")
        }
        assertEquals("API key not valid.", e.message)
        assertFailsWith<RouteException> { GooglePlacesParser.parseAutocomplete("<html>") }
    }

    @Test
    fun requestBodyBiasesTowardYou() {
        val body = GooglePlacesParser.autocompleteBody("  the alamo ", LatLng(29.5, -98.4))
        assertTrue(body.contains("\"input\":\"the alamo\""))
        assertTrue(body.contains("\"locationBias\""))
        assertTrue(body.contains("\"origin\":{\"latitude\":29.5,\"longitude\":-98.4}"))
        assertFalse(GooglePlacesParser.autocompleteBody("x", null).contains("origin"))
    }

    private fun suggestion(name: String, address: String, kind: PlaceKind?, category: String? = null) =
        Suggestion("id", name, address, null, kind, category, null)

    private val alamoPlaza = Place("300 Alamo Plaza", "300 Alamo Plaza, San Antonio, TX 78205", LatLng(29.42597, -98.48614), null, "San Antonio, TX", PlaceKind.ADDRESS)
    private val alamoStreet = Place("Alamo Plaza", "Alamo Plaza, San Antonio, TX 78205", LatLng(29.4255, -98.4865), null, "San Antonio, TX", PlaceKind.STREET)

    @Test
    fun businessFoundByNameNearItsAddress() {
        val s = suggestion("The Alamo", "Alamo Plaza, San Antonio, TX", PlaceKind.BUSINESS, "tourist attraction")
        val at = GoogleMatch.addressPoint(s, listOf(alamoStreet, alamoPlaza))!!
        assertEquals("300 Alamo Plaza", at.name)

        val nearby = listOf(
            Place("Alamo Drafthouse", "1 Main", LatLng(29.43, -98.49), "cinema", null, PlaceKind.BUSINESS),
            Place("Alamo", "300 Alamo Plaza", LatLng(29.42596, -98.48613), "important tourist attraction", null, PlaceKind.BUSINESS),
            // Same name, other side of town.
            Place("The Alamo", "far", LatLng(29.6, -98.6), "important tourist attraction", null, PlaceKind.BUSINESS),
        )
        assertEquals("300 Alamo Plaza", GoogleMatch.business(s, nearby, at.latLng)?.address)
    }

    @Test
    fun unknownBusinessUsesItsAddressAndYourName() {
        val s = suggestion("Joe's Diner", "300 Alamo Plaza, San Antonio, TX", PlaceKind.BUSINESS, "restaurant")
        val at = GoogleMatch.addressPoint(s, listOf(alamoPlaza))!!
        assertNull(GoogleMatch.business(s, emptyList(), at.latLng))
        val place = GoogleMatch.atAddress(s, at)
        assertEquals("Joe's Diner", place.name)
        assertEquals(alamoPlaza.latLng, place.latLng)
        assertTrue(place.isBusiness) // so the planner still looks for its parking
    }

    @Test
    fun streetAddressNeedsTheSameHouse() {
        val s = suggestion("302 Alamo Plaza", "San Antonio, TX", PlaceKind.ADDRESS)
        assertNull(GoogleMatch.addressPoint(s, listOf(alamoPlaza)))
        val s300 = suggestion("300 Alamo Plaza", "San Antonio, TX", PlaceKind.ADDRESS)
        assertEquals(alamoPlaza, GoogleMatch.addressPoint(s300, listOf(alamoStreet, alamoPlaza)))
    }

    @Test
    fun cityTakesTheCityResult() {
        val city = Place("Seguin", "Seguin, TX", LatLng(29.57, -97.96), null, "Seguin, TX", PlaceKind.CITY)
        val s = suggestion("Seguin", "TX", PlaceKind.CITY)
        assertEquals(city, GoogleMatch.addressPoint(s, listOf(alamoStreet, city)))
    }

    @Test
    fun namesMatchLooselyButNotWrongly() {
        assertTrue(GoogleMatch.namesMatch("The Alamo", "Alamo"))
        assertTrue(GoogleMatch.namesMatch("H-E-B", "HEB plus!"))
        assertTrue(GoogleMatch.namesMatch("St. Mary's Church", "Saint Mary Church"))
        assertFalse(GoogleMatch.namesMatch("Joe's Diner", "Alamo"))
        assertFalse(GoogleMatch.namesMatch("Alamo Drafthouse", "Alamo Rent A Car"))
    }
}
