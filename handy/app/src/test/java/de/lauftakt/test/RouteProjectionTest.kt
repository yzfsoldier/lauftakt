package de.lauftakt.test

import de.lauftakt.test.map.MapSource
import de.lauftakt.test.map.MapTile
import de.lauftakt.test.map.RouteProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteProjectionTest {
    private val loop = listOf(52.51 to 13.37, 52.52 to 13.38, 52.515 to 13.40)

    @Test fun routeFitsAndTilesCoverView() {
        for ((width, height) in listOf(900f to 960f, 2000f to 600f)) {
            val p = RouteProjection(loop, width, height, 90f, 3f)
            loop.forEach { (lat, lon) ->
                assertTrue(p.x(lon) in 89f..width - 89f)
                assertTrue(p.y(lat) in 89f..height - 89f)
            }
            assertTrue("Norden ist oben", p.y(52.52) < p.y(52.51))
            val tiles = p.tiles()
            assertTrue(tiles.minOf { it.left } <= 0f && tiles.minOf { it.top } <= 0f)
            assertTrue(tiles.maxOf { it.left } + p.tileSize >= width - 1 && tiles.maxOf { it.top } + p.tileSize >= height - 1)
            assertTrue("nur Sichtbares: ${tiles.size}", tiles.size <= 25)
            assertTrue(tiles.all { it.left < width && it.top < height && it.left + p.tileSize > 0 && it.top + p.tileSize > 0 })
        }
    }

    /** Vergleichswert nach der Formel im OpenStreetMap-Wiki: Berlin, Zoom 15. */
    @Test fun placesLieOnTheirTile() {
        val p = RouteProjection(listOf(52.5163 to 13.3777, 52.5263 to 13.3977), 900f, 900f, 0f, 3f)
        val placed = p.tiles().first { p.x(13.3777) in it.left..it.left + p.tileSize && p.y(52.5163) in it.top..it.top + p.tileSize }
        val shift = placed.tile.zoom - 15
        val expected = if (shift >= 0) MapTile(15, placed.tile.x shr shift, placed.tile.y shr shift) else placed.tile
        assertEquals(MapTile(15, 17601, 10746), expected)
    }

    @Test fun onlyCartoAddressesContainTheKey() {
        val tile = MapTile(15, 17601, 10746)
        assertEquals("https://tile.openstreetmap.org/15/17601/10746.png", MapSource.OPENSTREETMAP.url(tile, "geheim"))
        assertEquals(
            "https://basemaps.cartocdn.com/rastertiles/voyager/15/17601/10746@2x.png?key=a%26b", MapSource.CARTO_LIGHT.url(tile, "a&b"),
        )
        assertEquals("https://basemaps.cartocdn.com/dark_all/15/17601/10746@2x.png?key=k", MapSource.CARTO_DARK.url(tile, "k"))
    }

    @Test fun standingStillDoesNotZoomInForever() {
        val p = RouteProjection(listOf(52.5 to 13.4, 52.5 to 13.4), 900f, 900f, 90f, 3f)
        assertEquals(17, p.tiles().first().tile.zoom)
        assertEquals(450f, p.x(13.4), 0.5f)
    }

    @Test fun coveredEdgesStayFree() {
        val places = listOf(52.50 to 13.40, 52.52 to 13.41)
        val p = RouteProjection(places, 1000f, 1500f, 50f, 2f, top = 300f, bottom = 100f)
        assertEquals(1350f, p.y(52.50), 1f)
        assertEquals(350f, p.y(52.52), 1f)
        val tiles = p.tiles()
        // Auch hinter den verdeckten Rändern liegt Karte.
        assertTrue(tiles.minOf { it.top } <= 0 && tiles.maxOf { it.top } + p.tileSize >= 1500)
    }
}
