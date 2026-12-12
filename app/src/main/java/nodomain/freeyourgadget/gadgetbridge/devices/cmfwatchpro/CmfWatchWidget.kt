/*  Home-screen widget for CMF Bridge.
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
package nodomain.freeyourgadget.gadgetbridge.devices.cmfwatchpro

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.StringRes
import androidx.core.graphics.createBitmap
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ActivityChartsActivity
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState
import nodomain.freeyourgadget.gadgetbridge.model.DailyTotals
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes
import nodomain.freeyourgadget.gadgetbridge.util.FormatUtils
import org.slf4j.LoggerFactory
import java.text.NumberFormat
import java.util.Calendar
import java.util.Date
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * The watch at a glance: battery, steps, heart rate, sleep, blood oxygen and stress, in four sizes.
 * Colours come from resources, so they follow the wallpaper and the dark theme without an update.
 */
class CmfWatchWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val result = goAsync()
        draw(context.applicationContext, ids) { result.finish() }
        fetchIfStale()
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        onUpdate(context, manager, intArrayOf(id))

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_SYNC -> sync()
            ACTION_FIND -> find()
            else -> super.onReceive(context, intent)
        }
    }

    /** What the widget shows. A null number was never measured, or not recently. */
    internal class Stats(
        val name: String, val status: String, val battery: Int?, val charging: Boolean,
        val steps: Long, val goal: Int, val meters: Double,
        val heart: Int?, val heartAt: Long, val heartLine: List<Float?>,
        val sleep: Long, val stages: List<Long>,
        val oxygen: Int?, val oxygenAt: Long, val stress: Int?, val stressLevel: String,
    )

    companion object {
        private val LOG = LoggerFactory.getLogger(CmfWatchWidget::class.java)
        private const val ACTION_SYNC = "nodomain.freeyourgadget.gadgetbridge.CMF_WIDGET_SYNC"
        private const val ACTION_FIND = "nodomain.freeyourgadget.gadgetbridge.CMF_WIDGET_FIND"
        private const val DELAY_MS = 2_000L
        private const val STALE_MS = 25 * 60_000L
        private const val HALF_HOURS = 48
        private const val DAY_MS = 86_400_000L

        private val worker = Executors.newSingleThreadExecutor()
        private val main by lazy { Handler(Looper.getMainLooper()) }
        private var registered = false
        private var fetchedAt = 0L

        /** Redraws the widgets when the watch's data or state changes. */
        fun register(app: Context) {
            if (registered) return
            registered = true
            val redraw = Runnable { draw(app, ids(app)) }
            LocalBroadcastManager.getInstance(app).registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    // A sync announces many changes; the first and the last matter.
                    if (!main.hasCallbacks(redraw)) main.postDelayed(redraw, DELAY_MS)
                }
            }, IntentFilter().apply {
                addAction(GBApplication.ACTION_NEW_DATA)
                addAction(GBDevice.ACTION_DEVICE_CHANGED)
            })
        }

        private fun ids(context: Context): IntArray =
            AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, CmfWatchWidget::class.java)) ?: IntArray(0)

        private fun watch(): GBDevice? = GBApplication.app().deviceManager.devices
            .filter { it.deviceCoordinator is CmfWatchProCoordinator }.maxByOrNull { it.isInitialized }

        private fun sync() {
            val watch = watch() ?: return
            if (watch.isInitialized) {
                fetchedAt = System.currentTimeMillis()
                GBApplication.deviceService(watch).onFetchRecordedData(RecordedDataTypes.TYPE_SYNC)
            } else {
                GBApplication.deviceService(watch).connect()
            }
        }

        private fun fetchIfStale() {
            val watch = watch() ?: return
            if (watch.isInitialized && !watch.isBusy && System.currentTimeMillis() - fetchedAt > STALE_MS) sync()
        }

        private fun find() {
            val watch = watch() ?: return
            if (!watch.isInitialized) return
            GBApplication.deviceService(watch).onFindDevice(true)
        }

        private fun draw(context: Context, ids: IntArray, done: () -> Unit = {}) {
            if (ids.isEmpty()) return done()
            worker.execute {
                try {
                    val watch = watch()
                    val stats = watch?.let { load(context, it) }
                    val manager = AppWidgetManager.getInstance(context)
                    for (id in ids) manager.updateAppWidget(id, views(context, manager.getAppWidgetOptions(id), watch, stats))
                } catch (e: Exception) {
                    LOG.error("Could not draw the watch widget", e)
                } finally {
                    done()
                }
            }
        }

        // ---- numbers -----------------------------------------------------------------------

        private fun load(context: Context, watch: GBDevice): Stats = GBApplication.acquireDB().use { db ->
            val session = db.daoSession
            val coordinator = watch.deviceCoordinator
            val now = System.currentTimeMillis()
            val midnight = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val totals = DailyTotals.getDailyTotalsForDevice(watch, Calendar.getInstance(), db)

            val beats = (coordinator.getSampleProvider(watch, session)
                ?.getAllActivitySamples(((now - DAY_MS) / 1000).toInt(), (now / 1000).toInt()).orEmpty())
                .filter { it.heartRate in 30..250 }
            val line = Array(HALF_HOURS) { mutableListOf<Int>() }
            for (b in beats) {
                val slot = ((b.timestamp * 1000L - midnight) / (DAY_MS / HALF_HOURS)).toInt()
                if (b.timestamp * 1000L >= midnight && slot < HALF_HOURS) line[slot].add(b.heartRate)
            }
            val oxygen = coordinator.getSpo2SampleProvider(watch, session)?.latestSample?.takeIf { now - it.timestamp < DAY_MS && it.spo2 > 0 }
            val stress = coordinator.getStressSampleProvider(watch, session)?.latestSample?.takeIf { now - it.timestamp < DAY_MS && it.stress > 0 }
            val user = ActivityUser()
            val level = watch.getBatteryLevel(0)
            Stats(
                name = watch.aliasOrName,
                status = watch.getStateString(context),
                battery = level.takeIf { it in 0..100 },
                charging = watch.getBatteryState(0) == BatteryState.BATTERY_CHARGING,
                steps = totals.steps,
                goal = user.stepsGoal,
                // Centimetres; the step length stands in when the watch sent no distance.
                meters = (if (totals.distance > 0) totals.distance else totals.steps * user.stepLengthCm) / 100.0,
                heart = beats.lastOrNull()?.heartRate,
                heartAt = (beats.lastOrNull()?.timestamp ?: 0) * 1000L,
                heartLine = line.map { if (it.isEmpty()) null else it.average().toFloat() },
                sleep = totals.sleep,
                stages = totals.sleepStages.toList(),
                oxygen = oxygen?.spo2,
                oxygenAt = oxygen?.timestamp ?: 0,
                stress = stress?.stress,
                stressLevel = stress?.let { context.getString(stressLevel(it.stress, coordinator.stressRanges)) }.orEmpty(),
            )
        }

        @StringRes
        internal fun stressLevel(value: Int, ranges: IntArray): Int =
            intArrayOf(R.string.stress_relaxed, R.string.stress_mild, R.string.stress_moderate, R.string.stress_high)[max(0, ranges.indexOfLast { value >= it })]

        // ---- drawing -----------------------------------------------------------------------

        private fun views(context: Context, options: Bundle, watch: GBDevice?, s: Stats?): RemoteViews {
            if (watch == null || s == null) {
                return RemoteViews(context.packageName, R.layout.cmf_widget_empty).apply {
                    setOnClickPendingIntent(android.R.id.background, activity(context, 0, Intent(context, ControlCenterv2::class.java)))
                }
            }
            val small by lazy { small(context, watch, s) }
            val wide by lazy { wide(context, watch, s) }
            val strip by lazy { strip(context, watch, s) }
            val large by lazy { large(context, watch, s) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                return RemoteViews(mapOf(SizeF(110f, 110f) to small, SizeF(220f, 50f) to strip, SizeF(240f, 125f) to wide, SizeF(220f, 225f) to large))
            }
            val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            return if (w < 220) small else if (h < 125) strip else if (h < 225) wide else large
        }

        private fun small(context: Context, watch: GBDevice, s: Stats) = RemoteViews(context.packageName, R.layout.cmf_widget_small).apply {
            ring(context, watch, s, 360)
            center(s)
            setOnClickPendingIntent(android.R.id.background, activity(context, 0, Intent(context, ControlCenterv2::class.java)))
        }

        private fun wide(context: Context, watch: GBDevice, s: Stats) = RemoteViews(context.packageName, R.layout.cmf_widget_wide).apply {
            ring(context, watch, s, 360)
            center(s)
            vitals(context, watch, s, false)
            removeAllViews(R.id.cmf_row2)
            addView(R.id.cmf_row2, oxygen(context, watch, s, false))
            addView(R.id.cmf_row2, stress(context, watch, s, false))
            setOnClickPendingIntent(android.R.id.background, activity(context, 0, Intent(context, ControlCenterv2::class.java)))
        }

        private fun strip(context: Context, watch: GBDevice, s: Stats) = RemoteViews(context.packageName, R.layout.cmf_widget_strip).apply {
            ring(context, watch, s, 200)
            center(s)
            vitals(context, watch, s, false)
            setOnClickPendingIntent(android.R.id.background, activity(context, 0, Intent(context, ControlCenterv2::class.java)))
        }

        private fun large(context: Context, watch: GBDevice, s: Stats) = RemoteViews(context.packageName, R.layout.cmf_widget_large).apply {
            val icon = CmfWatchIcon.render(176, -1)
            if (icon != null) {
                setImageViewBitmap(R.id.cmf_watch, icon)
            } else {
                setImageViewResource(R.id.cmf_watch, R.drawable.ic_cmf_watch_face)
            }
            tint(context, R.id.cmf_watch, "setColorFilter", R.color.cmf_widget_on)
            setTextViewText(R.id.cmf_name, s.name)
            setTextViewText(R.id.cmf_status, listOfNotNull(battery(s), s.status.takeIf { !watch.isInitialized || watch.isBusy }).joinToString(" · ").ifEmpty { s.status })
            ring(context, watch, s, 320)
            setTextViewText(R.id.cmf_steps, number(s.steps))
            setTextViewText(R.id.cmf_goal, "of ${number(s.goal.toLong())} steps")
            setTextViewText(R.id.cmf_more, FormatUtils.getFormattedDistanceLabel(s.meters))
            vitals(context, watch, s, true)
            removeAllViews(R.id.cmf_row2)
            addView(R.id.cmf_row2, oxygen(context, watch, s, true))
            addView(R.id.cmf_row2, stress(context, watch, s, true))
            setOnClickPendingIntent(R.id.cmf_header, activity(context, 0, Intent(context, ControlCenterv2::class.java)))
            setOnClickPendingIntent(R.id.cmf_hero, chart(context, watch, 1, "stepsweek", R.string.steps))
            setOnClickPendingIntent(R.id.cmf_sync, action(context, ACTION_SYNC))
            setOnClickPendingIntent(R.id.cmf_find, action(context, ACTION_FIND))
            setViewVisibility(R.id.cmf_find, if (watch.isInitialized) View.VISIBLE else View.GONE)
        }

        private fun battery(s: Stats): String? = s.battery?.let { if (s.charging) "$it % charging" else "$it % battery" }

        private fun RemoteViews.center(s: Stats) {
            setTextViewText(R.id.cmf_steps, number(s.steps))
            setTextViewText(R.id.cmf_goal, "of ${number(s.goal.toLong())}")
            setTextViewText(R.id.cmf_battery, s.battery?.let { "$it %" }.orEmpty())
            setViewVisibility(R.id.cmf_battery, if (s.battery == null) View.GONE else View.VISIBLE)
        }

        private fun RemoteViews.ring(context: Context, watch: GBDevice, s: Stats, size: Int) {
            val done = if (s.goal > 0) (s.steps.toFloat() / s.goal).coerceIn(0f, 1f) else 0f
            setImageViewBitmap(R.id.cmf_ring_track, ring(size, done, false))
            setImageViewBitmap(R.id.cmf_ring_done, ring(size, done, true))
            setContentDescription(R.id.cmf_ring, "${number(s.steps)} of ${number(s.goal.toLong())} steps")
            setOnClickPendingIntent(R.id.cmf_ring, chart(context, watch, 1, "stepsweek", R.string.steps))
        }

        /** Heart rate and sleep. Roomy tiles have a unit and a graph. */
        private fun RemoteViews.vitals(context: Context, watch: GBDevice, s: Stats, roomy: Boolean) {
            removeAllViews(R.id.cmf_row1)
            addView(R.id.cmf_row1, tile(context, roomy, R.drawable.ic_heart, R.drawable.cmf_widget_heart, R.color.cmf_widget_on_heart,
                s.heart?.toString() ?: "–", "bpm", if (s.heart == null) "Heart rate" else time(context, s.heartAt), heartLine(s.heartLine),
                chart(context, watch, 2, "heartrate", R.string.menuitem_hr)))
            addView(R.id.cmf_row1, tile(context, roomy, R.drawable.ic_bedtime_on, R.drawable.cmf_widget_sleep, R.color.cmf_widget_on_sleep,
                duration(s.sleep), "", if (s.sleep > 0 && roomy) "${duration(s.stages[1])} deep" else "Sleep", sleepBar(s.stages),
                chart(context, watch, 3, "sleep", R.string.sleepchart_your_sleep)))
        }

        private fun oxygen(context: Context, watch: GBDevice, s: Stats, roomy: Boolean) =
            tile(context, roomy, R.drawable.ic_spo2, R.drawable.cmf_widget_plain, R.color.cmf_widget_on_plain,
                s.oxygen?.let { if (roomy) "$it" else "$it %" } ?: "–", "%",
                if (!roomy) "Oxygen" else if (s.oxygen == null) "Blood oxygen" else "Oxygen, " + time(context, s.oxygenAt), null,
                chart(context, watch, 4, "spo2", R.string.pref_header_spo2))

        private fun stress(context: Context, watch: GBDevice, s: Stats, roomy: Boolean) =
            tile(context, roomy, R.drawable.ic_stress, R.drawable.cmf_widget_plain, R.color.cmf_widget_on_plain,
                s.stress?.toString() ?: "–", "", s.stressLevel.ifEmpty { "Stress" }, null,
                chart(context, watch, 5, "stress", R.string.menuitem_stress))

        private fun tile(
            context: Context, roomy: Boolean, icon: Int, background: Int, colorId: Int,
            value: String, unit: String, note: String, graph: Bitmap?, click: PendingIntent,
        ) = RemoteViews(context.packageName, if (roomy) R.layout.cmf_widget_tile else R.layout.cmf_widget_tile_small).apply {
            setInt(R.id.cmf_tile, "setBackgroundResource", background)
            setImageViewResource(R.id.cmf_tile_icon, icon)
            setTextViewText(R.id.cmf_tile_value, value)
            setTextViewText(R.id.cmf_tile_note, note)
            if (roomy) setTextViewText(R.id.cmf_tile_unit, unit)
            if (roomy && graph != null) {
                setImageViewBitmap(R.id.cmf_tile_graph, graph)
                setViewVisibility(R.id.cmf_tile_graph, View.VISIBLE)
            }
            val texts = listOfNotNull(R.id.cmf_tile_value, R.id.cmf_tile_note, R.id.cmf_tile_unit.takeIf { roomy })
            val images = listOfNotNull(R.id.cmf_tile_icon, R.id.cmf_tile_graph.takeIf { roomy })
            texts.forEach { tint(context, it, "setTextColor", colorId) }
            images.forEach { tint(context, it, "setColorFilter", colorId) }
            setOnClickPendingIntent(R.id.cmf_tile, click)
        }

        /** From Android 12 the launcher looks the colour up itself, so it changes with the theme and wallpaper. */
        private fun RemoteViews.tint(context: Context, view: Int, method: String, colorId: Int) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setColor(view, method, colorId)
            else setInt(view, method, context.getColor(colorId))
        }

        private fun number(n: Long) = NumberFormat.getIntegerInstance().format(n)

        internal fun duration(minutes: Long) = when {
            minutes <= 0 -> "–"
            minutes < 60 -> "$minutes min"
            else -> "${minutes / 60}h ${"%02d".format(minutes % 60)}"
        }

        private fun time(context: Context, at: Long) = DateFormat.getTimeFormat(context).format(Date(at))

        // Pictures are white; the widget's colours are applied where they are shown.

        private fun pen(width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = -1
            style = Paint.Style.STROKE
            strokeWidth = width
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        /** Material's wavy progress ring: the part done is a wave, the rest a plain arc. */
        private fun ring(size: Int, done: Float, front: Boolean): Bitmap {
            val bitmap = createBitmap(size, size)
            val canvas = Canvas(bitmap)
            val width = size * 0.065f
            val wave = size * 0.018f
            val radius = size / 2f - width / 2 - wave - 1
            val gap = 360 * width * 1.7f / (2 * PI.toFloat() * radius)
            val end = done * 360
            if (!front) {
                val from = if (done <= 0f) 0f else end + gap
                val sweep = if (done <= 0f) 360f else 360 - end - 2 * gap
                val box = size / 2f - radius
                if (sweep > 0) canvas.drawArc(box, box, size - box, size - box, from - 90, sweep, false, pen(width))
                return bitmap
            }
            if (done <= 0f) return bitmap
            val path = Path()
            val steps = max(2, (end / 1.5f).toInt())
            for (i in 0..steps) {
                val degrees = end * i / steps
                // The wave fades out towards the ends, and goes away as the goal is reached.
                val calm = if (done >= 1f) 0f else minOf(1f, degrees / 12, (end - degrees) / 12)
                val r = radius + wave * calm * sin(degrees * PI.toFloat() / 180 * 14)
                val a = (degrees - 90) * PI.toFloat() / 180
                val x = size / 2f + r * cos(a)
                val y = size / 2f + r * sin(a)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, pen(width))
            return bitmap
        }

        /** Today's heart rate by half hours; breaks where nothing was measured. */
        private fun heartLine(line: List<Float?>): Bitmap? {
            val known = line.filterNotNull()
            if (known.size < 2) return null
            val w = 480f
            val h = 120f
            val low = known.min() - 4
            val high = known.max() + 4
            val bitmap = createBitmap(w.toInt(), h.toInt())
            val canvas = Canvas(bitmap)
            val path = Path()
            var before: Pair<Float, Float>? = null
            line.forEachIndexed { i, v ->
                val point = v?.let { 8 + (w - 16) * i / (line.size - 1) to h - 8 - (h - 16) * (it - low) / (high - low) }
                val last = before
                if (point != null) {
                    if (last == null) {
                        path.moveTo(point.first, point.second)
                        path.lineTo(point.first + 0.1f, point.second)
                    } else {
                        val middle = (last.first + point.first) / 2
                        path.cubicTo(middle, last.second, middle, point.second, point.first, point.second)
                    }
                }
                before = point
            }
            canvas.drawPath(path, pen(7f))
            return bitmap
        }

        /** Last night's light, deep, REM and awake shares as one bar of four strengths. */
        private fun sleepBar(stages: List<Long>): Bitmap? {
            val total = stages.sum().toFloat()
            if (total <= 0) return null
            val w = 480f
            val h = 120f
            val bitmap = createBitmap(w.toInt(), h.toInt())
            val canvas = Canvas(bitmap)
            val shown = listOf(1 to 255, 0 to 150, 2 to 200, 3 to 70).filter { stages[it.first] > 0 }
            val space = 8f
            val room = w - space * (shown.size - 1)
            var x = 0f
            for ((stage, strength) in shown) {
                val part = room * stages[stage] / total
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; alpha = strength }
                canvas.drawRoundRect(x, h * 0.3f, x + part, h * 0.7f, 14f, 14f, paint)
                x += part + space
            }
            return bitmap
        }

        // ---- taps --------------------------------------------------------------------------

        private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        private fun activity(context: Context, code: Int, intent: Intent) =
            PendingIntent.getActivity(context, 7300 + code, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS)

        private fun action(context: Context, name: String) =
            PendingIntent.getBroadcast(context, 7300, Intent(context, CmfWatchWidget::class.java).setAction(name), FLAGS)

        private fun chart(context: Context, watch: GBDevice, code: Int, chart: String, @StringRes title: Int) =
            activity(context, code, Intent(context, ActivityChartsActivity::class.java)
                .putExtra(GBDevice.EXTRA_DEVICE, watch)
                .putExtra(ActivityChartsActivity.EXTRA_SINGLE_FRAGMENT_NAME, chart)
                .putExtra(ActivityChartsActivity.EXTRA_ACTIONBAR_TITLE, title)
                .putExtra(ActivityChartsActivity.EXTRA_MODE, ""))
    }
}
