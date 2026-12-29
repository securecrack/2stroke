package com.rx100.speed.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.MotionEvent
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.rx100.speed.track.RouteLine

/**
 * OpenStreetMap map (Leaflet inside a WebView, no API key). Only map tiles are downloaded;
 * routes are stored on the phone and colour-coded by vehicle. Use "Google Maps" buttons on the
 * map and ride pages to open the route in the Google Maps app, or export it as GPX/KML.
 */
@SuppressLint("SetJavaScriptEnabled")
class RouteMapView(context: Context) : FrameLayout(context) {
    private val web = object : WebView(context) {
        override fun onTouchEvent(event: MotionEvent): Boolean {
            // Let the map be dragged even when it sits inside a scrolling page.
            parent.requestDisallowInterceptTouchEvent(true)
            return super.onTouchEvent(event)
        }
    }
    private var ready = false
    private var pending: String? = null

    init {
        web.setBackgroundColor(Palette.bg)
        web.settings.javaScriptEnabled = true
        web.settings.allowFileAccess = false
        // OpenStreetMap asks every app to identify itself.
        web.settings.userAgentString =
            "${web.settings.userAgentString} 2StrokeRideTracker/3.0 (${context.packageName})"
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                ready = true
                pending?.let { view.evaluateJavascript(it, null) }
                pending = null
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                return true
            }
        }
        addView(web, LayoutParams(-1, -1))
        fun asset(name: String) = context.assets.open("map/$name").bufferedReader().use { it.readText() }
        val html = asset("map.html")
            .replace("/*LEAFLET_CSS*/", asset("leaflet.css"))
            .replace("/*LEAFLET_JS*/", asset("leaflet.js"))
            .replace("/*MAP_BG*/", String.format("#%06X", 0xFFFFFF and Palette.bg))
        web.loadDataWithBaseURL("https://${context.packageName}/", html, "text/html", "utf-8", null)
    }

    /** Each route is an unbroken line of [lat, lon] points with the vehicle used. */
    fun draw(lines: List<RouteLine>, here: DoubleArray?, fit: Boolean, markEnds: Boolean = true) {
        val json = StringBuilder("draw([")
        lines.forEachIndexed { i, line ->
            if (i > 0) json.append(',')
            json.append("{\"color\":\"")
            json.append(if (line.vehicle == com.rx100.speed.Vehicle.CAR) "#1B78B8" else "#E8590C")
            json.append("\",\"points\":[")
            line.points.joinTo(json, ",", "[", "]") { "[${it[0]},${it[1]}]" }
            json.append("]}")
        }
        json.append("],")
        json.append(here?.let { "[${it[0]},${it[1]}]" } ?: "null")
        json.append(",$fit,$markEnds)")
        if (ready) web.evaluateJavascript(json.toString(), null) else pending = json.toString()
    }

    fun destroy() {
        removeView(web)
        web.destroy()
    }
}
