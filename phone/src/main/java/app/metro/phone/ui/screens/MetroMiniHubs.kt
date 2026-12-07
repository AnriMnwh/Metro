package app.metro.phone.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.metro.core.model.AppEntry
import app.metro.core.model.UiSound
import app.metro.core.system.CoreNotificationMapper
import app.metro.core.ui.contentOnSurface
import app.metro.phone.LocalPhoneGraph
import app.metro.phone.data.AiAvailabilityState
import app.metro.phone.data.BriefingEngine
import app.metro.phone.data.WeatherCondition
import app.metro.phone.model.PhonePrefs
import app.metro.phone.model.SavedWeatherCity
import app.metro.phone.model.TileKind
import app.metro.phone.system.PhoneNotificationListener
import app.metro.phone.ui.components.MetroGlyph
import app.metro.phone.ui.components.MetroGlyphIcon
import app.metro.phone.ui.components.WeatherConditionIcon
import app.metro.phone.ui.theme.LocalPhoneColors
import app.metro.phone.ui.theme.PhoneType
import app.metro.phone.ui.theme.eraCase
import java.util.Calendar
import kotlinx.coroutines.launch

enum class MetroMiniHubType { PEOPLE, WEATHER, CALENDAR, MUSIC, BRIEFING }

/**
 * Customizable built-in Metro Mini-Hub overlay (`People`, `Weather`, `Calendar`, `Music`, and local `Briefing`)
 * with 48dp accessible header targets (`customize ⚙` + `close ✕`), live in-place customization, quick Android intent
 * handoffs, and an `"open full app →"` bottom command bar.
 */
@Composable
fun MetroMiniHubOverlay(
    hubType: MetroMiniHubType,
    prefs: PhonePrefs,
    onClose: () -> Unit,
    onOpenFullApp: (MetroMiniHubType) -> Unit,
    onRequestPermission: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val topInset = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
    val bottomImeOrNav = WindowInsets.ime.union(WindowInsets.navigationBars)

    val coverTiles by graph.layouts.coverTiles.collectAsState()
    val innerTiles by graph.layouts.innerTiles.collectAsState()
    val lockedHubTypes = remember(coverTiles, innerTiles) {
        buildSet {
            for (t in coverTiles + innerTiles) {
                if (!t.biometricLocked) continue
                when (t.kind) {
                    TileKind.PeopleHub -> add(MetroMiniHubType.PEOPLE)
                    TileKind.Weather -> add(MetroMiniHubType.WEATHER)
                    TileKind.Calendar -> add(MetroMiniHubType.CALENDAR)
                    TileKind.Music -> add(MetroMiniHubType.MUSIC)
                    TileKind.DailyBriefing -> add(MetroMiniHubType.BRIEFING)
                    else -> Unit
                }
            }
        }
    }

    val aiState by graph.aiRuntime.state.collectAsState()
    val availableHubs = remember(prefs.aiFeaturesEnabled, prefs.aiDailyBriefing, aiState.isInferenceReady, lockedHubTypes, hubType) {
        buildList {
            fun consider(t: MetroMiniHubType) {
                if (t == hubType || t !in lockedHubTypes) add(t)
            }
            consider(MetroMiniHubType.PEOPLE)
            consider(MetroMiniHubType.WEATHER)
            consider(MetroMiniHubType.CALENDAR)
            consider(MetroMiniHubType.MUSIC)
            if (hubType == MetroMiniHubType.BRIEFING || (prefs.aiFeaturesEnabled && prefs.aiDailyBriefing && aiState.isInferenceReady)) {
                consider(MetroMiniHubType.BRIEFING)
            }
        }.ifEmpty { listOf(hubType) }
    }
    val initialIndex = remember(hubType, availableHubs) {
        availableHubs.indexOf(hubType).coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { availableHubs.size })
    val headerRowState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    LaunchedEffect(availableHubs.size) {
        if (pagerState.currentPage >= availableHubs.size && availableHubs.isNotEmpty()) {
            pagerState.scrollToPage(availableHubs.lastIndex)
        }
    }
    LaunchedEffect(pagerState.currentPage) {
        headerRowState.animateScrollToItem(pagerState.currentPage.coerceIn(0, (availableHubs.size - 1).coerceAtLeast(0)))
    }
    val activeHub = availableHubs.getOrElse(pagerState.currentPage) { availableHubs.first() }
    var customizing by remember(activeHub) { mutableStateOf(false) }

    fun hubLabel(type: MetroMiniHubType): String = when (type) {
        MetroMiniHubType.PEOPLE -> "People"
        MetroMiniHubType.WEATHER -> "Weather"
        MetroMiniHubType.CALENDAR -> "Calendar"
        MetroMiniHubType.MUSIC -> "Music"
        MetroMiniHubType.BRIEFING -> "Briefing"
    }

    fun hubCode(type: MetroMiniHubType): String = when (type) {
        MetroMiniHubType.PEOPLE -> "people"
        MetroMiniHubType.WEATHER -> "weather"
        MetroMiniHubType.CALENDAR -> "calendar"
        MetroMiniHubType.MUSIC -> "music"
        MetroMiniHubType.BRIEFING -> "briefing"
    }

    fun togglePerHubDirect(type: MetroMiniHubType) {
        val code = hubCode(type)
        val allSwitchable = setOf("people", "weather", "calendar", "music")
        scope.launch {
            graph.settings.update { cur ->
                if (!cur.openHubFirst) {
                    // Turning ON Hub-First for just this hub: enable global flag and keep other hubs direct
                    val others = (allSwitchable - code).joinToString(",")
                    cur.copy(openHubFirst = true, hubDirectKindsCsv = others)
                } else {
                    val set = cur.hubDirectKindsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
                    if (code in set) set.remove(code) else set.add(code)
                    cur.copy(hubDirectKindsCsv = set.joinToString(","))
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.canvas)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .windowInsetsPadding(bottomImeOrNav)
            .padding(top = topInset + 2.dp),
    ) {
        // Authentic swipeable WP Metro Pivot Header across all Hubs + 48dp Customize & Close targets
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 10.dp, top = 2.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LazyRow(
                state = headerRowState,
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                itemsIndexed(availableHubs) { idx, h ->
                    val isActive = idx == pagerState.currentPage
                    BasicText(
                        text = hubLabel(h).eraCase(prefs.headerEra),
                        style = PhoneType.PanoramaTitle.copy(
                            color = if (isActive) scheme.textPrimary else scheme.textMuted.copy(alpha = 0.55f),
                        ),
                        modifier = Modifier.clickable {
                            graph.sounds.play(UiSound.PANE)
                            scope.launch { pagerState.animateScrollToPage(idx) }
                        },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clickable {
                            graph.sounds.play(UiSound.SELECT)
                            customizing = !customizing
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .background(if (customizing) scheme.accent else scheme.canvas, CircleShape)
                            .border(2.dp, if (customizing) scheme.accent else scheme.textPrimary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        MetroGlyphIcon(
                            MetroGlyph.SETTINGS,
                            tint = if (customizing) contentOnSurface(scheme.accent) else scheme.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Box(
                    Modifier
                        .size(48.dp)
                        .clickable {
                            graph.sounds.play(UiSound.BACK)
                            onClose()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .border(2.dp, scheme.textPrimary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        MetroGlyphIcon(MetroGlyph.CLOSE, tint = scheme.textPrimary, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { page ->
            val pageHub = availableHubs.getOrNull(page) ?: return@HorizontalPager
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (customizing && pageHub != MetroMiniHubType.BRIEFING) {
                    val opensHubFirst = prefs.shouldOpenHubFirst(hubCode(pageHub))
                    SettingsToggleRow(
                        label = "Preview in ${hubLabel(pageHub)} Hub before opening app",
                        subtitle = if (opensHubFirst) "Tap tile to preview here first" else "Tap tile to launch full app directly",
                        checked = opensHubFirst,
                    ) {
                        togglePerHubDirect(pageHub)
                    }
                }
                when (pageHub) {
                    MetroMiniHubType.PEOPLE -> PeopleMiniHubBody(prefs, customizing, onRequestPermission)
                    MetroMiniHubType.WEATHER -> WeatherMiniHubBody(prefs, customizing)
                    MetroMiniHubType.CALENDAR -> CalendarMiniHubBody(prefs, customizing, onRequestPermission)
                    MetroMiniHubType.MUSIC -> MusicMiniHubBody(prefs, customizing)
                    MetroMiniHubType.BRIEFING -> BriefingMiniHubBody(prefs, customizing)
                }
            }
        }

        // Classic WP Bottom Command Bar
        Row(
            Modifier
                .fillMaxWidth()
                .background(scheme.surface)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MetroOutlineChip("← back", selected = false, onClick = {
                graph.sounds.play(UiSound.BACK)
                onClose()
            })
            if (activeHub != MetroMiniHubType.BRIEFING) {
                MetroOutlineChip("open full app →", selected = true, onClick = {
                    graph.sounds.play(UiSound.LAUNCH)
                    onOpenFullApp(activeHub)
                })
            }
        }
    }
}

@Composable
private fun PreferredAppPickerSection(
    sectionTitle: String,
    selectedAppKey: String,
    candidates: List<AppEntry>,
    defaultLabel: String,
    onSelect: (String) -> Unit,
) {
    val scheme = LocalPhoneColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText(sectionTitle, style = PhoneType.SectionLabel.copy(color = scheme.accent))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetroOutlineChip(defaultLabel, selected = selectedAppKey.isEmpty(), onClick = { onSelect("") })
            for (app in candidates) {
                MetroOutlineChip(app.label.lowercase(), selected = selectedAppKey == app.key.value, onClick = { onSelect(app.key.value) })
            }
        }
    }
}

@Composable
private fun PeopleMiniHubBody(
    prefs: PhonePrefs,
    customizing: Boolean,
    onRequestPermission: (String) -> Unit,
) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val contacts by graph.people.contacts.collectAsState()
    val apps by graph.catalog.apps.collectAsState()
    var filter by remember { mutableStateOf("") }

    if (customizing) {
        val peopleApps = remember(apps) {
            val kws = listOf("contact", "dialer", "phone", "people", "whatsapp", "telegram", "signal", "messages")
            apps.filter { a -> kws.any { kw -> a.packageName.contains(kw, ignoreCase = true) || a.label.contains(kw, ignoreCase = true) } }.take(10)
        }
        Column(
            Modifier.fillMaxWidth().background(scheme.surface).border(1.5.dp, scheme.accent).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText("CUSTOMIZE PEOPLE HUB", style = PhoneType.SectionLabel.copy(color = scheme.accent))
            SettingsToggleRow("Show contact photos on Start tile", prefs.peopleShowPhotos) {
                scope.launch { graph.settings.update { it.copy(peopleShowPhotos = !it.peopleShowPhotos) } }
            }
            PreferredAppPickerSection(
                sectionTitle = "DEFAULT FULL APP",
                selectedAppKey = prefs.preferredPeopleAppKey,
                candidates = peopleApps,
                defaultLabel = "system contacts",
                onSelect = { key -> scope.launch { graph.settings.update { it.copy(preferredPeopleAppKey = key) } } },
            )
        }
    }

    if (!graph.people.hasPermission) {
        BasicText(
            text = "Grant Contacts permission to populate your People Hub mosaic and quick-contact cards.",
            style = PhoneType.Body.copy(color = scheme.textSecondary),
        )
        MetroOutlineChip("grant contacts access", selected = true, onClick = {
            onRequestPermission(android.Manifest.permission.READ_CONTACTS)
        })
        return
    }

    if (contacts.isEmpty()) {
        BasicText("No contacts found yet.", style = PhoneType.Body.copy(color = scheme.textSecondary))
        return
    }

    // Inline search box
    Box(
        Modifier
            .fillMaxWidth()
            .border(1.5.dp, scheme.searchBorder)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (filter.isEmpty()) {
            BasicText("filter contacts...", style = PhoneType.Body.copy(color = scheme.textMuted))
        }
        BasicTextField(
            value = filter,
            onValueChange = { filter = it },
            singleLine = true,
            textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
            cursorBrush = SolidColor(scheme.accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }

    val filtered = remember(contacts, filter) {
        val q = filter.trim()
        if (q.isEmpty()) contacts else contacts.filter { it.displayName.contains(q, ignoreCase = true) }
    }

    BasicText("STARRED & RECENT (${filtered.size})", style = PhoneType.SectionLabel.copy(color = scheme.accent))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (c in filtered) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(scheme.surface)
                    .clickable {
                        val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, c.id.toString())
                        graph.actions.start(Intent(Intent.ACTION_VIEW, uri))
                    }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(46.dp).background(scheme.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    if (prefs.peopleShowPhotos && c.photo != null) {
                        Image(
                            bitmap = c.photo,
                            contentDescription = c.displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        BasicText(c.initials, style = PhoneType.BodyBold.copy(color = contentOnSurface(scheme.accent)))
                    }
                }
                Column(Modifier.weight(1f)) {
                    BasicText(c.displayName, style = PhoneType.AppListRow.copy(color = scheme.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText("tap to call or message", style = PhoneType.Caption.copy(color = scheme.textMuted))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeatherMiniHubBody(prefs: PhonePrefs, customizing: Boolean) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val weather by graph.weather.weather.collectAsState()
    val apps by graph.catalog.apps.collectAsState()
    val cities = remember(prefs.savedCitiesRaw, prefs.weatherCity) { prefs.savedCities() }

    var cityQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<SavedWeatherCity>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    fun encodeCities(list: List<SavedWeatherCity>): String =
        list.joinToString(";") { "${it.name.replace('|', ' ').replace(';', ' ')}|${it.lat}|${it.lon}" }

    if (customizing) {
        val weatherApps = remember(apps) {
            val kws = listOf("weather", "accuweather", "carrot", "breezy", "yr.no", "windy", "radar", "forecast", "climate")
            apps.filter { a -> kws.any { kw -> a.packageName.contains(kw, ignoreCase = true) || a.label.contains(kw, ignoreCase = true) } }.take(10)
        }
        Column(
            Modifier.fillMaxWidth().background(scheme.surface).border(1.5.dp, scheme.accent).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText("CUSTOMIZE WEATHER & CITIES", style = PhoneType.SectionLabel.copy(color = scheme.accent))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .weight(1f)
                        .border(1.5.dp, scheme.searchBorder)
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                ) {
                    if (cityQuery.isEmpty()) {
                        BasicText("add any city (e.g. Toronto, Seoul)...", style = PhoneType.Caption.copy(color = scheme.textMuted))
                    }
                    BasicTextField(
                        value = cityQuery,
                        onValueChange = { cityQuery = it },
                        singleLine = true,
                        textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                        cursorBrush = SolidColor(scheme.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                MetroOutlineChip(if (searching) "..." else "find", selected = true, onClick = {
                    if (cityQuery.trim().length < 2) return@MetroOutlineChip
                    scope.launch {
                        searching = true
                        searchResults = graph.weather.searchCities(cityQuery)
                        searching = false
                    }
                })
            }
            if (searchResults.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (cand in searchResults) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(scheme.surfaceSubtle)
                                .clickable {
                                    graph.sounds.play(UiSound.SELECT)
                                    val updated = (listOf(cand) + cities.filterNot { it.name.equals(cand.name, ignoreCase = true) }).take(8)
                                    cityQuery = ""
                                    searchResults = emptyList()
                                    scope.launch {
                                        graph.settings.update {
                                            it.copy(
                                                weatherCity = cand.name,
                                                weatherLat = cand.lat,
                                                weatherLon = cand.lon,
                                                savedCitiesRaw = encodeCities(updated),
                                            )
                                        }
                                        graph.weather.loadCachedOrFetch(cand.name, cand.lat, cand.lon, prefs.useCelsius, force = true)
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            BasicText(cand.name, style = PhoneType.Body.copy(color = scheme.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicText("+ add", style = PhoneType.Caption.copy(color = scheme.accent))
                        }
                    }
                }
            }
            if (cities.size > 1) {
                BasicText("REMOVE SAVED CITIES", style = PhoneType.Caption.copy(color = scheme.textMuted))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in cities) {
                        MetroOutlineChip("✕ ${c.name.lowercase()}", selected = false, onClick = {
                            val remaining = cities.filterNot { it.name == c.name }
                            if (remaining.isNotEmpty()) {
                                val nextActive = if (prefs.weatherCity == c.name) remaining.first() else null
                                scope.launch {
                                    graph.settings.update { cur ->
                                        cur.copy(
                                            savedCitiesRaw = encodeCities(remaining),
                                            weatherCity = nextActive?.name ?: cur.weatherCity,
                                            weatherLat = nextActive?.lat ?: cur.weatherLat,
                                            weatherLon = nextActive?.lon ?: cur.weatherLon,
                                        )
                                    }
                                    if (nextActive != null) {
                                        graph.weather.loadCachedOrFetch(nextActive.name, nextActive.lat, nextActive.lon, prefs.useCelsius, force = true)
                                    }
                                }
                            }
                        })
                    }
                }
            }
            PreferredAppPickerSection(
                sectionTitle = "DEFAULT FULL WEATHER APP",
                selectedAppKey = prefs.preferredWeatherAppKey,
                candidates = weatherApps,
                defaultLabel = "web forecast",
                onSelect = { key -> scope.launch { graph.settings.update { it.copy(preferredWeatherAppKey = key) } } },
            )
        }
    }

    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (city in cities) {
            val active = city.name == prefs.weatherCity
            MetroOutlineChip(city.name.lowercase(), selected = active, onClick = {
                graph.sounds.play(UiSound.SELECT)
                scope.launch {
                    graph.settings.update { it.copy(weatherCity = city.name, weatherLat = city.lat, weatherLon = city.lon) }
                    graph.weather.loadCachedOrFetch(city.name, city.lat, city.lon, prefs.useCelsius, force = true)
                }
            })
        }
    }

    Row(
        Modifier.fillMaxWidth().background(scheme.surface).padding(18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(
                text = weather?.let { "${it.tempDegrees}°" } ?: "—",
                style = PhoneType.PanoramaTitle.copy(color = scheme.textPrimary),
            )
            BasicText(
                text = weather?.condition?.label ?: "Tap refresh to fetch live forecast",
                style = PhoneType.Body.copy(color = scheme.textSecondary),
            )
            if (weather != null) {
                BasicText(
                    text = "Today H ${weather!!.highDegrees}° / L ${weather!!.lowDegrees}°",
                    style = PhoneType.Caption.copy(color = scheme.accent),
                )
            }
        }
        WeatherConditionIcon(
            condition = weather?.condition ?: WeatherCondition.PARTLY_CLOUDY,
            tint = scheme.accent,
            modifier = Modifier.size(64.dp),
        )
    }

    if (weather != null) {
        Column(Modifier.fillMaxWidth().background(scheme.surfaceSubtle).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText("TOMORROW", style = PhoneType.SectionLabel.copy(color = scheme.accent))
            BasicText(
                text = "${weather!!.tomorrowHigh}° · ${weather!!.tomorrowCondition.label}",
                style = PhoneType.AppListRow.copy(color = scheme.textPrimary),
            )
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MetroOutlineChip(if (prefs.useCelsius) "unit: °C" else "unit: °F", selected = false, onClick = {
            scope.launch {
                val nextC = !prefs.useCelsius
                graph.settings.update { it.copy(useCelsius = nextC) }
                graph.weather.loadCachedOrFetch(prefs.weatherCity, prefs.weatherLat, prefs.weatherLon, nextC, force = true)
            }
        })
        MetroOutlineChip("refresh now", selected = true, onClick = {
            graph.sounds.play(UiSound.SELECT)
            graph.refreshLiveSources(forceWeather = true)
        })
    }
}

@Composable
private fun CalendarMiniHubBody(
    prefs: PhonePrefs,
    customizing: Boolean,
    onRequestPermission: (String) -> Unit,
) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val clock by graph.clockBattery.snapshot.collectAsState()
    val agenda by graph.calendar.upcoming.collectAsState()
    val apps by graph.catalog.apps.collectAsState()

    if (customizing) {
        val calApps = remember(apps) {
            val kws = listOf("calendar", "ecalendar", "outlook", "proton.android.calendar", "businesscalendar", "digical", "simplecalendar")
            apps.filter { a -> kws.any { kw -> a.packageName.contains(kw, ignoreCase = true) || a.label.contains(kw, ignoreCase = true) } }.take(10)
        }
        Column(
            Modifier.fillMaxWidth().background(scheme.surface).border(1.5.dp, scheme.accent).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText("CUSTOMIZE CALENDAR HUB", style = PhoneType.SectionLabel.copy(color = scheme.accent))
            BasicText("AGENDA LOOKAHEAD", style = PhoneType.Caption.copy(color = scheme.textMuted))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (days in listOf(1, 3, 7)) {
                    MetroOutlineChip("${days}d", selected = prefs.calendarLookaheadDays == days, onClick = {
                        scope.launch {
                            graph.settings.update { it.copy(calendarLookaheadDays = days) }
                            graph.calendar.refresh(lookaheadDays = days)
                        }
                    })
                }
            }
            PreferredAppPickerSection(
                sectionTitle = "DEFAULT FULL CALENDAR APP",
                selectedAppKey = prefs.preferredCalendarAppKey,
                candidates = calApps,
                defaultLabel = "system calendar",
                onSelect = { key -> scope.launch { graph.settings.update { it.copy(preferredCalendarAppKey = key) } } },
            )
        }
    }

    Row(
        Modifier.fillMaxWidth().background(scheme.surface).padding(16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            BasicText(clock.dayOfWeek.eraCase(prefs.headerEra), style = PhoneType.Body.copy(color = scheme.accent))
            BasicText("${clock.monthText} ${clock.dayOfMonth}".eraCase(prefs.headerEra), style = PhoneType.FolderTitle.copy(color = scheme.textPrimary))
        }
        MetroOutlineChip("+ new event", selected = true, onClick = {
            graph.sounds.play(UiSound.SELECT)
            val insert = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            graph.actions.start(insert)
        })
    }

    if (!graph.calendar.hasPermission) {
        BasicText(
            text = "Grant Calendar permission to show your upcoming agenda on Start and in this Mini-Hub.",
            style = PhoneType.Body.copy(color = scheme.textSecondary),
        )
        MetroOutlineChip("grant calendar access", selected = true, onClick = {
            onRequestPermission(android.Manifest.permission.READ_CALENDAR)
        })
        return
    }

    BasicText("UPCOMING (${prefs.calendarLookaheadDays}D)", style = PhoneType.SectionLabel.copy(color = scheme.accent))
    if (agenda.isEmpty()) {
        BasicText("No upcoming events in the next ${prefs.calendarLookaheadDays} day(s).", style = PhoneType.Body.copy(color = scheme.textSecondary))
    } else {
        for (ev in agenda) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(scheme.surface).padding(12.dp)) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(scheme.accent))
                Spacer(Modifier.width(12.dp))
                Column {
                    BasicText(ev.title, style = PhoneType.AppListRow.copy(color = scheme.textPrimary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val sub = if (ev.location.isNotEmpty()) "${ev.timeLabel} · ${ev.location}" else ev.timeLabel
                    BasicText(sub, style = PhoneType.Caption.copy(color = scheme.textSecondary))
                }
            }
        }
    }
}

@Composable
private fun MusicMiniHubBody(prefs: PhonePrefs, customizing: Boolean) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val nowPlaying by graph.nowPlayingState.collectAsState()
    val audioRoute by graph.actions.audioRoute.collectAsState()
    val apps by graph.catalog.apps.collectAsState()

    val mediaApps = remember(apps) {
        val kws = listOf("spotify", "music", "ytmusic", "podcast", "audible", "soundcloud", "tidal", "apple.android.music", "vlc", "poweramp", "plexamp", "deezer", "qobuz", "bandcamp")
        apps.filter { a -> kws.any { kw -> a.packageName.contains(kw, ignoreCase = true) || a.label.contains(kw, ignoreCase = true) } }.take(10)
    }

    if (customizing) {
        Column(
            Modifier.fillMaxWidth().background(scheme.surface).border(1.5.dp, scheme.accent).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText("CUSTOMIZE MUSIC TILE", style = PhoneType.SectionLabel.copy(color = scheme.accent))
            SettingsToggleRow("Show album art", prefs.musicShowAlbumArt) {
                scope.launch { graph.settings.update { it.copy(musicShowAlbumArt = !it.musicShowAlbumArt) } }
            }
            SettingsToggleRow("Scrolling artist text", prefs.musicMarqueeEnabled) {
                scope.launch { graph.settings.update { it.copy(musicMarqueeEnabled = !it.musicMarqueeEnabled) } }
            }
            PreferredAppPickerSection(
                sectionTitle = "PREFERRED MUSIC APP",
                selectedAppKey = prefs.preferredMusicAppKey,
                candidates = mediaApps,
                defaultLabel = "active session",
                onSelect = { key -> scope.launch { graph.settings.update { it.copy(preferredMusicAppKey = key) } } },
            )
        }
    }

    if (audioRoute != null) {
        BasicText("OUTPUT · 🎧 $audioRoute", style = PhoneType.SectionLabel.copy(color = scheme.accent))
    }

    if (!graph.hasNotificationAccess) {
        Column(Modifier.fillMaxWidth().background(scheme.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BasicText(
                text = "Notification Access is needed for Android to share active music track info, album art, and play/pause controls with Metro.",
                style = PhoneType.Body.copy(color = scheme.textSecondary),
            )
            MetroOutlineChip("grant notification access →", selected = true, onClick = {
                graph.openNotificationAccessSettings()
            })
        }
    } else if (nowPlaying == null) {
        Box(Modifier.fillMaxWidth().background(scheme.surface).padding(18.dp)) {
            BasicText(
                text = "Nothing playing right now. Start a track in any media app below and Metro will sync track title, artist, album art, and controls automatically.",
                style = PhoneType.Body.copy(color = scheme.textSecondary),
            )
        }
    } else {
        Column(Modifier.fillMaxWidth().background(scheme.surface).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BasicText("PLAYING VIA ${nowPlaying!!.appLabel.uppercase()}", style = PhoneType.SectionLabel.copy(color = scheme.accent))
            if (prefs.musicShowAlbumArt && nowPlaying!!.art != null) {
                Image(
                    bitmap = nowPlaying!!.art!!,
                    contentDescription = nowPlaying!!.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                )
            }
            BasicText(
                text = nowPlaying!!.artist.ifEmpty { nowPlaying!!.appLabel }.eraCase(prefs.headerEra),
                style = PhoneType.FolderTitle.copy(color = scheme.accent),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                text = nowPlaying!!.title,
                style = PhoneType.AppListRow.copy(color = scheme.textPrimary),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetroOutlineChip("⏮ prev", false, { graph.nowPlaying.previous() })
                MetroOutlineChip(if (nowPlaying!!.playing) "❚❚ pause" else "▶ play", true, { graph.nowPlaying.playPause() })
                MetroOutlineChip("⏭ next", false, { graph.nowPlaying.next() })
            }
        }
    }

    if (mediaApps.isNotEmpty()) {
        val context = LocalContext.current
        val lockedKeys by graph.lockedAppKeys.collectAsState()
        val lockedPkgs by graph.lockedPackages.collectAsState()
        BasicText("MEDIA APPS", style = PhoneType.SectionLabel.copy(color = scheme.accent))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in mediaApps) {
                MetroOutlineChip(m.label.lowercase(), selected = false, onClick = {
                    val launch = {
                        graph.sounds.play(UiSound.LAUNCH)
                        graph.catalog.launch(m.key)
                        Unit
                    }
                    if (m.key in lockedKeys || m.packageName in lockedPkgs) {
                        graph.biometrics.authenticate(context, "Unlock ${m.label}", onSuccess = { launch() })
                    } else {
                        launch()
                    }
                })
            }
        }
    }
}

@Composable
private fun BriefingMiniHubBody(prefs: PhonePrefs, customizing: Boolean) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()
    val notifs by graph.notifications.collectAsState()
    val agenda by graph.calendar.upcoming.collectAsState()
    val weather by graph.weather.weather.collectAsState()
    val lockedPackages by graph.lockedPackages.collectAsState()
    val clockSnap by graph.clockBattery.snapshot.collectAsState()
    val hour24 = remember(clockSnap.timeText) { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }

    if (customizing) {
        Column(
            Modifier.fillMaxWidth().background(scheme.surface).border(1.5.dp, scheme.accent).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText("CUSTOMIZE DAILY BRIEFING", style = PhoneType.SectionLabel.copy(color = scheme.accent))
            SettingsToggleRow("Enable Daily Briefing tile", prefs.aiDailyBriefing) {
                scope.launch { graph.settings.update { it.copy(aiDailyBriefing = !it.aiDailyBriefing) } }
            }
            SettingsToggleRow("Hide message body previews", prefs.hideNotificationBody) {
                scope.launch { graph.settings.update { it.copy(hideNotificationBody = !it.hideNotificationBody) } }
            }
        }
    }

    val aiState by graph.aiRuntime.state.collectAsState()
    val digest by graph.aiBriefing.collectAsState()
    val loading by graph.aiBriefingLoading.collectAsState()
    val failed by graph.aiBriefingFailed.collectAsState()
    LaunchedEffect(aiState, prefs.aiDailyBriefing, prefs.hideNotificationBody, lockedPackages, notifs, agenda, weather, hour24) {
        graph.refreshAiBriefingIfNeeded(hour24)
    }

    val engineTag = when (val st = aiState) {
        is AiAvailabilityState.Tier1Ready -> st.modelName
        is AiAvailabilityState.Tier2Ready -> st.modelName
        else -> "AI off"
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(engineTag, style = PhoneType.Caption.copy(color = scheme.accent))
        if (aiState.isInferenceReady && prefs.aiDailyBriefing) {
            MetroOutlineChip(if (loading) "summarizing..." else "refresh", selected = false, onClick = {
                if (!loading) {
                    graph.sounds.play(UiSound.SELECT)
                    graph.refreshAiBriefingIfNeeded(hour24, force = true)
                }
            })
        }
    }

    val activeDigest = digest
    if (activeDigest == null) {
        val msg = when {
            !aiState.isInferenceReady || !prefs.aiDailyBriefing ->
                "Daily Briefing is off. Enable AI in Settings → System."
            loading -> "Summarizing..."
            failed -> "Couldn't generate a summary right now. Tap refresh to retry."
            else -> "Ready to summarize."
        }
        BasicText(msg, style = PhoneType.Body.copy(color = scheme.textSecondary))
        return
    }

    Column(Modifier.fillMaxWidth().background(scheme.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText("SUMMARY", style = PhoneType.SectionLabel.copy(color = scheme.accent))
        BasicText(activeDigest.headline, style = PhoneType.FolderTitle.copy(color = scheme.textPrimary))
        BasicText(activeDigest.detail, style = PhoneType.Body.copy(color = scheme.textSecondary))
        if (activeDigest.excludedSensitiveCount > 0) {
            BasicText(
                text = "${activeDigest.excludedSensitiveCount} private alert(s) hidden.",
                style = PhoneType.Caption.copy(color = scheme.textMuted),
            )
        }
    }

    val privateSpaceSerials by graph.privateSpaceSerials.collectAsState()
    val safeNotifs = remember(notifs, lockedPackages, privateSpaceSerials) {
        notifs.filterNot { BriefingEngine.isSensitiveNotification(it, lockedPackages, privateSpaceSerials) }
    }
    var hubReplyTarget by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var hubReplyDraft by remember { mutableStateOf("") }
    if (safeNotifs.isNotEmpty()) {
        BasicText("RECENT UPDATES", style = PhoneType.SectionLabel.copy(color = scheme.accent))
        for (n in safeNotifs.take(8)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(scheme.surfaceSubtle)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        text = "${n.appLabel} · ${n.title}",
                        style = PhoneType.BodyBold.copy(color = scheme.textPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable {
                            CoreNotificationMapper.openNotification(context, graph.notifHub, n.key)
                        },
                    )
                    if (n.clearable) {
                        BasicText(
                            text = "read",
                            style = PhoneType.Caption.copy(color = scheme.textMuted),
                            modifier = Modifier
                                .clickable {
                                    graph.sounds.play(UiSound.BACK)
                                    graph.notifHub.cancel(n.key)
                                }
                                .padding(start = 8.dp),
                        )
                    }
                }
                if (!prefs.hideNotificationBody && n.text.isNotEmpty()) {
                    BasicText(n.text, style = PhoneType.Caption.copy(color = scheme.textSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (!prefs.hideNotificationBody && n.actions.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (act in n.actions.take(2)) {
                            MetroOutlineChip(
                                text = act.title.lowercase(),
                                selected = hubReplyTarget == (n.key to act.index),
                                onClick = {
                                    graph.sounds.play(UiSound.SELECT)
                                    if (act.hasRemoteInput) {
                                        hubReplyTarget = if (hubReplyTarget == (n.key to act.index)) null else (n.key to act.index)
                                        hubReplyDraft = ""
                                    } else {
                                        CoreNotificationMapper.triggerAction(context, graph.notifHub, n.key, act.index)
                                    }
                                },
                            )
                        }
                    }
                }
                val activeReply = hubReplyTarget
                if (activeReply != null && activeReply.first == n.key) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .weight(1f)
                                .border(1.dp, scheme.accent)
                                .background(scheme.canvas)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            if (hubReplyDraft.isEmpty()) {
                                BasicText("reply inline...", style = PhoneType.Caption.copy(color = scheme.textMuted))
                            }
                            BasicTextField(
                                value = hubReplyDraft,
                                onValueChange = { hubReplyDraft = it },
                                singleLine = true,
                                textStyle = PhoneType.Caption.copy(color = scheme.textPrimary),
                                cursorBrush = SolidColor(scheme.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        MetroOutlineChip("send", selected = true, onClick = {
                            if (hubReplyDraft.isNotBlank()) {
                                val ok = CoreNotificationMapper.sendDirectReply(context, graph.notifHub, activeReply.first, activeReply.second, hubReplyDraft)
                                if (ok) {
                                    graph.sounds.play(UiSound.SELECT)
                                    hubReplyDraft = ""
                                    hubReplyTarget = null
                                } else {
                                    Toast.makeText(context, "Reply could not be sent.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        })
                    }
                }
            }
        }
    }
}
