package io.github.mtsprout.halfnav.car

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.lifecycleScope
import io.github.mtsprout.halfnav.GooglePlacesClient
import io.github.mtsprout.halfnav.Locations
import io.github.mtsprout.halfnav.PlaceSearch
import io.github.mtsprout.halfnav.SearchResults
import io.github.mtsprout.halfnav.core.PlaceKind
import io.github.mtsprout.halfnav.core.Suggestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Type or speak a destination; results come from the same search as the phone (Google suggestions
 * when there's a key, else TomTom).
 */
class SearchScreen(carContext: CarContext) : Screen(carContext) {
    private var results = SearchResults()
    private var searching = false
    private var job: Job? = null

    private val callback = object : SearchTemplate.SearchCallback {
        override fun onSearchTextChanged(searchText: String) {
            job?.cancel()
            if (searchText.trim().length < 3) return
            job = lifecycleScope.launch {
                delay(DEBOUNCE_MS)
                search(searchText, typeahead = true)
            }
        }

        override fun onSearchSubmitted(searchText: String) {
            job?.cancel()
            if (searchText.isBlank()) return
            job = lifecycleScope.launch { search(searchText, typeahead = false) }
        }
    }

    private suspend fun search(q: String, typeahead: Boolean) {
        searching = true
        invalidate()
        try {
            results = PlaceSearch.run(carContext, q, Locations.lastKnown(carContext), typeahead)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            results = SearchResults()
            CarToast.makeText(carContext, "Search failed: ${e.message ?: "network error"}", CarToast.LENGTH_LONG).show()
        }
        searching = false
        invalidate()
    }

    /** Finds a tapped Google suggestion with TomTom, then plans the trip to it. */
    private fun pick(s: Suggestion) {
        job?.cancel()
        job = lifecycleScope.launch {
            searching = true
            invalidate()
            try {
                val place = GooglePlacesClient.resolve(s, Locations.lastKnown(carContext))
                screenManager.push(PlanScreen(carContext, place))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                CarToast.makeText(carContext, e.message ?: "Couldn't find that place.", CarToast.LENGTH_LONG).show()
            }
            searching = false
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val b = SearchTemplate.Builder(callback)
            .setHeaderAction(Action.BACK)
            .setSearchHint("Where to?")
            .setShowKeyboardByDefault(true)
        when {
            searching -> b.setLoading(true)
            results.suggestions.isNotEmpty() -> b.setItemList(suggestionList(results.suggestions))
            else -> b.setItemList(
                carContext.placeList(results.places) { place -> screenManager.push(PlanScreen(carContext, place)) }
            )
        }
        return b.build()
    }

    private fun suggestionList(suggestions: List<Suggestion>): ItemList {
        val b = ItemList.Builder()
        suggestions.take(carContext.listLimit()).forEach { s ->
            val row = Row.Builder().setTitle(s.name).setOnClickListener { pick(s) }
            s.address.takeIf { it.isNotBlank() }?.let { row.addText(it) }
            if (s.kind == PlaceKind.CITY) row.setImage(carCityIcon(), Row.IMAGE_TYPE_ICON)
            b.addItem(row.build())
        }
        return b.build()
    }

    private companion object {
        const val DEBOUNCE_MS = 400L
    }
}
