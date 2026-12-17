package io.github.mtsprout.halfnav

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import io.github.mtsprout.halfnav.core.GoogleMatch
import io.github.mtsprout.halfnav.core.GooglePlacesParser
import io.github.mtsprout.halfnav.core.LatLng
import io.github.mtsprout.halfnav.core.Place
import io.github.mtsprout.halfnav.core.PlaceKind
import io.github.mtsprout.halfnav.core.RouteException
import io.github.mtsprout.halfnav.core.Suggestion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Search suggestions from Google Places Autocomplete, which finds businesses far better than
 * TomTom does. Only the list of names comes from Google: a picked suggestion is looked up again
 * with TomTom ([resolve]) and everything after that (map, route, parking, Recents) uses TomTom's
 * place. Google's terms don't allow its places on a non-Google map, and HalfNav's map is MapLibre.
 */
object GooglePlacesClient {
    private const val AUTOCOMPLETE = "https://places.googleapis.com/v1/places:autocomplete"

    /** False when no key was built in; search then uses TomTom alone. */
    val enabled: Boolean get() = BuildConfig.GOOGLE_PLACES_KEY.isNotBlank()

    suspend fun autocomplete(context: Context, query: String, near: LatLng?): List<Suggestion> =
        GooglePlacesParser.parseAutocomplete(
            post(context, AUTOCOMPLETE, GooglePlacesParser.autocompleteBody(query, near))
        )

    /**
     * The TomTom place for a tapped suggestion. A business is found by name near its address;
     * if TomTom doesn't know it, its address is used under the name you tapped.
     */
    suspend fun resolve(s: Suggestion, near: LatLng?): Place {
        val addressQuery = if (s.kind == PlaceKind.BUSINESS && s.address.isNotBlank()) s.address else s.fullText
        val point = GoogleMatch.addressPoint(s, TomTomClient.searchRaw(addressQuery, near))
            ?: throw RouteException("Couldn't find \"${s.name}\" on the map. Try searching for its address.")
        if (s.kind != PlaceKind.BUSINESS) return point
        val nearby = runCatching {
            TomTomClient.searchRaw(s.name, point.latLng, radiusMeters = GoogleMatch.BUSINESS_RADIUS_METERS)
        }.getOrDefault(emptyList())
        return GoogleMatch.business(s, nearby, point.latLng) ?: GoogleMatch.atAddress(s, point)
    }

    private suspend fun post(context: Context, url: String, body: String): String = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("X-Goog-Api-Key", BuildConfig.GOOGLE_PLACES_KEY)
            // Only what the list shows, which also keeps the request in the cheapest tier.
            conn.setRequestProperty(
                "X-Goog-FieldMask",
                "suggestions.placePrediction.placeId,suggestions.placePrediction.text," +
                    "suggestions.placePrediction.structuredFormat,suggestions.placePrediction.types," +
                    "suggestions.placePrediction.distanceMeters",
            )
            // Lets a key restricted to this Android app accept the call.
            conn.setRequestProperty("X-Android-Package", context.packageName)
            signingSha1(context)?.let { conn.setRequestProperty("X-Android-Cert", it) }
            conn.outputStream.use { it.write(body.toByteArray()) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            stream?.bufferedReader()?.use { it.readText() }
                ?: throw RouteException("Google returned HTTP ${conn.responseCode}")
        } finally {
            conn.disconnect()
        }
    }

    private var sha1: String? = null

    /** The app's signing certificate as uppercase hex, as Google's Android key restriction expects. */
    @Suppress("DEPRECATION")
    private fun signingSha1(context: Context): String? = sha1 ?: runCatching {
        val pm = context.packageManager
        val cert = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners?.firstOrNull()
        } else {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
        } ?: return@runCatching null
        MessageDigest.getInstance("SHA-1").digest(cert.toByteArray()).joinToString("") { "%02X".format(it) }
    }.getOrNull().also { sha1 = it }
}
