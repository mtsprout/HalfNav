package io.github.mtsprout.halfnav

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mtsprout.halfnav.core.Geo
import io.github.mtsprout.halfnav.core.LatLng
import io.github.mtsprout.halfnav.core.Place
import io.github.mtsprout.halfnav.core.PlaceKind
import io.github.mtsprout.halfnav.core.Suggestion
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val vm: TripViewModel by viewModels()

    /** HalfNav is already open and an address was tapped in another app. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openLink(intent)
    }

    private fun openLink(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) intent.dataString?.let(vm::openMapLink)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Start in whatever look the app last had, so the window doesn't flash light at night.
        val lastDark = ThemeCache.lastDark(this)
        if (lastDark == true) setTheme(R.style.Theme_HalfNav_Dark)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Not again after a rotation: the view model already has the place.
        if (savedInstanceState == null) openLink(intent)
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val here by vm.here.collectAsStateWithLifecycle()
            val dark = rememberDarkMode(settings.theme, here, lastDark)
            // Saved, so turning the phone doesn't bring the splash back.
            var splash by rememberSaveable { mutableStateOf(true) }
            HalfNavTheme(dark) {
                if (splash) VersionSplash { splash = false } else App(vm, dark)
            }
        }
    }
}

/** Warn before planning a trip to a place this far away; it may be a look-alike in another town. */
private const val FAR_AWAY_MILES = 100.0

private fun hasPermission(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

@Composable
private fun App(vm: TripViewModel, dark: Boolean) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current

    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val here by vm.here.collectAsStateWithLifecycle()
    val watch by ArrivalWatchService.watch.collectAsStateWithLifecycle()
    val drive by vm.drive.collectAsStateWithLifecycle()
    val driveProgress by vm.driveProgress.collectAsStateWithLifecycle()
    val driveVisible by vm.driveVisible.collectAsStateWithLifecycle()
    val pickingHome by vm.pickingHome.collectAsStateWithLifecycle()
    val driveShown = drive != null && driveVisible
    var following by remember { mutableStateOf(true) }
    var driveBottomPx by remember { mutableIntStateOf(0) }

    var locationPermitted by remember { mutableStateOf(hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)) }
    var searchFocused by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var recenter by remember { mutableIntStateOf(0) }
    var topPx by remember { mutableIntStateOf(0) }
    var bottomPx by remember { mutableIntStateOf(0) }
    var pendingGo by remember { mutableStateOf<Place?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingHomeHere by remember { mutableStateOf(false) }
    var homeDialog by remember { mutableStateOf<HomeDialog?>(null) }
    val searchFocus = remember { FocusRequester() }

    // A place link with several matches: focus the search box so its results show.
    val focusRequests by vm.focusSearch.collectAsStateWithLifecycle()
    LaunchedEffect(focusRequests) {
        if (focusRequests > 0) {
            kotlinx.coroutines.delay(150) // let the box finish being laid out
            runCatching { searchFocus.requestFocus() }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        locationPermitted = granted[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        if (locationPermitted) vm.refreshLocation()
        val place = pendingGo
        pendingGo = null
        if (place != null) {
            if (locationPermitted) vm.go(place) else message = "HalfNav needs precise location to plan your trip."
        }
        if (pendingHomeHere) {
            pendingHomeHere = false
            if (locationPermitted) vm.setHomeHere() else homeDialog = HomeDialog.NO_LOCATION
        }
    }

    fun setHomeHere() {
        if (locationPermitted) vm.setHomeHere()
        else {
            pendingHomeHere = true
            permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    // "Enter an address": the search bar now picks Home, so put the cursor in it.
    LaunchedEffect(pickingHome) {
        if (pickingHome) searchFocus.requestFocus()
    }

    LaunchedEffect(Unit) {
        if (locationPermitted) vm.refreshLocation()
        else permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    fun go(place: Place) {
        message = null
        val needed = buildList {
            if (!locationPermitted) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            // Trips show an ongoing notification (and end mode may alert you), so ask up front.
            if (Build.VERSION.SDK_INT >= 33 && !hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isEmpty()) vm.go(place)
        else {
            pendingGo = place
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    if (driveShown) {
        // Keep the screen on while driving.
        val view = LocalView.current
        DisposableEffect(view) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
    }

    BackHandler(enabled = driveShown || searchFocused || pickingHome || state !is UiState.Idle || selected != null) {
        when {
            driveShown -> vm.hideDrive()
            searchFocused -> focusManager.clearFocus()
            pickingHome -> vm.stopPickingHome()
            state !is UiState.Idle -> vm.reset()
            else -> vm.clearSelection()
        }
    }

    val review = (state as? UiState.Review)?.plan
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxPanel = maxHeight * 0.55f
        TripMap(
            content = if (driveShown) MapContent(drive = drive, progress = driveProgress)
            else MapContent(selected = selected, plan = review, watch = watch),
            insets = MapInsets(
                top = topPx,
                bottom = if (driveShown) driveBottomPx else bottomPx,
                side = with(density) { 40.dp.roundToPx() },
            ),
            here = here,
            locationPermitted = locationPermitted,
            vehicle = settings.vehicle,
            dark = dark,
            recenterRequests = recenter,
            onFollowingChange = { following = it },
            modifier = Modifier.fillMaxSize(),
        )

        if (driveShown) {
            DriveOverlay(
                trip = drive!!,
                progress = driveProgress,
                following = following,
                voice = settings.voice,
                muted = settings.voiceMuted,
                onToggleMute = { vm.toggleMute() },
                onRecenter = { recenter++ },
                onGoogle = vm::googleFromHere,
                onOverview = vm::hideDrive,
                onEnd = vm::endDrive,
                onBottomHeight = { driveBottomPx = it },
            )
        } else {

        // Top: search bar, suggestions, trip-watching banner.
        Column(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SearchBar(
                query = search.query,
                placeholder = if (pickingHome) "Search for your home address" else "Search here",
                hasSelection = selected != null || pickingHome,
                onQueryChange = {
                    if (state !is UiState.Idle) vm.reset()
                    vm.onQueryChange(it)
                },
                onSearch = vm::searchNow,
                onClear = {
                    if (pickingHome) {
                        vm.stopPickingHome()
                        focusManager.clearFocus()
                    } else vm.clearSelection()
                },
                onSettings = { showSettings = true },
                onFocusChange = {
                    searchFocused = it
                    if (!it) vm.stopPickingHome()
                },
                focusRequester = searchFocus,
                modifier = Modifier.onSizeChanged { topPx = it.height + with(density) { 40.dp.roundToPx() } },
            )
            if (searchFocused) {
                Suggestions(
                    search = search,
                    recent = if (pickingHome) emptyList() else settings.recent,
                    here = here,
                    maxHeight = maxPanel,
                    onPick = {
                        if (pickingHome) vm.setHome(it) else vm.select(it)
                        focusManager.clearFocus()
                    },
                    onPickSuggestion = {
                        vm.pickSuggestion(it) // before clearing focus, which ends Home picking
                        focusManager.clearFocus()
                    },
                )
            } else {
                if (selected == null && state is UiState.Idle) {
                    HomeChip(
                        onClick = {
                            val home = settings.home
                            if (home != null) vm.select(home) else homeDialog = HomeDialog.SET
                        },
                        onLongClick = { if (settings.home != null) homeDialog = HomeDialog.EDIT },
                    )
                }
                val d = drive
                if (d != null) ResumeDriveCard(d, onResume = vm::showDrive, onEnd = vm::endDrive)
                else watch?.let { WatchBanner(it, onCancel = { ArrivalWatchService.stop(context) }) }
            }
        }

        // Bottom: recenter button + whatever panel the current step needs.
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(12.dp)
                .onSizeChanged { bottomPx = it.height },
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (locationPermitted && here != null && !searchFocused) {
                SmallFloatingActionButton(
                    onClick = { vm.refreshLocation(); recenter++ },
                    containerColor = MaterialTheme.colorScheme.surface,
                ) { Icon(Icons.Filled.LocationOn, contentDescription = "My location") }
            }
            if (!searchFocused) {
                val panelModifier = Modifier.fillMaxWidth().heightIn(max = maxPanel)
                when (val s = state) {
                    is UiState.Review -> Panel(
                        panelModifier,
                        footer = {
                            RouteReviewActions(
                                plan = s.plan,
                                onGuidePartWay = { vm.guidePartWay(s.plan) },
                                onGuideWholeTrip = { vm.guideWholeTrip(s.plan.destination) },
                                onDriveOnly = { vm.driveWithoutGoogle(s.plan) },
                            )
                        },
                    ) {
                        RouteReviewDetails(s.plan)
                    }
                    is UiState.Working -> Panel(panelModifier) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(24.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(s.message)
                        }
                    }
                    is UiState.Error -> Panel(panelModifier) {
                        Text(s.message)
                        if (s.fallback != null) {
                            Button(onClick = { vm.guideWholeTrip(s.fallback) }, Modifier.fillMaxWidth()) {
                                Text("Let Google route the whole trip")
                            }
                        }
                        TextButton(onClick = vm::reset) { Text("Back") }
                    }
                    UiState.Idle -> selected?.let { place ->
                        Panel(panelModifier) {
                            PlacePanel(
                                place = place,
                                here = here,
                                settings = settings,
                                watchActive = watch != null,
                                message = message,
                                vm = vm,
                                onGo = { go(place) },
                                onClose = vm::clearSelection,
                            )
                        }
                    }
                }
            }
        }
        }
    }

    if (showSettings) SettingsDialog(settings, vm, onDismiss = { showSettings = false })
    homeDialog?.let { d ->
        HomeDialogs(
            dialog = d,
            home = settings.home,
            onUseLocation = { homeDialog = null; setHomeHere() },
            onEnterAddress = { homeDialog = null; vm.startPickingHome() },
            onChange = { homeDialog = HomeDialog.SET },
            onRemove = { homeDialog = null; vm.removeHome() },
            onDismiss = { homeDialog = null },
        )
    }
}

private enum class HomeDialog {
    /** First tap: where is home? */
    SET,
    /** Long press once home is saved: change or remove it. */
    EDIT,
    /** Location permission was declined while setting home here. */
    NO_LOCATION,
}

@OptIn(ExperimentalFoundationApi::class) // combinedClickable, for the long press
@Composable
private fun HomeChip(onClick: () -> Unit, onLongClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 4.dp,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            Modifier
                .combinedClickable(onClickLabel = "Home", onLongClickLabel = "Change home", onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Home, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(6.dp))
            Text("Home", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun HomeDialogs(
    dialog: HomeDialog,
    home: Place?,
    onUseLocation: () -> Unit,
    onEnterAddress: () -> Unit,
    onChange: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (dialog) {
        HomeDialog.SET -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Set Home") },
            text = { Text("Are you at home right now? HalfNav can save your current location as Home.") },
            confirmButton = { TextButton(onClick = onUseLocation) { Text("Use my location") } },
            dismissButton = { TextButton(onClick = onEnterAddress) { Text("Enter an address") } },
        )
        HomeDialog.EDIT -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Home") },
            text = { Text(home?.address.orEmpty()) },
            confirmButton = { TextButton(onClick = onChange) { Text("Change") } },
            dismissButton = {
                Row {
                    TextButton(onClick = onRemove) { Text("Remove") }
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
            },
        )
        HomeDialog.NO_LOCATION -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Set Home") },
            text = { Text("Without location access, HalfNav can't tell where you are. You can enter your address instead.") },
            confirmButton = { TextButton(onClick = onEnterAddress) { Text("Enter an address") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SearchBar(
    query: String,
    placeholder: String,
    hasSelection: Boolean,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onSettings: () -> Unit,
    onFocusChange: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        shadowElevation = 6.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth(),
    ) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text(placeholder) },
            singleLine = true,
            leadingIcon = {
                if (hasSelection) {
                    IconButton(onClick = onClear) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                } else {
                    Icon(Icons.Filled.Search, null)
                }
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = onClear) { Icon(Icons.Filled.Close, "Clear") }
                } else {
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings") }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onFocusChanged { onFocusChange(it.isFocused) },
        )
    }
}

@Composable
private fun Suggestions(
    search: SearchState,
    recent: List<Place>,
    here: LatLng?,
    maxHeight: androidx.compose.ui.unit.Dp,
    onPick: (Place) -> Unit,
    onPickSuggestion: (Suggestion) -> Unit,
) {
    val showRecent = search.query.isBlank()
    val places = if (showRecent) recent else search.results
    val suggestions = if (showRecent) emptyList() else search.suggestions
    val empty = places.isEmpty() && suggestions.isEmpty()
    if (empty && !search.searching && search.error == null && (showRecent || search.query.length < 2)) return

    Surface(
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            if (showRecent) SectionLabel("Recent")
            if (search.searching && empty) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Searching…")
                }
            }
            search.error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
            if (!showRecent && !search.searching && search.error == null && empty) {
                Text("No results for \"${search.query}\"", Modifier.padding(16.dp))
            }
            places.forEachIndexed { i, place ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp))
                PlaceRow(place, here, onClick = { onPick(place) })
            }
            suggestions.forEachIndexed { i, s ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp))
                ResultRow(
                    kind = s.kind,
                    name = s.name,
                    where = listOfNotNull(s.locality, s.category?.replaceFirstChar { it.uppercase() }),
                    address = s.address.takeIf { it != s.locality },
                    meters = s.distanceMeters,
                    onClick = { onPickSuggestion(s) },
                )
            }
            if (suggestions.isNotEmpty()) {
                // Google's terms ask for attribution where its suggestions are shown without its map.
                Text(
                    "Search by Google",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.End).padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun PlaceRow(place: Place, here: LatLng?, onClick: () -> Unit) = ResultRow(
    kind = place.kind,
    name = place.name,
    // Town first, so look-alike names ("Sts Peter & Paul" in two states) can't be confused.
    where = listOfNotNull(place.locality, place.category?.replaceFirstChar { it.uppercase() }),
    // A city's address is just its own town line again.
    address = place.address.takeIf { it != place.locality },
    meters = here?.let { Geo.distanceMeters(it, place.latLng) },
    onClick = onClick,
)

@Composable
private fun ResultRow(
    kind: PlaceKind?,
    name: String,
    where: List<String>,
    address: String?,
    meters: Double?,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(placeIcon(kind), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (where.isNotEmpty()) {
                Text(
                    where.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!address.isNullOrBlank()) {
                Text(
                    address,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        meters?.let {
            Spacer(Modifier.width(8.dp))
            Text(
                formatMiles(Geo.metersToMiles(it)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Bottom card. [content] scrolls if it's tall; [footer] stays pinned at the bottom. */
@Composable
private fun Panel(
    modifier: Modifier,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        shadowElevation = 8.dp,
        modifier = modifier,
    ) {
        Column {
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = if (footer == null) 20.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { content() }
            if (footer != null) {
                HorizontalDivider()
                Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) { footer() }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class) // FlowRow, so four mode chips wrap instead of running off the screen
@Composable
private fun PlacePanel(
    place: Place,
    here: LatLng?,
    settings: Settings,
    watchActive: Boolean,
    message: String?,
    vm: TripViewModel,
    onGo: () -> Unit,
    onClose: () -> Unit,
) {
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(place.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            val details = listOfNotNull(
                place.category?.replaceFirstChar { it.uppercase() },
                here?.let { formatMiles(Geo.metersToMiles(Geo.distanceMeters(it, place.latLng))) + " away" },
            ).joinToString(" · ")
            if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodyMedium)
            Text(place.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
    }
    here?.let { Geo.metersToMiles(Geo.distanceMeters(it, place.latLng)) }
        ?.takeIf { it > FAR_AWAY_MILES }
        ?.let { miles ->
            Surface(color = Color(0xFFFFF4D6), shape = RoundedCornerShape(12.dp)) {
                Text(
                    "⚠ ${formatMiles(miles)} away" + (place.locality?.let { " in $it" } ?: "") +
                        ". Make sure this is the right place.",
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    color = Color.Black,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

    Text("Help me…", style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ModeChip(settings.mode, Mode.START_INTERSTATE, "To interstate", vm::setMode)
        ModeChip(settings.mode, Mode.START_MILES, "First miles", vm::setMode)
        ModeChip(settings.mode, Mode.END_MILES, "Last miles", vm::setMode)
        ModeChip(settings.mode, Mode.FULL_ROUTE, "Whole route", vm::setMode)
        ModeChip(settings.mode, Mode.ETA_ONLY, "ETA only", vm::setMode)
    }
    Text(
        when (settings.mode) {
            Mode.START_INTERSTATE -> "Google Maps guides you onto the interstate, then you're on your own."
            Mode.START_MILES -> "Google Maps guides you for the first stretch, then you're on your own."
            Mode.END_MILES -> "No guidance until you're close, then Google Maps takes you in."
            Mode.FULL_ROUTE -> "Guidance all the way to the destination."
            Mode.ETA_ONLY -> "No directions. Just the route and a big arrival time."
        },
        style = MaterialTheme.typography.bodySmall,
    )
    when (settings.mode) {
        Mode.START_MILES -> MilesSlider("Guide me for the first", settings.startMiles, 1f..30f, vm::setStartMiles)
        Mode.END_MILES -> MilesSlider("Start guiding me within", settings.endMiles, 0.5f..10f, vm::setEndMiles)
        Mode.START_INTERSTATE, Mode.FULL_ROUTE, Mode.ETA_ONLY -> {}
    }
    if (settings.mode == Mode.END_MILES && watchActive) {
        Text("This replaces the trip you're already watching.", style = MaterialTheme.typography.bodySmall)
    }
    Button(onClick = onGo, modifier = Modifier.fillMaxWidth()) {
        Text(if (settings.mode == Mode.END_MILES) "Start watching" else "Go")
    }
    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun ModeChip(current: Mode, mode: Mode, label: String, onSelect: (Mode) -> Unit) {
    FilterChip(selected = current == mode, onClick = { onSelect(mode) }, label = { Text(label, maxLines = 1) })
}

@Composable
private fun MilesSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onDone: (Float) -> Unit) {
    var v by remember { mutableFloatStateOf(value) }
    LaunchedEffect(value) { v = value }
    Column {
        Text("$label ${formatMiles(v.toDouble())}")
        Slider(
            value = v,
            onValueChange = { v = (it * 2).roundToInt() / 2f }, // half-mile steps
            onValueChangeFinished = { onDone(v) },
            valueRange = range,
        )
    }
}

@Composable
private fun WatchBanner(w: Watch, onCancel: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Watching: ${w.label}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    (w.milesToGo?.let { "${formatMiles(it)} to go · " } ?: "Waiting for GPS · ") +
                        "Maps starts at ${formatMiles(w.triggerMiles.toDouble())}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun SettingsDialog(settings: Settings, vm: TripViewModel, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text("Settings") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column {
                    Text("Appearance")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.theme == ThemeMode.AUTO,
                            onClick = { vm.setTheme(ThemeMode.AUTO) },
                            label = { Text("Auto") },
                        )
                        FilterChip(
                            selected = settings.theme == ThemeMode.LIGHT,
                            onClick = { vm.setTheme(ThemeMode.LIGHT) },
                            label = { Text("Light") },
                        )
                        FilterChip(
                            selected = settings.theme == ThemeMode.DARK,
                            onClick = { vm.setTheme(ThemeMode.DARK) },
                            label = { Text("Dark") },
                        )
                    }
                    Text(
                        when (settings.theme) {
                            ThemeMode.AUTO -> "Dark from official sunset to sunrise where you are."
                            ThemeMode.LIGHT -> "Always light."
                            ThemeMode.DARK -> "Always dark."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Check the whole route for construction before start-mode trips", Modifier.weight(1f))
                    Switch(checked = settings.warnConstruction, onCheckedChange = vm::setWarnConstruction)
                }
                Column {
                    Text("Turn-by-turn voice on the guided part")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.voice == VoiceMode.HALFNAV,
                            onClick = { vm.setVoice(VoiceMode.HALFNAV) },
                            label = { Text("HalfNav") },
                        )
                        FilterChip(
                            selected = settings.voice == VoiceMode.GOOGLE,
                            onClick = { vm.setVoice(VoiceMode.GOOGLE) },
                            label = { Text("Google Maps") },
                        )
                    }
                    Text(
                        if (settings.voice == VoiceMode.HALFNAV) "HalfNav speaks the turns itself and never opens Google Maps."
                        else "HalfNav hands the guided part to Google Maps and speaks only construction and arrival alerts.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Column {
                    Text("Vehicle icon in drive view")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.vehicle == Vehicle.CAR,
                            onClick = { vm.setVehicle(Vehicle.CAR) },
                            label = { Text("Car") },
                        )
                        FilterChip(
                            selected = settings.vehicle == Vehicle.ARROW,
                            onClick = { vm.setVehicle(Vehicle.ARROW) },
                            label = { Text("Arrow") },
                        )
                    }
                }
                OverlayPermissionRow()
            }
        },
    )
}

/** End mode can only open Maps by itself if "Display over other apps" is allowed. */
@Composable
private fun OverlayPermissionRow() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(AndroidSettings.canDrawOverlays(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = AndroidSettings.canDrawOverlays(context) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (allowed) {
            Text("End mode will open Google Maps automatically when you're close.")
        } else {
            Text(
                "In end mode, Android only lets HalfNav show a notification when you're close. " +
                    "To have Google Maps open by itself, allow \"Display over other apps\".",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = {
                context.startActivity(
                    Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                )
            }) { Text("Allow auto-open") }
        }
    }
}
