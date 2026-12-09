/*  Built-in weather for CMF Bridge, from Open-Meteo.

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.model.WeatherSpec
import nodomain.freeyourgadget.gadgetbridge.model.weather.Weather
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Fetches weather for the phone's location from Open-Meteo (no account or key) and hands it to the watch.
 *
 * Refreshes every hour, when the phone has moved more than [MOVE_METERS], and when the watch connects
 * with weather older than [STALE_ON_CONNECT_MS]. Location is rounded to two decimals (about 1 km)
 * before it leaves the phone. Only runs in the cmf flavor, which has network access.
 */
object CmfWeather {
    private val LOG = LoggerFactory.getLogger(CmfWeather::class.java)
    private const val PERIOD_MS = 60 * 60 * 1000L
    private const val STALE_ON_CONNECT_MS = 30 * 60 * 1000L
    private const val MOVE_METERS = 5000f

    private lateinit var app: Context
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var lastFetch = 0L
    @Volatile private var lastLocation: Location? = null
    @Volatile private var fetching = false

    private val periodic = object : Runnable {
        override fun run() {
            refresh("hourly")
            handler.postDelayed(this, PERIOD_MS)
        }
    }

    private val moved = LocationListener { loc ->
        val prev = lastLocation
        if (prev == null || prev.distanceTo(loc) > MOVE_METERS) {
            lastLocation = loc
            refresh("moved")
        }
    }

    @SuppressLint("MissingPermission")
    @JvmStatic
    @Synchronized
    fun start(context: Context) {
        if (::app.isInitialized || BuildConfig.FLAVOR != "cmf") return
        app = context.applicationContext
        handler.postDelayed(periodic, 15_000)
        try {
            // Passive: only hears fixes other apps already asked for, so it costs no extra battery.
            val lm = app.getSystemService(LocationManager::class.java)
            lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 15 * 60 * 1000L, MOVE_METERS, moved, Looper.getMainLooper())
        } catch (e: Exception) {
            LOG.warn("Passive location updates unavailable", e)
        }
    }

    /** Called when the watch connects. */
    @JvmStatic
    fun onWatchConnected() {
        if (!::app.isInitialized) return
        if (System.currentTimeMillis() - lastFetch > STALE_ON_CONNECT_MS) refresh("connected")
        else GBApplication.deviceService().onSendWeather()
    }

    @SuppressLint("MissingPermission")
    private fun bestLocation(): Location? {
        val lm = app.getSystemService(LocationManager::class.java)
        val fixes = try {
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }
        } catch (e: SecurityException) {
            emptyList()
        }
        fixes.maxByOrNull { it.time }?.let { return it }
        val prefs = GBApplication.getPrefs()
        val lat = prefs.getFloat("location_latitude", 0f)
        val lon = prefs.getFloat("location_longitude", 0f)
        if (lat == 0f && lon == 0f) return null
        return Location("preferences").apply { latitude = lat.toDouble(); longitude = lon.toDouble() }
    }

    @JvmStatic
    fun refresh(reason: String) {
        if (!::app.isInitialized || fetching) return
        fetching = true
        thread(name = "cmf-weather", isDaemon = true) {
            try {
                val loc = bestLocation() ?: run { LOG.info("Weather: no location yet"); return@thread }
                if (lastLocation == null) lastLocation = loc
                val lat = (loc.latitude * 100).roundToInt() / 100.0
                val lon = (loc.longitude * 100).roundToInt() / 100.0
                val spec = fetch(lat, lon)
                spec.location = placeName(lat, lon)
                Weather.setWeatherSpec(listOf(spec))
                lastFetch = System.currentTimeMillis()
                GBApplication.deviceService().onSendWeather()
                LOG.info("Weather updated ({}): {} C, code {}", reason, spec.currentTemp - 273, spec.currentConditionCode)
                android.util.Log.i("CMFBridge", "Weather updated ($reason): ${spec.currentTemp - 273} C, ${spec.location}")
            } catch (e: Exception) {
                LOG.warn("Weather update failed", e)
                android.util.Log.w("CMFBridge", "Weather update failed: $e")
            } finally {
                fetching = false
            }
        }
    }

    private fun placeName(lat: Double, lon: Double): String = try {
        @Suppress("DEPRECATION")
        Geocoder(app, Locale.getDefault()).getFromLocation(lat, lon, 1)?.firstOrNull()?.locality ?: ""
    } catch (e: Exception) {
        ""
    }

    private fun fetch(lat: Double, lon: Double): WeatherSpec {
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&timezone=auto&timeformat=unixtime" +
                "&forecast_days=7&wind_speed_unit=kmh" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m," +
                "wind_direction_10m,uv_index,precipitation_probability" +
                "&hourly=temperature_2m,weather_code,relative_humidity_2m,precipitation_probability,wind_speed_10m," +
                "wind_direction_10m,uv_index" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max," +
                "precipitation_probability_max,wind_speed_10m_max"
        )
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        val body = try { conn.inputStream.bufferedReader().readText() } finally { conn.disconnect() }
        val j = JSONObject(body)
        val cur = j.getJSONObject("current")
        val daily = j.getJSONObject("daily")
        val hourly = j.getJSONObject("hourly")
        fun k(c: Double) = (c + 273.15).roundToInt()

        val spec = WeatherSpec()
        spec.timestamp = (System.currentTimeMillis() / 1000).toInt()
        spec.latitude = lat.toFloat()
        spec.longitude = lon.toFloat()
        spec.isCurrentLocation = 1
        spec.currentTemp = k(cur.getDouble("temperature_2m"))
        spec.feelsLikeTemp = k(cur.optDouble("apparent_temperature", cur.getDouble("temperature_2m")))
        spec.currentHumidity = cur.optInt("relative_humidity_2m")
        spec.currentConditionCode = owmCode(cur.optInt("weather_code"))
        spec.currentCondition = describe(cur.optInt("weather_code"))
        spec.windSpeed = cur.optDouble("wind_speed_10m", 0.0).toFloat()
        spec.windDirection = cur.optInt("wind_direction_10m")
        spec.uvIndex = cur.optDouble("uv_index", 0.0).toFloat()
        spec.precipProbability = cur.optInt("precipitation_probability")

        val dCodes = daily.getJSONArray("weather_code")
        val dMax = daily.getJSONArray("temperature_2m_max")
        val dMin = daily.getJSONArray("temperature_2m_min")
        val dRise = daily.getJSONArray("sunrise")
        val dSet = daily.getJSONArray("sunset")
        val dUv = daily.optJSONArray("uv_index_max")
        val dRain = daily.optJSONArray("precipitation_probability_max")
        val dWind = daily.optJSONArray("wind_speed_10m_max")
        spec.todayMaxTemp = k(dMax.getDouble(0))
        spec.todayMinTemp = k(dMin.getDouble(0))
        spec.sunRise = dRise.getInt(0)
        spec.sunSet = dSet.getInt(0)
        for (i in 1 until dCodes.length()) {
            spec.forecasts.add(WeatherSpec.Daily().apply {
                conditionCode = owmCode(dCodes.getInt(i))
                maxTemp = k(dMax.getDouble(i))
                minTemp = k(dMin.getDouble(i))
                sunRise = dRise.getInt(i)
                sunSet = dSet.getInt(i)
                uvIndex = dUv?.optDouble(i, 0.0)?.toFloat() ?: 0f
                precipProbability = dRain?.optInt(i) ?: 0
                windSpeed = dWind?.optDouble(i, 0.0)?.toFloat() ?: 0f
            })
        }

        val hTime = hourly.getJSONArray("time")
        val now = System.currentTimeMillis() / 1000 - 3600
        for (i in 0 until hTime.length()) {
            val t = hTime.getLong(i)
            if (t < now) continue
            if (spec.hourly.size >= 24) break
            spec.hourly.add(WeatherSpec.Hourly().apply {
                timestamp = t.toInt()
                temp = k(hourly.getJSONArray("temperature_2m").getDouble(i))
                conditionCode = owmCode(hourly.getJSONArray("weather_code").getInt(i))
                humidity = hourly.getJSONArray("relative_humidity_2m").optInt(i)
                precipProbability = hourly.getJSONArray("precipitation_probability").optInt(i)
                windSpeed = hourly.getJSONArray("wind_speed_10m").optDouble(i, 0.0).toFloat()
                windDirection = hourly.getJSONArray("wind_direction_10m").optInt(i)
                uvIndex = hourly.getJSONArray("uv_index").optDouble(i, 0.0).toFloat()
            })
        }
        return spec
    }

    /** WMO weather code (Open-Meteo) to the OpenWeatherMap code Gadgetbridge uses. */
    private fun owmCode(wmo: Int): Int = when (wmo) {
        0 -> 800
        1 -> 801
        2 -> 802
        3 -> 804
        45, 48 -> 741
        51 -> 300
        53 -> 301
        55 -> 302
        56, 57, 66, 67 -> 511
        61 -> 500
        63 -> 501
        65 -> 502
        71, 77 -> 600
        73 -> 601
        75 -> 602
        80 -> 520
        81 -> 521
        82 -> 522
        85 -> 620
        86 -> 621
        95 -> 211
        96, 99 -> 202
        else -> 3200
    }

    private fun describe(wmo: Int): String = when (wmo) {
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 61..67 -> "Rain"
        in 71..77 -> "Snow"
        in 80..82 -> "Showers"
        85, 86 -> "Snow showers"
        else -> if (wmo >= 95) "Thunderstorm" else ""
    }
}
