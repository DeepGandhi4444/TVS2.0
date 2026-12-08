package com.tvs2.nav.navigation

import com.tvs2.nav.links.LatLngPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OsrmAndTrackerTest {

    @Test
    fun `maps OSRM fork and ramp maneuvers accurately`() {
        assertEquals(NavManeuver.KEEP_RIGHT, OsrmRoutingProvider.mapOsrmManeuver("fork", "slight right"))
        assertEquals(NavManeuver.KEEP_LEFT, OsrmRoutingProvider.mapOsrmManeuver("fork", "left"))
        assertEquals(NavManeuver.RAMP_RIGHT, OsrmRoutingProvider.mapOsrmManeuver("off ramp", "right"))
        assertEquals(NavManeuver.ROUNDABOUT_EXIT_2, OsrmRoutingProvider.mapOsrmManeuver("roundabout", "right", exit = 2))
        assertEquals(NavManeuver.ARRIVE, OsrmRoutingProvider.mapOsrmManeuver("arrive", ""))
    }

    @Test
    fun `parses OSRM JSON route and advances tracker steps`() {
        val json = """
            {
              "code": "Ok",
              "routes": [{
                "distance": 500.0,
                "duration": 60.0,
                "geometry": "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
                "legs": [{
                  "steps": [
                    {
                      "name": "Start Rd",
                      "distance": 250.0,
                      "duration": 30.0,
                      "maneuver": { "type": "depart", "modifier": "straight", "location": [72.8770, 19.0760] }
                    },
                    {
                      "name": "MG Road",
                      "distance": 250.0,
                      "duration": 30.0,
                      "maneuver": { "type": "turn", "modifier": "right", "location": [72.8780, 19.0770] }
                    },
                    {
                      "name": "Destination",
                      "distance": 0.0,
                      "duration": 0.0,
                      "maneuver": { "type": "arrive", "modifier": "", "location": [72.8790, 19.0780] }
                    }
                  ]
                }]
              }]
            }
        """.trimIndent()

        val route = OsrmRoutingProvider().parseOsrmJson(json)
        assertEquals(3, route.steps.size)
        assertEquals(NavManeuver.TURN_RIGHT, route.steps[1].maneuver)

        val tracker = TurnByTurnTracker.PureRouteProgressState(route)
        val p1 = tracker.update(LatLngPoint(19.0760, 72.8770))
        assertEquals(NavManeuver.TURN_RIGHT, p1.maneuver)
        assertFalse(p1.arrived)

        val pArrive = tracker.update(LatLngPoint(19.0780, 72.8790))
        assertTrue(pArrive.arrived)
        assertEquals(NavManeuver.ARRIVE, pArrive.maneuver)
    }
}
