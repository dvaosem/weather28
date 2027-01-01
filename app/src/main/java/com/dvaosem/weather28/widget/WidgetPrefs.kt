package com.dvaosem.weather28.widget

import android.content.Context
import android.content.SharedPreferences

object WidgetPrefs {

    private const val PREFS = "weather28_widget_prefs"

    fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getCity(ctx: Context, id: Int) = prefs(ctx).getString("city_$id", "Bratislava") ?: "Bratislava"
    fun getLat(ctx: Context, id: Int) = prefs(ctx).getFloat("lat_$id", 48.1486f).toDouble()
    fun getLon(ctx: Context, id: Int) = prefs(ctx).getFloat("lon_$id", 17.1077f).toDouble()
    fun getUnit(ctx: Context, id: Int) = prefs(ctx).getString("unit_$id", "C") ?: "C"
    fun getStyle(ctx: Context, id: Int) = prefs(ctx).getString("style_$id", "dark") ?: "dark"
    fun getSize(ctx: Context, id: Int) = prefs(ctx).getString("size_$id", "M") ?: "M"
    fun getInterval(ctx: Context, id: Int) = prefs(ctx).getInt("interval_$id", 30)
    fun getUseGps(ctx: Context, id: Int) = prefs(ctx).getBoolean("gps_$id", false)
    fun getCache(ctx: Context, id: Int) = prefs(ctx).getString("cache_$id", null)

    fun save(ctx: Context, id: Int, city: String, lat: Double, lon: Double, unit: String, style: String) {
        prefs(ctx).edit().apply {
            putString("city_$id", city)
            putFloat("lat_$id", lat.toFloat())
            putFloat("lon_$id", lon.toFloat())
            putString("unit_$id", unit)
            putString("style_$id", style)
            apply()
        }
    }

    fun saveSize(ctx: Context, id: Int, size: String) = prefs(ctx).edit().putString("size_$id", size).apply()
    fun saveInterval(ctx: Context, id: Int, minutes: Int) = prefs(ctx).edit().putInt("interval_$id", minutes).apply()
    fun saveUseGps(ctx: Context, id: Int, v: Boolean) = prefs(ctx).edit().putBoolean("gps_$id", v).apply()
    fun getOpacity(ctx: Context, id: Int) = prefs(ctx).getInt("opacity_$id", 80)
    fun saveOpacity(ctx: Context, id: Int, v: Int) = prefs(ctx).edit().putInt("opacity_$id", v).apply()

    // intenzita liquid glass efektu (len pre "transparent" štýl)
    fun getGlass(ctx: Context, id: Int) = prefs(ctx).getInt("glass_$id", 20)
    fun saveGlass(ctx: Context, id: Int, v: Int) = prefs(ctx).edit().putInt("glass_$id", v).apply()

    // rain text line under the days: on/off + font (default | inter | bebas | condensed | serif | mono)
    fun getShowText(ctx: Context, id: Int) = prefs(ctx).getBoolean("showtext_$id", true)
    fun saveShowText(ctx: Context, id: Int, v: Boolean) = prefs(ctx).edit().putBoolean("showtext_$id", v).apply()
    fun getTextFont(ctx: Context, id: Int) = prefs(ctx).getString("textfont_$id", "default") ?: "default"
    fun saveTextFont(ctx: Context, id: Int, v: String) = prefs(ctx).edit().putString("textfont_$id", v).apply()

    fun getMode(ctx: Context, id: Int) = prefs(ctx).getString("mode_$id", "duo") ?: "duo"
    fun saveMode(ctx: Context, id: Int, mode: String) = prefs(ctx).edit().putString("mode_$id", mode).apply()

    // data source chosen in the app (shared by all widgets): openmeteo | metno | ecmwf | best
    fun getSource(ctx: Context) = prefs(ctx).getString("app_source", "openmeteo") ?: "openmeteo"
    fun getSourceOrder(ctx: Context): List<Int> =
        (prefs(ctx).getString("app_source_order", "0,1,2") ?: "0,1,2").split(",").mapNotNull { it.trim().toIntOrNull() }
            .ifEmpty { listOf(0, 1, 2) }
    /** @return true when the stored value changed */
    fun saveSource(ctx: Context, src: String, order: String): Boolean {
        val changed = getSource(ctx) != src
        prefs(ctx).edit().putString("app_source", src).putString("app_source_order", order).apply()
        return changed
    }

    // app language chosen in the app (SK/EN): widget texts, widget settings, notifications
    fun getLang(ctx: Context) = prefs(ctx).getString("app_lang", "sk") ?: "sk"
    fun isEn(ctx: Context) = getLang(ctx) == "en"
    /** @return true when the stored value changed */
    fun saveLang(ctx: Context, lang: String): Boolean {
        val l = if (lang == "en") "en" else "sk"
        val changed = getLang(ctx) != l
        prefs(ctx).edit().putString("app_lang", l).apply()
        return changed
    }
    // measured values from the Viničné station; on until the app says otherwise, so widgets made before the switch existed do not change
    fun useStation(ctx: Context) = prefs(ctx).getBoolean("app_station", true)
    /** @return true when the stored value changed */
    fun saveStation(ctx: Context, v: Boolean): Boolean {
        val changed = useStation(ctx) != v
        prefs(ctx).edit().putBoolean("app_station", v).apply()
        return changed
    }
    // 12 h / 24 h clock chosen in the app: widget rain note, notifications
    fun is12h(ctx: Context) = prefs(ctx).getBoolean("app_clock12", false)
    /** @return true when the stored value changed */
    fun saveClock12(ctx: Context, v: Boolean): Boolean {
        val changed = is12h(ctx) != v
        prefs(ctx).edit().putBoolean("app_clock12", v).apply()
        return changed
    }
    /** "15:05" or "3:05 PM" */
    fun clockFormat(h12: Boolean) =
        if (h12) java.text.SimpleDateFormat("h:mm a", java.util.Locale.US)
        else java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
    /** Context whose resources use the app language instead of the phone language. */
    fun localized(ctx: Context): Context {
        val cfg = android.content.res.Configuration(ctx.resources.configuration)
        cfg.setLocale(java.util.Locale(getLang(ctx)))
        return ctx.createConfigurationContext(cfg)
    }

    fun saveCache(ctx: Context, id: Int, data: String) = prefs(ctx).edit().putString("cache_$id", data).apply()

    fun remove(ctx: Context, id: Int) {
        prefs(ctx).edit().apply {
            remove("city_$id"); remove("lat_$id"); remove("lon_$id")
            remove("unit_$id"); remove("style_$id"); remove("size_$id")
            remove("interval_$id"); remove("gps_$id"); remove("cache_$id")
            remove("showtext_$id"); remove("textfont_$id")
            apply()
        }
    }
}
