package io.github.mtsprout.halfnav.core

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * A search suggestion from Google Places Autocomplete: a name and address to show in the list,
 * with no position. Google's terms don't allow its places on a non-Google map, so a suggestion is
 * never drawn, routed to or saved. Picking one looks it up again with TomTom (see [GoogleMatch]),
 * and that TomTom place is what HalfNav uses from then on.
 */
data class Suggestion(
    /** Google's place ID. */
    val id: String,
    /** "The Alamo", "123 Main Street", "Seattle". */
    val name: String,
    /** The rest of the address, without the country in the US: "Alamo Plaza, San Antonio, TX". */
    val address: String,
    /** Town and state, e.g. "San Antonio, TX", when the address has them. */
    val locality: String?,
    val kind: PlaceKind?,
    /** A readable type for businesses ("tourist attraction"), or null. */
    val category: String?,
    /** Straight-line distance from where you are, when Google was told where that is. */
    val distanceMeters: Double?,
) {
    /** Name and address together, as you'd type them into a search: "The Alamo, Alamo Plaza, San Antonio, TX". */
    val fullText: String get() = listOf(name, address).filter { it.isNotBlank() }.joinToString(", ")
}

/** Builds Places API (New) Autocomplete requests and parses the responses. */
object GooglePlacesParser {
    /** The most Google allows for a location bias circle. */
    private const val BIAS_METERS = 50_000.0

    /** The JSON body for an Autocomplete request for [query], favouring places near [near]. */
    fun autocompleteBody(query: String, near: LatLng?): String = buildJsonObject {
        put("input", query.trim())
        put("languageCode", "en-US")
        put("regionCode", "us")
        if (near != null) {
            putJsonObject("locationBias") {
                putJsonObject("circle") {
                    putJsonObject("center") { latLng(near) }
                    put("radius", BIAS_METERS)
                }
            }
            // Makes Google include each suggestion's distance from you.
            putJsonObject("origin") { latLng(near) }
        }
    }.toString()

    private fun JsonObjectBuilder.latLng(p: LatLng) {
        put("latitude", p.lat)
        put("longitude", p.lng)
    }

    @Throws(RouteException::class) // lets Swift catch it instead of crashing
    fun parseAutocomplete(json: String): List<Suggestion> {
        val root = parseJsonObject(json) ?: throw RouteException("Unexpected response from Google search")
        root.obj("error")?.let { throw RouteException(it.str("message").ifBlank { "Google search error" }) }
        val suggestions = root.arr("suggestions") ?: return emptyList()
        return suggestions.mapNotNull { e ->
            val p = e.asObject()?.obj("placePrediction") ?: return@mapNotNull null
            val id = p.str("placeId").ifBlank { return@mapNotNull null }
            val format = p.obj("structuredFormat")
            val main = format?.obj("mainText")?.str("text").orEmpty()
            val secondary = format?.obj("secondaryText")?.str("text").orEmpty()
            val name = main.ifBlank { p.obj("text")?.str("text").orEmpty().substringBefore(',') }
                .ifBlank { return@mapNotNull null }
            val types = p.arr("types").strings()
            val address = withoutUsa(secondary)
            Suggestion(
                id = id,
                name = name,
                address = address,
                locality = locality(address),
                kind = kindOf(types),
                category = categoryOf(types),
                distanceMeters = p.double("distanceMeters"),
            )
        }
    }

    /** "Alamo Plaza, San Antonio, TX, USA" -> "Alamo Plaza, San Antonio, TX"; other countries keep theirs. */
    private fun withoutUsa(address: String): String =
        address.removeSuffix(", USA").let { if (it == "USA") "" else it }

    /** The last two parts of a US address: "Alamo Plaza, San Antonio, TX" -> "San Antonio, TX". */
    private fun locality(address: String): String? {
        val parts = address.split(",").map { it.trim() }.filter { it.isNotBlank() }
        return parts.takeLast(2).joinToString(", ").ifBlank { null }
    }

    /** Google place types, most telling first. */
    private fun kindOf(types: List<String>): PlaceKind? = when {
        types.any { it in CITY_TYPES } -> PlaceKind.CITY
        types.any { it in REGION_TYPES } -> PlaceKind.REGION
        types.any { it in ADDRESS_TYPES } -> PlaceKind.ADDRESS
        "route" in types -> PlaceKind.STREET
        types.any { it == "establishment" || it == "point_of_interest" } -> PlaceKind.BUSINESS
        else -> null
    }

    /** The first specific type, made readable: "tourist_attraction" -> "tourist attraction". */
    private fun categoryOf(types: List<String>): String? {
        if (types.none { it == "establishment" || it == "point_of_interest" }) return null
        return types.firstOrNull { it !in GENERIC_TYPES }?.replace('_', ' ')
    }

    private val CITY_TYPES = setOf("locality", "sublocality", "sublocality_level_1", "neighborhood", "postal_town")
    private val REGION_TYPES = setOf(
        "administrative_area_level_1", "administrative_area_level_2", "administrative_area_level_3",
        "country", "postal_code", "colloquial_area",
    )
    private val ADDRESS_TYPES = setOf("street_address", "premise", "subpremise")
    private val GENERIC_TYPES = setOf("establishment", "point_of_interest", "geocode", "political", "store", "food")
}

/**
 * Picks the TomTom place that is the Google [Suggestion] you tapped. TomTom is searched for the
 * suggestion's address, then (for a business) for its name near that address; these functions
 * choose among those results. All pure, so they're tested without a network.
 */
object GoogleMatch {
    /** A same-named TomTom business within this distance of the address is the same place. */
    const val BUSINESS_RADIUS_METERS = 1_000

    /**
     * Where the suggestion's address is, from TomTom's results for that address. For a street
     * address that's the matching house; for anything else, the first result of the right sort.
     */
    fun addressPoint(s: Suggestion, results: List<Place>): Place? {
        if (results.isEmpty()) return null
        val query = if (s.kind == PlaceKind.BUSINESS) s.address else s.fullText
        return when (s.kind) {
            PlaceKind.ADDRESS -> SearchRanking.bestAddress(results, query)?.takeIf { sameHouseNumber(s.name, it) }
            PlaceKind.CITY, PlaceKind.REGION -> results.firstOrNull { it.kind == s.kind || it.kind == PlaceKind.CITY || it.kind == PlaceKind.REGION }
            PlaceKind.STREET -> results.firstOrNull { it.kind == PlaceKind.STREET && namesMatch(s.name, it.name) }
            // A business's address: the house if TomTom has it, else the street.
            else -> SearchRanking.bestAddress(results, query) ?: results.firstOrNull { it.kind == PlaceKind.STREET }
        } ?: results.firstOrNull { namesMatch(s.name, it.name) }
    }

    /**
     * The TomTom business that is the suggestion: same name, and (TomTom's results being sorted
     * by relevance near [at]) the first such one.
     */
    fun business(s: Suggestion, results: List<Place>, at: LatLng): Place? =
        results.filter { it.isBusiness && namesMatch(s.name, it.name) }
            .minByOrNull { Geo.distanceMeters(at, it.latLng) }
            ?.takeIf { Geo.distanceMeters(at, it.latLng) <= BUSINESS_RADIUS_METERS }

    /**
     * When TomTom doesn't know the business, its address will do: the trip goes to the door,
     * under the name you picked.
     */
    fun atAddress(s: Suggestion, address: Place): Place = Place(
        name = s.name,
        address = address.address,
        latLng = address.latLng,
        category = s.category ?: "place",
        locality = address.locality ?: s.locality,
        kind = PlaceKind.BUSINESS,
    )

    /** "123 Main St" and TomTom's "123 Main Street" have the same leading number. */
    private fun sameHouseNumber(name: String, place: Place): Boolean {
        val wanted = name.trim().takeWhile { it.isLetterOrDigit() || it == '-' }
        if (wanted.isEmpty() || !wanted.first().isDigit()) return true
        return place.name.trim().startsWith(wanted, ignoreCase = true)
    }

    /**
     * Two names for the same place: every word of the shorter is in the longer ("Alamo" and
     * "The Alamo"; "HEB" and "H-E-B Plus"), ignoring case, punctuation and "Saint"/"St.".
     */
    internal fun namesMatch(a: String, b: String): Boolean {
        val x = SearchRanking.nameWords(a)
        val y = SearchRanking.nameWords(b)
        if (x.isEmpty() || y.isEmpty()) return false
        val (short, long) = if (x.size <= y.size) x to y else y to x
        if (short.all { it in long }) return true
        // "H-E-B" vs "HEB Plus": compare with the gaps closed up.
        val (p, q) = squash(a) to squash(b)
        val (shorter, longer) = if (p.length <= q.length) p to q else q to p
        return shorter.length >= 3 && longer.contains(shorter)
    }

    private fun squash(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }
}
