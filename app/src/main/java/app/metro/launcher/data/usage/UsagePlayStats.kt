package app.metro.launcher.data.usage

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.AppRepository
import app.metro.launcher.core.LibraryStore
import app.metro.launcher.core.PlayStats
import app.metro.launcher.core.RomLibrary
import app.metro.launcher.core.RomRun
import app.metro.launcher.core.StatsSnapshot
import app.metro.launcher.core.UsageEvt
import app.metro.launcher.core.UsageKind
import app.metro.launcher.core.UsageSource
import app.metro.launcher.core.attributeRoms
import app.metro.launcher.core.foldSessions
import app.metro.launcher.core.snapshot
import app.metro.launcher.core.statsId
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Play stats folded from usage events into `filesDir/stats/days.tsv` on [refresh] only: no background work, nothing
 * registered. The snapshot is recomputed from memory while collected, so re-marking a game updates it at once.
 */
class UsagePlayStats(
    private val context: Context,
    private val usage: UsageSource,
    private val apps: AppRepository,
    private val library: LibraryStore,
    scope: CoroutineScope,
    private val roms: () -> RomLibrary? = { null },
) : PlayStats {
    private val file = File(File(context.filesDir, StatsFile.DIR), StatsFile.NAME)
    private val lock = Mutex()
    private val data = MutableStateFlow<StatsData?>(null)

    override val snapshot: StateFlow<StatsSnapshot?> =
        combine(data, apps.apps, library.gameOverrides) { d, entries, overrides ->
            d ?: return@combine null
            val zone = ZoneId.systemDefault()
            snapshot(
                days = d.days,
                games = gameIds(d.games, entries, overrides),
                todayEpochDay = LocalDate.now(zone).toEpochDay(),
                firstDay = WeekFields.of(Locale.getDefault()).firstDayOfWeek,
            )
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    override suspend fun refresh(force: Boolean) {
        if (!usage.hasAccess) {
            data.value = null
            return
        }
        val entries = apps.apps.value
        val overrides = library.gameOverrides.first()
        lock.withLock {
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val stored = data.value ?: StatsFile.read(file)
                if (!force && stored != null && now - stored.ingestedMs in 0 until MIN_INTERVAL_MS) {
                    data.value = stored
                    return@withContext
                }
                val since = stored?.ingestedMs?.coerceAtMost(now) ?: (now - FIRST_RUN_MS)
                val romLib = roms()
                var attributedRun: RomRun? = null
                val folded = runCatching {
                    val log = if (romLib == null) emptyList() else romLib.launchesSince(since)
                    val attributed = attributeRoms(
                        events(since, now),
                        log,
                        if (romLib == null) null else stored?.run,
                    )
                    attributedRun = attributed.run
                    foldSessions(attributed.events, stored?.open, now, ZoneId.systemDefault())
                }.getOrNull() ?: run {
                    data.value = stored
                    return@withContext
                }
                val zone = ZoneId.systemDefault()
                val today = LocalDate.now(zone).toEpochDay()
                val minDay = today - MAX_HISTORY_DAYS
                val mergedDays = StatsFile.merge(stored?.days.orEmpty(), folded.days.filter { it.id != context.packageName })
                    .filter { it.epochDay in minDay..today + 1 }
                val gamesSet = gameIds(stored?.games.orEmpty(), entries, overrides).let { set ->
                    if (set.size <= MAX_GAME_IDS) set
                    else {
                        val activeIds = entries.mapTo(HashSet()) { it.statsId }
                        val playedIds = mergedDays.mapTo(HashSet()) { it.id }
                        set.filterTo(LinkedHashSet()) { it in activeIds || it in playedIds }.take(MAX_GAME_IDS).toSet()
                    }
                }
                val next = StatsData(
                    ingestedMs = now,
                    open = folded.open,
                    games = gamesSet,
                    days = mergedDays,
                    run = attributedRun,
                )
                // An unwritable file (full or ejected storage) must not crash Home on every start; keep the fold in
                // memory and retry the write on the next refresh.
                runCatching { StatsFile.write(file, next) }
                data.value = next
            }
        }
    }

    /** Deletes the stats folder and forgets everything; used when `play_stats` is switched off. */
    suspend fun wipe() {
        lock.withLock {
            data.value = null
            withContext(Dispatchers.IO) { deleteFiles(context) }
        }
    }

    private fun events(since: Long, until: Long): List<UsageEvt> {
        val out = ArrayList<UsageEvt>()
        val stream = context.getSystemService(UsageStatsManager::class.java).queryEvents(since, until) ?: return out
        val e = UsageEvents.Event()
        while (stream.hasNextEvent()) {
            stream.getNextEvent(e)
            val kind = when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> UsageKind.RESUMED
                UsageEvents.Event.ACTIVITY_PAUSED -> UsageKind.PAUSED
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> UsageKind.SCREEN_OFF
                UsageEvents.Event.DEVICE_SHUTDOWN -> UsageKind.SHUTDOWN
                else -> null
            } ?: continue
            out += UsageEvt(e.timeStamp, e.packageName.orEmpty(), kind)
        }
        return out
    }

    companion object {
        private const val MIN_INTERVAL_MS = 10L * 60 * 1000
        private const val FIRST_RUN_MS = 7L * 24 * 60 * 60 * 1000
        private const val MAX_HISTORY_DAYS = 365L
        private const val MAX_GAME_IDS = 2_000

        /** Removes the stats folder without building the source. */
        fun deleteFiles(context: Context) {
            File(context.filesDir, StatsFile.DIR).deleteRecursively()
        }

        /**
         * Installed packages count by their effective flag (user override, else category; a package is a game if any
         * of its activities is). Uninstalled ids keep their last known status from [known].
         */
        fun gameIds(known: Set<String>, entries: List<AppEntry>, overrides: Map<AppKey, Boolean>): Set<String> {
            val installed = HashSet<String>()
            val games = HashSet<String>()
            for (e in entries) {
                val id = e.statsId
                installed += id
                if (overrides[e.key] ?: e.isGame) games += id
            }
            return known.filterTo(games) { it !in installed }
        }
    }
}
