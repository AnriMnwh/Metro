package app.metro.phone.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.text.format.DateFormat
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.metro.core.io.AtomicFiles
import app.metro.core.io.Http
import app.metro.core.io.HttpResult
import app.metro.core.io.onMeteredNetwork
import app.metro.core.model.sanitizePersistedField
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// --- Calendar Agenda Source ----------------------------------------------------------------------------------------

data class CalendarAgendaItem(
    val title: String,
    val timeLabel: String,
    val location: String,
    val allDay: Boolean,
)

class CalendarAgendaSource(private val context: Context) {
    val hasPermission: Boolean
        get() = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private val _upcoming = MutableStateFlow<List<CalendarAgendaItem>>(emptyList())
    val upcoming: StateFlow<List<CalendarAgendaItem>> = _upcoming.asStateFlow()

    suspend fun refresh(lookaheadDays: Int = 3) {
        if (!hasPermission) {
            _upcoming.value = emptyList()
            return
        }
        _upcoming.value = withContext(Dispatchers.IO) { queryUpcoming(limit = 8, lookaheadDays = lookaheadDays.coerceIn(1, 14)) }
    }

    private fun queryUpcoming(limit: Int, lookaheadDays: Int): List<CalendarAgendaItem> {
        val now = System.currentTimeMillis()
        val end = now + lookaheadDays.toLong() * 24L * 3600_000L
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, now - 10 * 60_000L)
        ContentUris.appendId(builder, end)

        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        return try {
            context.contentResolver.query(
                builder.build(),
                projection,
                "${CalendarContract.Instances.VISIBLE} = 1",
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { c ->
                val titleCol = c.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
                val beginCol = c.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
                val allDayCol = c.getColumnIndexOrThrow(CalendarContract.Instances.ALL_DAY)
                val locCol = c.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_LOCATION)
                val timeFmt = DateFormat.getTimeFormat(context)
                val dayFmt = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEd")
                val utcDayFmt = SimpleDateFormat(dayFmt, Locale.getDefault()).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val utcYmdFmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val localYmdFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
                val localTodayYmd = localYmdFmt.format(Date(now))
                val raw = ArrayList<RawCalendarEvent>(limit * 3)
                while (c.moveToNext() && raw.size < limit * 4) {
                    val title = sanitizePersistedField(c.getString(titleCol).orEmpty(), 80).ifEmpty { "Event" }
                    val beginMs = c.getLong(beginCol)
                    val allDay = c.getInt(allDayCol) != 0
                    val loc = sanitizePersistedField(c.getString(locCol).orEmpty(), 60)
                    val dateObj = Date(beginMs)
                    val isToday = if (allDay) {
                        utcYmdFmt.format(dateObj) == localTodayYmd
                    } else {
                        localTodayYmd == localYmdFmt.format(dateObj)
                    }
                    val whenStr = when {
                        allDay && isToday -> "all day today"
                        allDay -> "${utcDayFmt.format(dateObj)} · all day"
                        isToday -> timeFmt.format(dateObj)
                        else -> "${DateFormat.format(dayFmt, dateObj)} ${timeFmt.format(dateObj)}"
                    }
                    raw += RawCalendarEvent(
                        title = title,
                        beginMs = beginMs,
                        timeLabel = whenStr,
                        location = loc,
                        allDay = allDay,
                    )
                }
                deduplicateEvents(raw, limit)
            }.orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal data class RawCalendarEvent(
        val title: String,
        val beginMs: Long,
        val timeLabel: String,
        val location: String,
        val allDay: Boolean,
    )

    companion object {
        /**
         * Deduplicates identical calendar rows returned by synced accounts (e.g. Samsung Calendar + Google Calendar)
         * by `(normalizedTitle, beginMinuteBucket, allDay)`, preferring the copy with a non-empty location.
         */
        internal fun deduplicateEvents(raw: List<RawCalendarEvent>, limit: Int): List<CalendarAgendaItem> {
            val byKey = LinkedHashMap<String, CalendarAgendaItem>(raw.size)
            for (ev in raw) {
                val bucket = if (ev.allDay) ev.beginMs / 86_400_000L else ev.beginMs / 60_000L
                val key = "${ev.title.trim().lowercase(Locale.US)}|$bucket|${ev.allDay}"
                val candidate = CalendarAgendaItem(
                    title = ev.title,
                    timeLabel = ev.timeLabel,
                    location = ev.location,
                    allDay = ev.allDay,
                )
                val existing = byKey[key]
                if (existing == null) {
                    byKey[key] = candidate
                } else if (existing.location.isEmpty() && candidate.location.isNotEmpty()) {
                    byKey[key] = existing.copy(location = candidate.location)
                }
            }
            return byKey.values.take(limit)
        }
    }
}

// --- Keyless Open-Meteo Weather Source -----------------------------------------------------------------------------

enum class WeatherCondition(val label: String) {
    CLEAR("clear sky"),
    PARTLY_CLOUDY("partly cloudy"),
    CLOUDY("overcast"),
    FOG("mist & fog"),
    RAIN("rain"),
    SNOW("snow"),
    STORM("thunderstorm");

    companion object {
        fun fromWmo(code: Int): WeatherCondition = when (code) {
            0 -> CLEAR
            1, 2 -> PARTLY_CLOUDY
            3 -> CLOUDY
            45, 48 -> FOG
            in 51..67, in 80..82 -> RAIN
            in 71..77, 85, 86 -> SNOW
            in 95..99 -> STORM
            else -> PARTLY_CLOUDY
        }
    }
}

data class WeatherSnapshot(
    val city: String,
    val tempDegrees: Int,
    val highDegrees: Int,
    val lowDegrees: Int,
    val tomorrowHigh: Int,
    val tomorrowCondition: WeatherCondition,
    val condition: WeatherCondition,
    val isCelsius: Boolean,
    val fetchedAtMs: Long,
)

class WeatherSource(
    private val context: Context,
    private val http: Http,
) {
    private val cacheFile = File(context.filesDir, "phone/weather_cache.json")
    private val mutex = Mutex()
    private val _weather = MutableStateFlow<WeatherSnapshot?>(null)
    val weather: StateFlow<WeatherSnapshot?> = _weather.asStateFlow()
    private var backoffUntilMs: Long = 0L

    suspend fun loadCachedOrFetch(
        city: String,
        lat: Double,
        lon: Double,
        celsius: Boolean,
        force: Boolean = false,
    ) {
        mutex.withLock {
            val cleanCity = sanitizeDisplayCity(city)
            val now = System.currentTimeMillis()
            val cached = withContext(Dispatchers.IO) {
                AtomicFiles.readTextCapped(cacheFile, 32 * 1024)?.let { parseCache(it) }
            }
            val cacheMatches = cached != null && sanitizeDisplayCity(cached.city) == cleanCity && cached.isCelsius == celsius
            if (cacheMatches) {
                _weather.value = cached!!.copy(city = cleanCity)
                if (!force && now - cached.fetchedAtMs < FRESH_TTL_MS) return
            }
            if (!force && (now < backoffUntilMs || (cacheMatches && context.onMeteredNetwork()))) return

            val unitParam = if (celsius) "celsius" else "fahrenheit"
            val url = String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min&temperature_unit=%s&forecast_days=2&timezone=auto",
                lat,
                lon,
                unitParam,
            )
            when (val res = http.get(url, maxBytes = 64 * 1024)) {
                is HttpResult.Ok -> {
                    val parsed = parseOpenMeteoResponse(String(res.body, Charsets.UTF_8), cleanCity, celsius, now)
                    if (parsed != null) {
                        _weather.value = parsed
                        backoffUntilMs = 0L
                        withContext(Dispatchers.IO) {
                            AtomicFiles.writeAtomic(cacheFile, encodeCache(parsed))
                        }
                    } else {
                        backoffUntilMs = now + BACKOFF_MS
                    }
                }
                else -> {
                    backoffUntilMs = now + BACKOFF_MS
                }
            }
        }
    }

    /** Keyless Open-Meteo Geocoding city search so users can add any city worldwide inside the Weather Mini-Hub! */
    suspend fun searchCities(query: String): List<app.metro.phone.model.SavedWeatherCity> {
        val clean = query.trim()
        if (clean.length < 2) return emptyList()
        val encoded = Uri.encode(clean)
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=5&language=en&format=json"
        return when (val res = http.get(url, maxBytes = 64 * 1024)) {
            is HttpResult.Ok -> runCatching {
                val arr = JSONObject(String(res.body, Charsets.UTF_8)).optJSONArray("results") ?: return emptyList()
                val out = ArrayList<app.metro.phone.model.SavedWeatherCity>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = sanitizePersistedField(o.optString("name"), 36)
                    val admin = sanitizePersistedField(o.optString("admin1"), 24)
                    val country = sanitizePersistedField(o.optString("country_code"), 8)
                    val lat = o.optDouble("latitude", Double.NaN)
                    val lon = o.optDouble("longitude", Double.NaN)
                    if (name.isEmpty() || lat.isNaN() || lon.isNaN()) continue
                    val display = formatCityDisplay(name, admin, country)
                    out += app.metro.phone.model.SavedWeatherCity(display, lat, lon)
                }
                out
            }.getOrDefault(emptyList())
            else -> emptyList()
        }
    }

    companion object {
        private const val FRESH_TTL_MS = 45L * 60_000L
        private const val BACKOFF_MS = 10L * 60_000L

        /** Formats geocoding city results without duplicating city == admin1 (e.g. "Port of Spain, TT"). */
        fun formatCityDisplay(name: String, admin: String, country: String): String {
            val n = name.trim()
            val a = admin.trim()
            val c = country.trim()
            val secondary = when {
                a.isNotEmpty() && !a.equals(n, ignoreCase = true) -> a
                c.isNotEmpty() && !c.equals(n, ignoreCase = true) -> c
                else -> ""
            }
            return if (secondary.isNotEmpty()) "$n, $secondary" else n
        }

        /** Cleans already-saved duplicate labels such as `"Port of Spain, Port of Spain"` -> `"Port of Spain"`. */
        fun sanitizeDisplayCity(raw: String): String {
            val parts = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size <= 1) return parts.firstOrNull().orEmpty()
            val out = ArrayList<String>(parts.size)
            for (part in parts) {
                if (out.none { it.equals(part, ignoreCase = true) }) out += part
            }
            return out.joinToString(", ")
        }

        fun parseOpenMeteoResponse(raw: String, city: String, celsius: Boolean, nowMs: Long): WeatherSnapshot? = try {
            val root = JSONObject(raw)
            val current = root.getJSONObject("current")
            val daily = root.getJSONObject("daily")
            val temp = current.getDouble("temperature_2m").roundToInt()
            val code = current.optInt("weather_code", 1)
            val highs = daily.getJSONArray("temperature_2m_max")
            val lows = daily.getJSONArray("temperature_2m_min")
            val codes = daily.optJSONArray("weather_code") ?: JSONArray()
            val hi = if (highs.length() > 0) highs.getDouble(0).roundToInt() else temp
            val lo = if (lows.length() > 0) lows.getDouble(0).roundToInt() else temp
            val tomHi = if (highs.length() > 1) highs.getDouble(1).roundToInt() else hi
            val tomCode = if (codes.length() > 1) codes.optInt(1, code) else code
            WeatherSnapshot(
                city = sanitizeDisplayCity(city),
                tempDegrees = temp,
                highDegrees = hi,
                lowDegrees = lo,
                tomorrowHigh = tomHi,
                tomorrowCondition = WeatherCondition.fromWmo(tomCode),
                condition = WeatherCondition.fromWmo(code),
                isCelsius = celsius,
                fetchedAtMs = nowMs,
            )
        } catch (_: Exception) {
            null
        }

        private fun encodeCache(s: WeatherSnapshot): String = JSONObject()
            .put("city", s.city)
            .put("temp", s.tempDegrees)
            .put("hi", s.highDegrees)
            .put("lo", s.lowDegrees)
            .put("tomHi", s.tomorrowHigh)
            .put("tomCond", s.tomorrowCondition.name)
            .put("cond", s.condition.name)
            .put("c", s.isCelsius)
            .put("at", s.fetchedAtMs)
            .toString()

        private fun parseCache(raw: String): WeatherSnapshot? = try {
            val o = JSONObject(raw)
            WeatherSnapshot(
                city = sanitizeDisplayCity(o.getString("city")),
                tempDegrees = o.getInt("temp"),
                highDegrees = o.getInt("hi"),
                lowDegrees = o.getInt("lo"),
                tomorrowHigh = o.optInt("tomHi", o.getInt("hi")),
                tomorrowCondition = runCatching { WeatherCondition.valueOf(o.optString("tomCond")) }
                    .getOrDefault(WeatherCondition.PARTLY_CLOUDY),
                condition = runCatching { WeatherCondition.valueOf(o.getString("cond")) }
                    .getOrDefault(WeatherCondition.PARTLY_CLOUDY),
                isCelsius = o.getBoolean("c"),
                fetchedAtMs = o.getLong("at"),
            )
        } catch (_: Exception) {
            null
        }
    }
}

// --- People Hub Contact Avatar Source ------------------------------------------------------------------------------

data class ContactTileAvatar(
    val id: Long,
    val displayName: String,
    val initials: String,
    val photo: ImageBitmap?,
    val phoneNumber: String = "",
)

class PeopleContactsSource(private val context: Context) {
    val hasPermission: Boolean
        get() = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private val _contacts = MutableStateFlow<List<ContactTileAvatar>>(emptyList())
    val contacts: StateFlow<List<ContactTileAvatar>> = _contacts.asStateFlow()
    private val avatarCache = HashMap<String, ImageBitmap>()
    private val refreshMutex = Mutex()
    private var lastFetchMs: Long = 0L

    suspend fun refresh(force: Boolean = false) = refreshMutex.withLock {
        if (!hasPermission) {
            _contacts.value = emptyList()
            avatarCache.clear()
            return@withLock
        }
        val now = System.currentTimeMillis()
        if (!force && _contacts.value.isNotEmpty() && now - lastFetchMs < CONTACTS_TTL_MS) return@withLock
        val fresh = withContext(Dispatchers.IO) { queryContacts(limit = 24) }
        lastFetchMs = now
        if (fresh != _contacts.value) _contacts.value = fresh
    }

    private fun decodeBoundedAvatar(uri: Uri): ImageBitmap? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        val maxSide = maxOf(opts.outWidth, opts.outHeight)
        var sample = 1
        while (maxSide / (sample * 2) >= 160) sample *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)?.asImageBitmap()
        }
    }.getOrNull()

    private fun queryContacts(limit: Int): List<ContactTileAvatar> {
        val projection = arrayOf(
            ContactsContract.Contacts._ID,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
            ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
            ContactsContract.Contacts.STARRED,
        )
        val base = try {
            context.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                projection,
                "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} IS NOT NULL",
                null,
                "${ContactsContract.Contacts.STARRED} DESC, ${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} ASC",
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(ContactsContract.Contacts._ID)
                val nameCol = c.getColumnIndexOrThrow(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
                val photoCol = c.getColumnIndexOrThrow(ContactsContract.Contacts.PHOTO_THUMBNAIL_URI)
                val out = ArrayList<ContactTileAvatar>(limit)
                while (c.moveToNext() && out.size < limit) {
                    val id = c.getLong(idCol)
                    val name = sanitizePersistedField(c.getString(nameCol).orEmpty(), 40)
                    if (name.isEmpty()) continue
                    val initials = name.split(' ')
                        .filter { it.isNotEmpty() }
                        .take(2)
                        .joinToString("") { it.first().uppercase() }
                        .ifEmpty { "?" }
                    val photoUriStr = c.getString(photoCol)?.takeIf { it.isNotEmpty() }
                    val bmp = photoUriStr?.let { uriStr ->
                        val cacheKey = "$id|$uriStr"
                        avatarCache[cacheKey] ?: decodeBoundedAvatar(Uri.parse(uriStr))?.also { avatarCache[cacheKey] = it }
                    }
                    out += ContactTileAvatar(id = id, displayName = name, initials = initials, photo = bmp)
                }
                out
            }.orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        if (base.isEmpty()) return emptyList()
        val phoneByContactId = queryPrimaryPhones(base.map { it.id })
        return base.map { c -> c.copy(phoneNumber = phoneByContactId[c.id].orEmpty()) }
    }

    private fun queryPrimaryPhones(contactIds: List<Long>): Map<Long, String> {
        if (contactIds.isEmpty()) return emptyMap()
        val out = HashMap<Long, String>(contactIds.size)
        val placeholders = contactIds.joinToString(",") { "?" }
        val args = contactIds.map { it.toString() }.toTypedArray()
        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                ),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} IN ($placeholders)",
                args,
                null,
            )?.use { c ->
                val cidCol = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val numCol = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (c.moveToNext()) {
                    val cid = c.getLong(cidCol)
                    if (cid !in out) {
                        val num = c.getString(numCol).orEmpty().trim().take(32)
                        if (num.isNotEmpty()) out[cid] = num
                    }
                }
            }
        }
        return out
    }

    private companion object {
        const val CONTACTS_TTL_MS = 120_000L
    }
}

/**
 * Pure-Kotlin zero-dependency instant calculator for All Apps Universal Search.
 * Supports `+`, `-`, `*` (`×`), `/` (`÷`), `^`, parentheses, and percentages (`18% of 64`).
 */
object UniversalSearchMath {
    private val PERCENT_OF_REGEX = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*%\s*of\s*(-?\d+(?:\.\d+)?)\s*$""", RegexOption.IGNORE_CASE)
    private val UNIT_CONV_REGEX = Regex(
        """^\s*(-?\d+(?:\.\d+)?)\s*°?\s*([a-zA-Z]+)\s+(?:to|in)\s+°?\s*([a-zA-Z]+)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val HAS_OPERATOR = Regex("""[+\-*/×÷^()]""")

    fun evaluate(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.length < 3 || trimmed.length > 64) return null
        PERCENT_OF_REGEX.matchEntire(trimmed)?.let { m ->
            val pct = m.groupValues[1].toDoubleOrNull() ?: return null
            val base = m.groupValues[2].toDoubleOrNull() ?: return null
            return formatResult((pct / 100.0) * base)
        }
        UNIT_CONV_REGEX.matchEntire(trimmed)?.let { m ->
            val v = m.groupValues[1].toDoubleOrNull() ?: return null
            val from = normalizeUnit(m.groupValues[2]) ?: return null
            val to = normalizeUnit(m.groupValues[3]) ?: return null
            return convertUnits(v, from, to)
        }
        if (!HAS_OPERATOR.containsMatchIn(trimmed)) return null
        val normalized = trimmed.replace('×', '*').replace('÷', '/').replace(" ", "")
        if (normalized.any { it !in "0123456789.+-*/^()" }) return null
        val parser = Parser(normalized)
        val value = parser.parseExpression() ?: return null
        if (parser.pos != normalized.length || value.isNaN() || value.isInfinite()) return null
        return formatResult(value)
    }

    private fun normalizeUnit(raw: String): String? = when (raw.lowercase(Locale.US)) {
        "c", "celsius" -> "c"
        "f", "fahrenheit" -> "f"
        "k", "kelvin" -> "k"
        "km", "kilometer", "kilometers" -> "km"
        "mi", "mile", "miles" -> "mi"
        "m", "meter", "meters" -> "m"
        "ft", "foot", "feet" -> "ft"
        "cm", "centimeter", "centimeters" -> "cm"
        "in", "inch", "inches" -> "in"
        "kg", "kilogram", "kilograms" -> "kg"
        "lb", "lbs", "pound", "pounds" -> "lb"
        "g", "gram", "grams" -> "g"
        "oz", "ounce", "ounces" -> "oz"
        "l", "liter", "liters", "litre", "litres" -> "l"
        "ml", "milliliter", "milliliters" -> "ml"
        "gal", "gallon", "gallons" -> "gal"
        "mb" -> "mb"
        "gb" -> "gb"
        "tb" -> "tb"
        else -> null
    }

    private fun convertUnits(v: Double, from: String, to: String): String? {
        // Temperature
        if (from in setOf("c", "f", "k") && to in setOf("c", "f", "k")) {
            val c = when (from) {
                "c" -> v
                "f" -> (v - 32.0) * 5.0 / 9.0
                else -> v - 273.15
            }
            val out = when (to) {
                "c" -> c
                "f" -> c * 9.0 / 5.0 + 32.0
                else -> c + 273.15
            }
            val suffix = when (to) {
                "c" -> "°C"
                "f" -> "°F"
                else -> " K"
            }
            return "${formatResult(out)}$suffix"
        }
        // Length -> meters
        val lengthToM = mapOf("m" to 1.0, "km" to 1000.0, "cm" to 0.01, "mi" to 1609.344, "ft" to 0.3048, "in" to 0.0254)
        if (from in lengthToM && to in lengthToM) {
            return "${formatResult(v * lengthToM[from]!! / lengthToM[to]!!)} $to"
        }
        // Mass -> grams
        val massToG = mapOf("g" to 1.0, "kg" to 1000.0, "lb" to 453.59237, "oz" to 28.3495231)
        if (from in massToG && to in massToG) {
            return "${formatResult(v * massToG[from]!! / massToG[to]!!)} $to"
        }
        // Volume -> milliliters
        val volToMl = mapOf("ml" to 1.0, "l" to 1000.0, "gal" to 3785.411784)
        if (from in volToMl && to in volToMl) {
            return "${formatResult(v * volToMl[from]!! / volToMl[to]!!)} $to"
        }
        // Data -> MB (binary 1024)
        val dataToMb = mapOf("mb" to 1.0, "gb" to 1024.0, "tb" to 1048576.0)
        if (from in dataToMb && to in dataToMb) {
            return "${formatResult(v * dataToMb[from]!! / dataToMb[to]!!)} ${to.uppercase(Locale.US)}"
        }
        return null
    }

    private fun formatResult(v: Double): String {
        val cleanV = if (kotlin.math.abs(v) < 1e-9) 0.0 else v
        val longVal = cleanV.toLong()
        return if (kotlin.math.abs(cleanV - longVal.toDouble()) < 1e-9 && kotlin.math.abs(cleanV) < 1e14) {
            longVal.toString()
        } else {
            val formatted = String.format(Locale.US, "%.4f", cleanV).trimEnd('0').trimEnd('.')
            if (formatted == "-0") "0" else formatted
        }
    }

    private class Parser(private val s: String) {
        var pos = 0

        fun parseExpression(): Double? {
            var x = parseTerm() ?: return null
            while (pos < s.length) {
                when (s[pos]) {
                    '+' -> { pos++; x += parseTerm() ?: return null }
                    '-' -> { pos++; x -= parseTerm() ?: return null }
                    else -> break
                }
            }
            return x
        }

        private fun parseTerm(): Double? {
            var x = parsePower() ?: return null
            while (pos < s.length) {
                when (s[pos]) {
                    '*' -> { pos++; x *= parsePower() ?: return null }
                    '/' -> {
                        pos++
                        val d = parsePower() ?: return null
                        if (d == 0.0) return null
                        x /= d
                    }
                    else -> break
                }
            }
            return x
        }

        private fun parsePower(): Double? {
            var x = parseFactor() ?: return null
            if (pos < s.length && s[pos] == '^') {
                pos++
                val exp = parsePower() ?: return null
                x = Math.pow(x, exp)
            }
            return x
        }

        private fun parseFactor(): Double? {
            if (pos >= s.length) return null
            if (s[pos] == '+') { pos++; return parseFactor() }
            if (s[pos] == '-') { pos++; return parseFactor()?.let { -it } }
            if (s[pos] == '(') {
                pos++
                val inner = parseExpression() ?: return null
                if (pos >= s.length || s[pos] != ')') return null
                pos++
                return inner
            }
            val start = pos
            var dotSeen = false
            while (pos < s.length && (s[pos].isDigit() || (!dotSeen && s[pos] == '.'))) {
                if (s[pos] == '.') dotSeen = true
                pos++
            }
            if (pos == start) return null
            return s.substring(start, pos).toDoubleOrNull()
        }
    }
}
