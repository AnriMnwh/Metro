package app.metro.launcher.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Switchable features, listed in this order on the Features page. Stored as [LauncherPrefs.featuresOff], so a
 * feature added later defaults On with no migration. Off means fully gone: no UI, no source, no service, no prompt.
 * [parent] is the feature this one only works inside (it cannot be switched while the parent is off); [deletes] names
 * the data that switching it off deletes, so the switch asks first.
 */
enum class Feature(
    val key: String,
    val title: String,
    val summary: String,
    val parent: Feature? = null,
    val deletes: String? = null,
) {
    ACTIVITY("activity", "Activity", "The Activity pane: your profile, top games, playtime and screenshots."),
    PLAY_STATS("play_stats", "Play stats", "Score, top games and weekly playtime from usage access.", deletes = "the play stats"),
    WHATS_ON("whats_on", "What's on", "The What's on pane: media, recordings and notifications."),
    NOW_PLAYING("now_playing", "Now playing", "The playing media and its controls. Needs notification access.", parent = WHATS_ON),
    CAPTURES("captures", "Screenshots and recordings", "Recent captures from your photos and videos."),
    NOTIFICATIONS("notifications", "Notifications", "The notification count, list and panel. Needs notification access."),
    IN_GAME_GUIDE("in_game_guide", "Quick settings over games", "Hold your controller trigger in a game to open Quick settings. Needs the accessibility service."),
    RETROID_CONTROLS("retroid_controls", "Retroid controls", "Refresh rate, controller style, triggers, charging and lights in Quick settings."),
    ANTI_BURN_IN("anti_burn_in", "Burn-in protection", "Moves the clock and headers a little every few minutes and dims Metro after 2 minutes idle."),
    GAME_ART("game_art", "Game art", "Cover art for games from SteamGridDB. Needs your SteamGridDB key.", deletes = "the downloaded art"),
    STORE_ONLINE("store_online", "Store feeds", "New apps, itch.io games and emulator updates in Store.", deletes = "the cached Store feeds"),
    NEWS("news", "News and videos", "News feeds and video channels in What's on.", parent = WHATS_ON, deletes = "the cached news feeds"),
    LAN_SETUP("lan_setup", "Set up from phone", "A short-lived Wi-Fi page for typing your key and feeds from a phone."),
    SNAP("snap", "Side by side", "Opens a second app beside the current one in a 50/50 split, for apps that support it."),
    ROMS("roms", "Games from emulators",
        "ROMs from your Emulation folder, Vita3K titles and native ports, launched in your emulators. Needs folder access.",
        deletes = "the games list and launch history"),
}

/**
 * The text under [Feature.title] on the Features page: the summary, the dependency and what Off deletes.
 */
fun Feature.description(): String = buildString {
    append(summary)
    parent?.let { append(" (needs ").append(it.title).append(')') }
    deletes?.let { append(" Off deletes ").append(it).append('.') }
}

/**
 * These prefs with [f] switched [on], or null when the switch is not allowed: the parent feature is off, or Off deletes
 * data and the user has not [confirmed].
 */
fun LauncherPrefs.switched(f: Feature, on: Boolean, confirmed: Boolean = false): LauncherPrefs? = when {
    f.parent?.let { !isOn(it) } == true -> null
    !on && f.deletes != null && !confirmed -> null
    else -> copy(featuresOff = if (on) featuresOff - f.key else featuresOff + f.key)
}

fun LauncherPrefs.isOn(f: Feature): Boolean = f.key !in featuresOff

/** [f] is on and so is its [Feature.parent], if any: whether the feature can actually do anything. */
fun LauncherPrefs.isOnWithParent(f: Feature): Boolean = isOn(f) && f.parent?.let(::isOn) != false

fun Flow<LauncherPrefs>.featureOn(f: Feature): Flow<Boolean> = map { it.isOn(f) }.distinctUntilChanged()

/**
 * [source] while [on] is true, else [off]. [source] is invoked only on a switch to On, and its flow is cancelled on
 * the switch to Off, so a feature's source is never built or kept running while the feature is off.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun <T> gate(on: Flow<Boolean>, off: T, source: () -> Flow<T>): Flow<T> =
    on.distinctUntilChanged().flatMapLatest { if (it) source() else flowOf(off) }
