package com.rx100.speed.ui

import com.rx100.speed.Vehicle
import com.rx100.speed.track.Sample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteExportTest {
    private fun sample(i: Int) = Sample(
        1_800_000_000_000L + i * 1000L,
        12.97 + i * 0.0001,
        77.59 + i * 0.0002,
        11.0, 4.0, 0
    )

    @Test fun gpxContainsTracksAndSamples() {
        val gpx = RouteExport.gpx("My rides", listOf(
            RouteExport.ExportRide("Bike ride & <test>", Vehicle.BIKE, (0..3).map(::sample))
        ))
        assertTrue(gpx.startsWith("<?xml"))
        assertTrue(gpx.contains("<trkpt lat=\"12.970000\" lon=\"77.590000\">"))
        assertTrue(gpx.contains("<speed_kmh>39.6</speed_kmh>"))
        assertTrue(gpx.contains("Bike ride &amp; &lt;test&gt;"))
        assertTrue(gpx.contains("<type>BIKE</type>"))
    }

    @Test fun kmlContainsCoordinatesAndVehicleColor() {
        val kml = RouteExport.kml("All", listOf(
            RouteExport.ExportRide("Car", Vehicle.CAR, (0..2).map(::sample))
        ))
        assertTrue(kml.contains("<coordinates>"))
        assertTrue(kml.contains("77.590200,12.970100,0"))
        assertTrue(kml.contains("ff6496ff"))
    }

    @Test fun googleMapsUrlHasOriginDestinationAndWaypoints() {
        val url = RouteExport.googleMapsUrl((0..20).map { doubleArrayOf(12.97 + it * 0.001, 77.59) })
        assertNotNull(url)
        assertTrue(url!!.startsWith("https://www.google.com/maps/dir/?api=1"))
        assertTrue(url.contains("origin="))
        assertTrue(url.contains("destination="))
        assertTrue(url.contains("waypoints="))
        assertTrue(url.length < 2000)
    }

    @Test fun shortOrEmptyRouteHasNoDirectionsUrl() {
        assertEquals(null, RouteExport.googleMapsUrl(emptyList()))
        assertEquals(null, RouteExport.googleMapsUrl(listOf(doubleArrayOf(12.0, 77.0))))
    }

    @Test fun samplingKeepsEndpoints() {
        val points = (0..99).map { doubleArrayOf(it.toDouble(), 0.0) }
        val picked = RouteExport.sample(points, 9)
        assertEquals(9, picked.size)
        assertEquals(0.0, picked.first()[0], 0.0)
        assertEquals(99.0, picked.last()[0], 0.0)
    }
}
