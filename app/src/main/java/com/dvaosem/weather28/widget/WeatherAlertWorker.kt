package com.dvaosem.weather28.widget

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.dvaosem.weather28.R
import com.dvaosem.weather28.ui.MainActivity
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class WeatherAlertWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    companion object { const val GUST_ALERT = 55.0 }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    override fun doWork(): Result {
        val ctx = applicationContext
        // use the first widget's location, or default Bratislava
        val manager = android.appwidget.AppWidgetManager.getInstance(ctx)
        val ids = manager.getAppWidgetIds(
            android.content.ComponentName(ctx, WeatherWidget::class.java)
        )
        val id = if (ids.isNotEmpty()) ids[0] else 0
        val lat = AlertPrefs.getLat(ctx)
        val lon = AlertPrefs.getLon(ctx)
        val city = AlertPrefs.getCity(ctx)

        val type = inputData.getString("type") ?: "morning"

        try {
            if (type == "morning") {
                if (!AlertPrefs.morningEnabled(ctx)) return Result.success()
                doMorning(ctx, lat, lon, city)
            } else if (type == "smart") {
                val force = inputData.getBoolean("force", false) // "send test" button in settings
                if (!force && !AlertPrefs.smartEnabled(ctx)) return Result.success()
                doSmart(ctx, lat, lon, city, force)
            } else {
                if (!AlertPrefs.stormEnabled(ctx)) return Result.success()
                doStormCheck(ctx, lat, lon, city)
            }
        } catch (e: Exception) {
            android.util.Log.w("WeatherAlert", "$type: try ${runAttemptCount + 1} failed, will retry", e)
            return Result.retry()
        }
        return Result.success()
    }

    private fun doMorning(ctx: Context, lat: Double, lon: Double, city: String) {
        val url = "https://api.open-meteo.com/v1/forecast?" +
                "latitude=$lat&longitude=$lon" +
                "&daily=temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max,precipitation_sum" +
                "&hourly=weather_code,precipitation,precipitation_probability" +
                "&timezone=auto&forecast_days=1"
        val body = client.newCall(Request.Builder().url(url).build()).execute().body?.string() ?: return
        val root = JSONObject(body)
        val daily = root.getJSONObject("daily")
        val max = Math.floor(daily.getJSONArray("temperature_2m_max").getDouble(0) + 0.5).toInt()
        val min = Math.floor(daily.getJSONArray("temperature_2m_min").getDouble(0) + 0.5).toInt()
        val en = WidgetPrefs.isEn(ctx)
        val wet = { c: Int -> c in 51..67 || c in 80..82 || c in 95..99 }

        // Only what is still ahead today (from the current local hour) – rain that already fell at night must not trigger "rain today".
        val hr = root.optJSONObject("hourly")
        val times = hr?.optJSONArray("time")
        val hCode = hr?.optJSONArray("weather_code")
        val hPrec = hr?.optJSONArray("precipitation")
        val hProb = hr?.optJSONArray("precipitation_probability")
        val off = root.optLong("utc_offset_seconds", 0L)
        val nowKey = java.time.Instant.ofEpochMilli(System.currentTimeMillis()).plusSeconds(off)
            .atZone(java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH"))
        var sum = 0.0; var prob0 = 0; var code = -1; var cnt = 0
        if (times != null) for (i in 0 until times.length()) {
            val t = times.optString(i)
            if (t.length < 13 || t.substring(0, 13) < nowKey || t.substring(0, 10) != nowKey.substring(0, 10)) continue
            cnt++
            sum += hPrec?.optDouble(i, 0.0) ?: 0.0
            prob0 = maxOf(prob0, hProb?.optInt(i, 0) ?: 0)
            code = maxOf(code, hCode?.optInt(i, 0) ?: 0)
        }
        if (cnt == 0) { // fallback: whole-day values
            code = daily.getJSONArray("weather_code").getInt(0)
            prob0 = daily.getJSONArray("precipitation_probability_max").optInt(0, 0)
            sum = daily.optJSONArray("precipitation_sum")?.optDouble(0, 0.0) ?: 0.0
        }
        if (sum < 0.05 && wet(code)) {
            val dry = (0 until (times?.length() ?: 0)).filter { (times!!.optString(it)).startsWith(nowKey.substring(0, 10)) }
                .mapNotNull { hCode?.optInt(it, -1) }.filter { it >= 0 && !wet(it) }
            code = dry.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 3
        }
        val rain = if (sum > 0.0 && prob0 < 1) 1 else prob0
        val desc = codeDesc(code, en)
        val icon = codeIcon(code)

        val title = "$icon $city · ${if (en) "today" else "dnes"} $max° / $min°"
        val rainText = when {
            sum < 0.05 -> if (en) "no rain" else "bez dažďa"
            sum < 0.1 -> (if (en) "rain " else "zrážky ") + "$rain% · <0.1 mm"
            else -> (if (en) "rain " else "zrážky ") + "$rain% · " + "%.1f mm".format(java.util.Locale.US, sum)
        }
        val text = "$desc · $rainText"
        notify(ctx, 1001, title, text, "morning")
    }

    // ------------------------------------------------------------------
    // Smart forecast: looks at tomorrow and the day after (and today as the baseline) and
    // sends ONE notification only when something notable is coming.
    // ------------------------------------------------------------------
    data class Day(val max: Double, val min: Double, val rainMm: Double, val rainProb: Int, val gust: Double)
    data class Signal(val kind: Int, val key: String, val icon: String, val text: String)

    private fun doSmart(ctx: Context, lat: Double, lon: Double, city: String, force: Boolean = false) {
        val url = "https://api.open-meteo.com/v1/forecast?" +
                "latitude=$lat&longitude=$lon" +
                "&daily=temperature_2m_max,temperature_2m_min,precipitation_sum,precipitation_probability_max,wind_gusts_10m_max" +
                "&timezone=auto&forecast_days=3"
        val body = get(url) ?: throw Exception("forecast unavailable")
        val d = JSONObject(body).getJSONObject("daily")
        val days = (0 until 3).map { i ->
            Day(d.getJSONArray("temperature_2m_max").optDouble(i, 0.0), d.getJSONArray("temperature_2m_min").optDouble(i, 0.0),
                d.getJSONArray("precipitation_sum").optDouble(i, 0.0), d.getJSONArray("precipitation_probability_max").optInt(i, 0),
                d.getJSONArray("wind_gusts_10m_max").optDouble(i, 0.0))
        }
        val en = WidgetPrefs.isEn(ctx)
        val signals = smartSignals(days, AlertPrefs.smartMask(ctx), en)
        val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
        val fresh = if (force) signals else signals.filter { !AlertPrefs.wasAlerted(ctx, "sm-$today-${it.key}") }
        if (fresh.isEmpty()) {
            if (force) notify(ctx, 1003, if (en) "✅ Smart forecast works" else "✅ Chytrá predpoveď funguje",
                if (en) "Nothing notable in the next 2 days for $city – you'll only get a message when something changes." else "V najbližších 2 dňoch pre $city nič výrazné – ozve sa len pri zmene.", "smart")
            return
        }
        if (!force) fresh.forEach { AlertPrefs.markAlerted(ctx, "sm-$today-${it.key}") }

        val first = fresh[0]
        val body2 = if (fresh.size == 1) (if (en) "See the full forecast for $city" else "Pozrite si úplnú predpoveď pre $city")
                    else fresh.drop(1).joinToString("\n") { "${it.icon} ${it.text}" } // first signal is already the title
        notify(ctx, 1003, "${first.icon} ${first.text}", body2, "smart")
    }

    /** Pure logic (also unit-testable): days[0] = today, [1] = tomorrow, [2] = day after tomorrow. */
    fun smartSignals(days: List<Day>, mask: Int, en: Boolean): List<Signal> {
        val out = ArrayList<Signal>()
        fun r(v: Double) = Math.floor(v + 0.5).toInt()
        fun dayName(i: Int) = if (i == 1) (if (en) "tomorrow" else "zajtra") else (if (en) "the day after tomorrow" else "pozajtra")
        val (t0, t1, t2) = Triple(days[0], days[1], days[2])

        if (mask and AlertPrefs.SM_FROST != 0) {
            val i = if (t1.min <= 0.0) 1 else if (t2.min <= 0.0) 2 else 0
            if (i > 0) {
                val m = r(days[i].min)
                out += Signal(AlertPrefs.SM_FROST, "frost", "❄️",
                    if (en) "Frost ${dayName(i)}: $m°" else "Mráz ${if (i == 1) "zajtra ráno" else "pozajtra ráno"}: $m°")
            }
        }
        if (mask and AlertPrefs.SM_HEAT != 0) {
            val i = if (t1.max >= 30.0) 1 else if (t2.max >= 30.0) 2 else 0
            if (i > 0) out += Signal(AlertPrefs.SM_HEAT, "heat", "☀️",
                if (en) "Heat ${dayName(i)}: ${r(days[i].max)}°" else "Horúčava ${dayName(i)}: ${r(days[i].max)}°")
        }
        if (mask and AlertPrefs.SM_WIND != 0) {
            val i = if (t1.gust >= 60.0) 1 else if (t2.gust >= 60.0) 2 else 0
            if (i > 0) out += Signal(AlertPrefs.SM_WIND, "wind", "💨",
                if (en) "Strong wind ${dayName(i)}: gusts up to ${r(days[i].gust)} km/h" else "Silný vietor ${dayName(i)}: nárazy do ${r(days[i].gust)} km/h")
        }
        if (mask and AlertPrefs.SM_RAIN != 0 && (t1.rainMm >= 1.0 || t1.rainProb >= 60)) {
            val mm = if (t1.rainMm >= 0.1) "%.1f mm".format(java.util.Locale.US, t1.rainMm) else ""
            val parts = listOf(mm, (if (en) "chance " else "šanca ") + "${t1.rainProb}%").filter { it.isNotEmpty() }
            out += Signal(AlertPrefs.SM_RAIN, "rain", "🌧️", (if (en) "Rain tomorrow: " else "Zajtra bude pršať: ") + parts.joinToString(" · "))
        }
        if (mask and AlertPrefs.SM_TEMP != 0) {
            val up = maxOf(t1.max, t2.max) - t0.max
            val down = t0.max - minOf(t1.max, t2.max)
            if (up >= 4.0 && up >= down) out += Signal(AlertPrefs.SM_TEMP, "warm", "🌡️",
                if (en) "Warming in the next 2 days: up to ${r(maxOf(t1.max, t2.max))}° (today ${r(t0.max)}°)"
                else "V nasledujúcich 2 dňoch sa očakáva oteplenie: až ${r(maxOf(t1.max, t2.max))}° (dnes ${r(t0.max)}°)")
            else if (down >= 4.0) out += Signal(AlertPrefs.SM_TEMP, "cool", "🥶",
                if (en) "Cooling in the next 2 days: down to ${r(minOf(t1.max, t2.max))}° (today ${r(t0.max)}°)"
                else "V nasledujúcich 2 dňoch sa očakáva ochladenie: len ${r(minOf(t1.max, t2.max))}° (dnes ${r(t0.max)}°)")
        }
        return out
    }

    // ------------------------------------------------------------------
    // Storm check = (1) official SHMÚ warnings for the user's district via MeteoAlarm
    //             + (2) forecast signals for the next 6 h (thunder, heavy rain, gusts, snow).
    // Models often show a storm only as showers + strong gusts (e.g. 8.10.: code 80,
    // gusts 59 km/h, no thunder code), so gusts and lightning potential count too.
    // ------------------------------------------------------------------
    private fun doStormCheck(ctx: Context, lat: Double, lon: Double, city: String) {
        try { checkOfficialWarnings(ctx, lat, lon, city) } catch (e: Exception) {}
        checkForecast(ctx, lat, lon, city)
    }

    private fun get(url: String): String? = try {
        client.newCall(Request.Builder().url(url).header("User-Agent", "Weather28/1.0 (+https://dvaosem.com)").build())
            .execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
    } catch (e: Exception) { null }

    private fun checkForecast(ctx: Context, lat: Double, lon: Double, city: String) {
        val url = "https://api.open-meteo.com/v1/forecast?" +
                "latitude=$lat&longitude=$lon" +
                "&hourly=weather_code,precipitation,wind_gusts_10m,cape,lightning_potential" +
                "&timezone=auto&forecast_days=2"
        val body = get(url) ?: throw Exception("forecast unavailable")
        val h = JSONObject(body).getJSONObject("hourly")
        val times = h.getJSONArray("time")
        val codes = h.getJSONArray("weather_code")
        val precip = h.optJSONArray("precipitation")
        val gusts = h.optJSONArray("wind_gusts_10m")
        val cape = h.optJSONArray("cape")
        val lpi = h.optJSONArray("lightning_potential")

        // index of the current hour (Open-Meteo hours start at 00:00, not now)
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US)
        val now = System.currentTimeMillis()
        var start = 0
        for (i in 0 until times.length()) {
            val t = try { sdf.parse(times.getString(i))?.time ?: continue } catch (e: Exception) { continue }
            if (t >= now - 30 * 60 * 1000) { start = i; break }
        }
        val end = minOf(start + 6, codes.length())

        data class Hit(val kind: String, val hour: Int, val detail: String)
        val hits = LinkedHashMap<String, Hit>()
        for (i in start until end) {
            val c = codes.optInt(i, 0)
            val p = precip?.optDouble(i, 0.0) ?: 0.0
            val g = gusts?.optDouble(i, 0.0) ?: 0.0
            val cp = cape?.optDouble(i, 0.0) ?: 0.0
            val lp = lpi?.optDouble(i, 0.0) ?: 0.0
            val rel = i - start
            if ((c in 95..99 || lp >= 1.0 || (cp >= 800 && p >= 1.0)) && "storm" !in hits)
                hits["storm"] = Hit("storm", rel, if (g >= 40) gustTxt(ctx, g) else "")
            if ((c in listOf(65, 67, 81, 82) || p >= 4.0) && "rain" !in hits)
                hits["rain"] = Hit("rain", rel, if (p >= 1) "${"%.0f".format(p)} mm/h" else "")
            if (g >= GUST_ALERT && "wind" !in hits) {
                // report the strongest gust in the window
                var mx = g; for (j in i until end) mx = maxOf(mx, gusts?.optDouble(j, 0.0) ?: 0.0)
                hits["wind"] = Hit("wind", rel, gustTxt(ctx, mx))
            }
            if ((c == 75 || c == 86) && "snow" !in hits) hits["snow"] = Hit("snow", rel, "")
        }
        if (hits.isEmpty()) return

        // one alert per day per type; storm wins, others are listed in the same notification
        val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
        val fresh = hits.values.filter { !AlertPrefs.wasAlerted(ctx, "$today-${it.kind}") }
        if (fresh.isEmpty()) return
        fresh.forEach { AlertPrefs.markAlerted(ctx, "$today-${it.kind}") }

        val main = fresh.minByOrNull { listOf("storm", "wind", "rain", "snow").indexOf(it.kind) }!!
        val en = WidgetPrefs.isEn(ctx)
        val (icon, what) = label(main.kind, en)
        fun whenTxt(hh: Int) = if (en) (if (hh == 0) "now" else "in ~$hh h") else (if (hh == 0) "teraz" else "o ~$hh h")
        val lines = fresh.map { val (_, w) = label(it.kind, en); listOf(w, whenTxt(it.hour), it.detail).filter { s -> s.isNotEmpty() }.joinToString(" · ") }
        notify(ctx, 1002, "$icon $what ${whenTxt(main.hour)} · $city", lines.joinToString("\n"), "storm")
    }

    private fun gustTxt(ctx: Context, g: Double) =
        (if (WidgetPrefs.isEn(ctx)) "gusts up to " else "nárazy do ") + "${g.roundToInt()} km/h"

    private fun label(kind: String, en: Boolean) = when (kind) {
        "rain" -> "🌧️" to (if (en) "Heavy rain" else "Silný dážď")
        "snow" -> "❄️" to (if (en) "Heavy snow" else "Husté sneženie")
        "wind" -> "💨" to (if (en) "Strong wind" else "Silný vietor")
        else   -> "⛈️" to (if (en) "Thunderstorm" else "Búrka")
    }

    /** Official SHMÚ warnings (MeteoAlarm feed) for the district of the alert location. */
    private fun checkOfficialWarnings(ctx: Context, lat: Double, lon: Double, city: String) {
        val district = districtFor(ctx, lat, lon) ?: return
        val body = get("https://feeds.meteoalarm.org/api/v1/warnings/feeds-slovakia") ?: return
        val warnings = JSONObject(body).optJSONArray("warnings") ?: return
        val now = System.currentTimeMillis()
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.US)
        for (i in 0 until warnings.length()) {
            val alert = warnings.getJSONObject(i).optJSONObject("alert") ?: continue
            val id = alert.optString("identifier")
            val infos = alert.optJSONArray("info") ?: continue
            var info: JSONObject? = null
            val want = if (WidgetPrefs.isEn(ctx)) "en" else "sk"
            for (k in 0 until infos.length()) if (infos.getJSONObject(k).optString("language").startsWith(want)) info = infos.getJSONObject(k)
            info = info ?: infos.optJSONObject(0) ?: continue
            val areas = info.optJSONArray("area") ?: continue
            var match = false
            for (a in 0 until areas.length()) if (areas.getJSONObject(a).optString("areaDesc").equals(district, true)) match = true
            if (!match) continue
            val expires = try { iso.parse(info.optString("expires"))?.time ?: 0L } catch (e: Exception) { 0L }
            val onset = try { iso.parse(info.optString("onset"))?.time ?: now } catch (e: Exception) { now }
            if (expires in 1..now || onset > now + 12 * 3600_000L) continue
            if (AlertPrefs.wasAlerted(ctx, "ma-$id")) continue
            AlertPrefs.markAlerted(ctx, "ma-$id")

            val level = info.optJSONArray("parameter")?.let { ps ->
                (0 until ps.length()).map { ps.getJSONObject(it) }.firstOrNull { it.optString("valueName") == "awareness_level" }
                    ?.optString("value")?.substringAfter(";")?.substringBefore(";")?.trim()
            } ?: ""
            val badge = when (level) { "red" -> "🔴"; "orange" -> "🟠"; else -> "🟡" }
            val title = "$badge ${info.optString("event")} · $city"
            val text = info.optString("headline") + "\n" +
                    validity(onset, expires, now, WidgetPrefs.isEn(ctx), WidgetPrefs.is12h(ctx)) + " · SHMÚ"
            notify(ctx, 1100 + (id.hashCode() and 0xff), title, text, "storm")
        }
    }

    /** "Valid 27 Dec 11:50 – 28 Dec 10:00"; the dates are left out only when it all happens today. */
    private fun validity(from: Long, to: Long, now: Long, en: Boolean, h12: Boolean): String {
        val loc = if (en) java.util.Locale.ENGLISH else java.util.Locale("sk")
        val hm = WidgetPrefs.clockFormat(h12)
        val day = java.text.SimpleDateFormat(if (en) "d MMM" else "d.M.", loc)
        val today = day.format(java.util.Date(now))
        val d1 = day.format(java.util.Date(from))
        val word = if (en) "Valid" else "Platí"
        if (to <= 0L) return "$word ${if (en) "from" else "od"} $d1 ${hm.format(java.util.Date(from))}"
        val d2 = day.format(java.util.Date(to))
        val t1 = hm.format(java.util.Date(from))
        val t2 = hm.format(java.util.Date(to))
        return when {
            d1 != d2 -> "$word $d1 $t1 – $d2 $t2"
            d1 != today -> "$word $d1 $t1 – $t2"
            else -> "$word $t1 – $t2"
        }
    }

    /** "Pezinok" for a point in okres Pezinok — reverse geocoded once per location and cached. */
    private fun districtFor(ctx: Context, lat: Double, lon: Double): String? {
        val key = "%.2f,%.2f".format(java.util.Locale.US, lat, lon)
        AlertPrefs.cachedDistrict(ctx, key)?.let { return it }
        val body = get("https://nominatim.openstreetmap.org/reverse?lat=$lat&lon=$lon&format=json&zoom=10&accept-language=sk") ?: return null
        val d = JSONObject(body).optJSONObject("address")?.optString("district")?.removePrefix("okres ")?.trim()
        if (d.isNullOrEmpty()) return null
        AlertPrefs.cacheDistrict(ctx, key, d)
        return d
    }

    private fun notify(ctx: Context, nid: Int, title: String, text: String, channel: String) {
        val chId = when (channel) { "storm" -> "w28_storm"; "smart" -> "w28_smart"; else -> "w28_morning" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val en = WidgetPrefs.isEn(ctx)
            val name = when (channel) {
                "storm" -> if (en) "Weather alerts" else "Výstrahy počasia"
                "smart" -> if (en) "Smart forecast" else "Chytrá predpoveď"
                else -> if (en) "Morning summary" else "Ranný súhrn"
            }
            val imp = if (channel == "storm") NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT
            nm.createNotificationChannel(NotificationChannel(chId, name, imp))
        }
        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(ctx, nid, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val notif = NotificationCompat.Builder(ctx, chId)
            .setSmallIcon(R.mipmap.ic_launcher_new)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(if (channel == "storm") NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(nid, notif) } catch (e: SecurityException) {}
    }

    private fun codeDesc(c: Int, en: Boolean): String = if (en) when (c) {
        0 -> "Clear"; 1, 2 -> "Partly cloudy"; 3 -> "Overcast"
        45, 48 -> "Fog"; in 51..57 -> "Drizzle"; in 61..67 -> "Rain"
        in 71..77 -> "Snow"; in 80..82 -> "Showers"; in 95..99 -> "Thunderstorm"
        else -> "Weather"
    } else when (c) {
        0 -> "Jasno"; 1, 2 -> "Polojasno"; 3 -> "Zamračené"
        45, 48 -> "Hmla"; in 51..57 -> "Mrholenie"; in 61..67 -> "Dážď"
        in 71..77 -> "Sneženie"; in 80..82 -> "Prehánky"; in 95..99 -> "Búrka"
        else -> "Počasie"
    }
    private fun codeIcon(c: Int): String = when (c) {
        0 -> "☀️"; 1, 2 -> "🌤️"; 3 -> "☁️"; 45, 48 -> "🌫️"
        in 51..67 -> "🌧️"; in 71..77 -> "❄️"; in 80..82 -> "🌦️"
        in 95..99 -> "⛈️"; else -> "🌡️"
    }
}
