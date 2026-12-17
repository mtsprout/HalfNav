package io.github.mtsprout.halfnav

import android.content.Context
import android.util.Log
import io.github.mtsprout.halfnav.core.LatLng
import io.github.mtsprout.halfnav.core.Place
import io.github.mtsprout.halfnav.core.Suggestion
import kotlinx.coroutines.CancellationException

/** What the search list shows: Google suggestions, or TomTom places when Google isn't available. */
data class SearchResults(
    val suggestions: List<Suggestion> = emptyList(),
    val places: List<Place> = emptyList(),
) {
    val isEmpty: Boolean get() = suggestions.isEmpty() && places.isEmpty()
}

/** The destination search shared by the phone and the car screen. */
object PlaceSearch {
    /**
     * Google suggestions when a Google key is built in, else TomTom places. If Google fails
     * (no signal to it, quota used up, key problem) TomTom answers instead, so search still works.
     */
    suspend fun run(context: Context, query: String, near: LatLng?, typeahead: Boolean): SearchResults {
        if (GooglePlacesClient.enabled) {
            try {
                return SearchResults(suggestions = GooglePlacesClient.autocomplete(context, query, near))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w("PlaceSearch", "Google search failed, using TomTom: ${e.message}")
            }
        }
        return SearchResults(places = TomTomClient.search(query, near, typeahead))
    }
}
