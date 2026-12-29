package com.rx100.speed.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.rx100.speed.Vehicle
import com.rx100.speed.track.Sample
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Builds GPX, KML and Google Maps links from rides recorded on the phone. */
object RouteExport {

    /** One ride's points ready to export to Google Maps or another mapping app. */
    data class ExportRide(val title: String, val vehicle: Vehicle, val samples: List<Sample>)

    fun gpx(name: String, rides: List<ExportRide>): String {
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"2Stroke RX100\" ")
        sb.append("xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        sb.append("<metadata><name>${esc(name)}</name></metadata>\n")
        rides.forEach { ride ->
            if (ride.samples.size < 2) return@forEach
            sb.append("<trk><name>${esc(ride.title)}</name><type>${ride.vehicle.label}</type>\n")
            var segment = Int.MIN_VALUE
            var open = false
            ride.samples.forEach { s ->
                if (s.segment != segment) {
                    if (open) sb.append("</trkseg>\n")
                    sb.append("<trkseg>\n")
                    segment = s.segment
                    open = true
                }
                sb.append(String.format(
                    Locale.US, "<trkpt lat=\"%.6f\" lon=\"%.6f\"><time>%s</time>",
                    s.lat, s.lon, iso(s.timeMs)
                ))
                sb.append(String.format(Locale.US, "<extensions><speed_kmh>%.1f</speed_kmh></extensions></trkpt>\n", s.speed * 3.6))
            }
            if (open) sb.append("</trkseg>\n")
            sb.append("</trk>\n")
        }
        sb.append("</gpx>\n")
        return sb.toString()
    }

    fun kml(name: String, rides: List<ExportRide>): String {
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>${esc(name)}</name>\n")
        rides.forEach { ride ->
            if (ride.samples.size < 2) return@forEach
            val color = if (ride.vehicle == Vehicle.CAR) "ff6496ff" else "ff0c59e8"
            sb.append("<Style id=\"${ride.vehicle.label.lowercase(Locale.US)}\">")
            sb.append("<LineStyle><color>$color</color><width>5</width></LineStyle></Style>\n")
            sb.append("<Placemark><name>${esc(ride.title)}</name>")
            sb.append("<styleUrl>#${ride.vehicle.label.lowercase(Locale.US)}</styleUrl>")
            sb.append("<LineString><tessellate>1</tessellate><coordinates>\n")
            ride.samples.forEach { s -> sb.append(String.format(Locale.US, "%.6f,%.6f,0\n", s.lon, s.lat)) }
            sb.append("</coordinates></LineString></Placemark>\n")
        }
        sb.append("</Document></kml>\n")
        return sb.toString()
    }

    /**
     * Google Maps directions URL showing the ridden path. Maps limits URL waypoints to about 9,
     * so points are sampled evenly along the ride; the full route is in the GPX/KML export.
     */
    fun googleMapsUrl(points: List<DoubleArray>): String? {
        if (points.size < 2) return null
        val picked = sample(points, 9)
        fun coord(p: DoubleArray) = "%.6f,%.6f".format(Locale.US, p[0], p[1])
        val origin = URLEncoder.encode(coord(picked.first()), "UTF-8")
        val dest = URLEncoder.encode(coord(picked.last()), "UTF-8")
        val wps = picked.drop(1).dropLast(1).joinToString("%7C") { URLEncoder.encode(coord(it), "UTF-8") }
        return "https://www.google.com/maps/dir/?api=1&origin=$origin&destination=$dest" +
            (if (wps.isNotEmpty()) "&waypoints=$wps" else "") + "&travelmode=driving"
    }

    /** Opens the built-in Android share sheet so the file can be sent to Google Maps, Drive, etc. */
    fun share(context: Context, content: String, filename: String, mime: String) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, filename)
        file.writeText(content, Charsets.UTF_8)
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, filename)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share route"))
    }

    internal fun sample(points: List<DoubleArray>, count: Int): List<DoubleArray> {
        if (points.size <= count) return points
        return (0 until count).map { i ->
            points[((i.toLong() * (points.size - 1)) / (count - 1)).toInt()]
        }
    }

    private fun esc(s: String) = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun iso(ms: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date(ms))
    }
}
