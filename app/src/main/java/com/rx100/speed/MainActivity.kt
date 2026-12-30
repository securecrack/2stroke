package com.rx100.speed

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PorterDuff
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.rx100.speed.engine.TimerService
import com.rx100.speed.screens.DailyScreen
import com.rx100.speed.screens.MapScreen
import com.rx100.speed.screens.Overlay
import com.rx100.speed.screens.RideScreen
import com.rx100.speed.screens.Screen
import com.rx100.speed.screens.StatsScreen
import com.rx100.speed.screens.TimerScreen
import com.rx100.speed.screens.rideOverlay
import com.rx100.speed.screens.routeOverlay
import com.rx100.speed.track.RideDb
import com.rx100.speed.track.TrackingService
import com.rx100.speed.ui.Fmt
import com.rx100.speed.ui.MeterMode
import com.rx100.speed.ui.Palette
import com.rx100.speed.ui.RouteExport
import com.rx100.speed.ui.RouteExport.ExportRide
import com.rx100.speed.ui.Ui
import java.time.LocalDate
import java.util.concurrent.Executors

/** Hosts the top bar, tab pages, overlays, permissions and route export actions. */
class MainActivity : Activity() {
    lateinit var ui: Ui
        private set
    lateinit var history: HistoryStore
        private set
    lateinit var db: RideDb
        private set

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val screens = HashMap<Int, Screen>()
    private val tabs = ArrayList<TextView>()
    private val tabIcons = intArrayOf(
        R.drawable.ic_nav_ride, R.drawable.ic_nav_timer, R.drawable.ic_nav_daily,
        R.drawable.ic_nav_stats, R.drawable.ic_nav_map
    )
    private val tabNames = arrayOf("RIDE", "TIMER", "DAILY", "STATS", "MAP")
    private lateinit var content: FrameLayout
    private lateinit var overlayHost: FrameLayout
    private lateinit var meterToggle: TextView
    private var overlay: Overlay? = null
    private var tab = 0
    private var resumed = false
    private var isNight = false
    private var askedPermission = false
    private var recoveryDialog: AlertDialog? = null

    private val prefs by lazy { getSharedPreferences(TrackingService.PREFS, Context.MODE_PRIVATE) }
    var autoPause: Boolean
        get() = prefs.getBoolean(TrackingService.KEY_AUTO_PAUSE, true)
        set(value) {
            prefs.edit().putBoolean(TrackingService.KEY_AUTO_PAUSE, value).apply()
            if (TrackingService.live != null) message("This change applies from your next ride")
        }
    var keepScreen: Boolean
        get() = prefs.getBoolean("keep_screen", true)
        set(value) = prefs.edit().putBoolean("keep_screen", value).apply()

    private val ticker = object : Runnable {
        override fun run() {
            if (overlay == null) screens[tab]?.onTick()
            handler.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = getSharedPreferences("rx100", Context.MODE_PRIVATE).getBoolean("night", false)
        isNight = dark
        if (dark) setTheme(R.style.AppTheme_Dark)
        Palette.applyNight(dark)
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        history = HistoryStore(this)
        db = RideDb.get(this)
        tab = savedInstanceState?.getInt("tab") ?: 0
        if (intent?.getBooleanExtra(TimerService.EXTRA_OPEN_TIMER, false) == true) tab = 1
        buildUi()
        showTab(tab)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        timerVisible = tab == 1
        if (!hasPermission() && !askedPermission) requestLocation()
        if (overlay == null) screens[tab]?.onShow()
        handler.post(ticker)
        offerRecovery()
        TimerService.error?.let { TimerService.error = null; message(it) }
    }

    override fun onPause() {
        resumed = false
        timerVisible = false
        handler.removeCallbacks(ticker)
        screens[tab]?.onHide()
        super.onPause()
    }

    override fun onDestroy() {
        overlay?.close?.invoke()
        recoveryDialog?.dismiss()
        executor.shutdown()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            overlay != null -> closeOverlay()
            screens[tab]?.onBack() == true -> {}
            tab != 0 -> showTab(0)
            else -> {
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
        }
    }

    // ---- navigation ----

    fun showTab(index: Int) {
        if (resumed) screens[tab]?.onHide()
        keepAwake(false)
        tab = index
        timerVisible = resumed && tab == 1
        val screen = screens.getOrPut(index) {
            when (index) {
                1 -> TimerScreen(this)
                2 -> DailyScreen(this)
                3 -> StatsScreen(this)
                4 -> MapScreen(this)
                else -> RideScreen(this)
            }
        }
        content.removeAllViews()
        content.addView(screen.view, FrameLayout.LayoutParams(-1, -1))
        tabs.forEachIndexed { i, button -> styleTab(button, i == index) }
        if (resumed) screen.onShow()
    }

    private fun styleTab(button: TextView, active: Boolean) {
        val fg = if (active) Color.WHITE else Palette.muted
        button.setTextColor(fg)
        button.background = ui.box(if (active) Palette.orange else Color.TRANSPARENT, 14)
        button.compoundDrawables[1]?.setColorFilter(fg, PorterDuff.Mode.SRC_IN)
    }

    fun rebuildScreens() {
        screens[tab]?.onHide()
        screens.clear()
        showTab(tab)
    }

    private fun show(page: Overlay) {
        overlay?.close?.invoke()
        if (overlay == null) screens[tab]?.onHide()
        keepAwake(false)
        overlay = page
        overlayHost.removeAllViews()
        overlayHost.addView(page.view, FrameLayout.LayoutParams(-1, -1))
        overlayHost.visibility = View.VISIBLE
    }

    fun openRide(id: Long) {
        rideOverlay(this, id)?.let(::show)
    }

    fun openMap(title: String, rideIds: Set<Long>) = show(routeOverlay(this, title, rideIds))

    fun closeOverlay() {
        val page = overlay ?: return
        overlay = null
        overlayHost.removeAllViews()
        overlayHost.visibility = View.GONE
        page.close()
        if (resumed) screens[tab]?.onShow()
    }

    private fun buildUi() {
        window.statusBarColor = Palette.bg
        window.navigationBarColor = Palette.surface
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (isNight) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        // Top bar: brand, current vehicle and theme switch.
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Palette.bg)
            setPadding(ui.dp(14), ui.dp(6), ui.dp(10), ui.dp(6))
        }
        top.addView(ui.icon(R.drawable.ic_nav_ride, 26, Palette.orange))
        top.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(ui.label("2STROKE", 20f, Palette.ink, gravity = Gravity.START).apply {
                letterSpacing = 0.06f
                setPadding(ui.dp(10), 0, 0, 0)
            })
            addView(ui.label("RIDE TRACKER  ·  SPEED TEST", 9f, Palette.muted, gravity = Gravity.START).apply {
                letterSpacing = 0.06f
                maxLines = 1
                setPadding(ui.dp(10), 0, 0, 0)
            })
        }, LinearLayout.LayoutParams(0, -2, 1f))

        val vehicleBadge = ui.button(history.vehicle.label, Palette.orangeSoft, Palette.orangeDark, 12f,
            if (history.vehicle == Vehicle.CAR) R.drawable.ic_car else R.drawable.ic_bike) {
            val next = if (history.vehicle == Vehicle.BIKE) Vehicle.CAR else Vehicle.BIKE
            setVehicle(next)
        }.apply { minimumWidth = ui.dp(82); minHeight = ui.dp(40) }
        top.addView(vehicleBadge, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = ui.dp(6) })

        meterToggle = ui.button(
            if (history.meterMode == MeterMode.ANALOG) "ANALOG" else "DIGITAL",
            Palette.surface, Palette.ink, 10f
        ) { toggleMeterMode() }.apply {
            minimumWidth = ui.dp(70)
            minHeight = ui.dp(40)
        }
        top.addView(meterToggle, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = ui.dp(6) })

        val theme = ImageView(this).apply {
            setImageResource(R.drawable.ic_theme)
            setColorFilter(Palette.muted, PorterDuff.Mode.SRC_IN)
            background = ui.box(Palette.surface, 12, Palette.line)
            setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9))
            isClickable = true
            setOnClickListener { toggleTheme() }
        }
        top.addView(theme, LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)))

        content = FrameLayout(this)
        val nav = LinearLayout(this).apply {
            setBackgroundColor(Palette.surface)
            setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6))
        }
        // Top divider.
        nav.addView(View(this).apply { setBackgroundColor(Palette.line) }, LinearLayout.LayoutParams(-1, 1))
        tabNames.forEachIndexed { i, name ->
            val button = ui.label(name, 10f, Palette.muted).apply {
                gravity = Gravity.CENTER
                letterSpacing = 0.08f
                isClickable = true
                isFocusable = true
                compoundDrawablePadding = ui.dp(3)
                setCompoundDrawablesWithIntrinsicBounds(0, tabIcons[i], 0, 0)
                setOnClickListener { showTab(i) }
            }
            tabs.add(button)
            nav.addView(button, LinearLayout.LayoutParams(0, ui.dp(58), 1f))
        }
        val main = ui.column().apply {
            addView(top, LinearLayout.LayoutParams(-1, -2))
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(nav, LinearLayout.LayoutParams(-1, -2))
        }
        overlayHost = FrameLayout(this).apply {
            setBackgroundColor(Palette.bg)
            isClickable = true
            visibility = View.GONE
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Palette.bg)
            addView(main, FrameLayout.LayoutParams(-1, -1))
            addView(overlayHost, FrameLayout.LayoutParams(-1, -1))
            setOnApplyWindowInsetsListener { view, insets ->
                @Suppress("DEPRECATION")
                view.setPadding(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom
                )
                insets
            }
        }
        setContentView(root)
    }

    fun setVehicle(vehicle: Vehicle) {
        if (history.vehicle == vehicle) return
        history.vehicle = vehicle
        if (TrackingService.live != null) message("Vehicle set to ${vehicle.label} for your next ride")
        rebuildScreens()
    }

    private fun toggleTheme() {
        history.night = !history.night
        recreate()
    }

    private fun toggleMeterMode() {
        history.meterMode = if (history.meterMode == MeterMode.ANALOG) MeterMode.DIGITAL else MeterMode.ANALOG
        meterToggle.text = if (history.meterMode == MeterMode.ANALOG) "ANALOG" else "DIGITAL"
        screens.values.forEach { it.onMeterModeChanged() }
    }

    fun keepAwake(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    fun background(work: () -> Unit) {
        if (!executor.isShutdown) executor.execute(work)
    }

    /** Share selected (or all) rides as a GPX file, importable into Google Maps / My Maps. */
    fun exportGpx(rideIds: Set<Long>?, title: String) {
        background {
            val rides = db.completed().let { all ->
                (if (rideIds == null) all else all.filter { it.id in rideIds }).sortedBy { it.startMs }
            }
            val data = rides.map { ride ->
                RouteExport.ExportRide(
                    "${Fmt.date(LocalDate.parse(ride.day))} ${Fmt.time(ride.startMs)} · ${ride.vehicle.label}",
                    ride.vehicle, db.samples(ride.id)
                )
            }
            val gpx = RouteExport.gpx(title, data)
            runOnUiThread {
                if (data.isEmpty()) message("No rides to export yet")
                else runCatching {
                    RouteExport.share(this, gpx, "2stroke-routes.gpx", "application/gpx+xml")
                }.onFailure { message("Could not share GPX: ${it.message}") }
            }
        }
    }

    /** Open a route in the Google Maps app (or browser) using its directions deep link. */
    fun openGoogleMaps(rideIds: Set<Long>?) {
        background {
            val rides = db.completed().let { all ->
                (if (rideIds == null) all else all.filter { it.id in rideIds })
            }
            val points = rides.maxByOrNull { it.distanceM }?.id?.let { db.samples(it).map { doubleArrayOf(it.lat, it.lon) } }
                ?: emptyList()
            val url = RouteExport.googleMapsUrl(points)
            runOnUiThread {
                if (url == null) message("Record a ride first to open it in Google Maps")
                else runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { message("Could not open Google Maps: ${it.message}") }
            }
        }
    }

    // ---- ride control ----

    fun startRide() {
        when {
            !hasPermission() || !gpsEnabled() -> openFix()
            Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked_notifications", false) &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED -> {
                prefs.edit().putBoolean("asked_notifications", true).apply()
                // The ride starts when the answer arrives, whichever it is.
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            }
            else -> command(TrackingService.ACTION_START)
        }
    }

    fun command(action: String) {
        try {
            TrackingService.send(this, action)
        } catch (e: Exception) {
            message("Android would not start ride tracking: ${e.message}")
        }
    }

    /** A ride left open means the app or phone stopped while recording. */
    private fun offerRecovery() {
        if (TrackingService.live != null || recoveryDialog?.isShowing == true) return
        handler.postDelayed({
            if (!resumed || TrackingService.live != null || recoveryDialog?.isShowing == true) return@postDelayed
            val open = db.active() ?: return@postDelayed
            recoveryDialog = AlertDialog.Builder(this)
                .setTitle("Unfinished ride found")
                .setMessage(
                    "Started ${Fmt.dateTime(open.ride.startMs)}\n" +
                        "${Fmt.km(open.ride.distanceM)} km recorded so far.\n\nContinue it, or save it as it is?"
                )
                .setCancelable(false)
                .setPositiveButton("Continue ride") { _, _ -> startRide() }
                .setNegativeButton("Save ride") { _, _ ->
                    db.closeStale(0)
                    TrackingService.lastSaved = open.ride.id
                    showTab(0)
                }
                .show()
        }, 800)
    }

    // ---- permissions ----

    fun hasPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun gpsEnabled() =
        (getSystemService(Context.LOCATION_SERVICE) as LocationManager)
            .isProviderEnabled(LocationManager.GPS_PROVIDER)

    private fun requestLocation() {
        askedPermission = true
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            REQUEST_LOCATION
        )
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == REQUEST_NOTIFICATIONS && results.isNotEmpty()) {
            if (hasPermission() && gpsEnabled()) command(TrackingService.ACTION_START)
        }
    }

    fun openFix() {
        if (hasPermission()) {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        } else if (!askedPermission || shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
            requestLocation()
        } else {
            openAppSettings()
        }
    }

    private fun openAppSettings() = startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    )

    fun showBackgroundHelp() {
        AlertDialog.Builder(this)
            .setTitle("Keep recording with the screen locked")
            .setMessage(
                "Rides and speed tests keep recording with the screen locked. Some phones still close " +
                    "apps to save battery. To prevent that:\n\n1. Set 2Stroke's battery use to " +
                    "Unrestricted.\n2. Optional: set Location permission to Allow all the time, so " +
                    "Android can restart a ride it has closed."
            )
            .setPositiveButton("Battery settings") { _, _ ->
                runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    .onFailure { openAppSettings() }
            }
            .setNeutralButton("Location access") { _, _ ->
                if (Build.VERSION.SDK_INT >= 29 && hasPermission() &&
                    checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQUEST_BACKGROUND)
                } else openAppSettings()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    companion object {
        /** True while the TIMER tab is on screen, so result popups are not duplicated. */
        @Volatile var timerVisible = false

        const val REQUEST_LOCATION = 1
        const val REQUEST_NOTIFICATIONS = 2
        const val REQUEST_BACKGROUND = 3
    }
}
