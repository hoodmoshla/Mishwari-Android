package ye.mishwari.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapTileSourcesTest {
    @Test fun osmIsDefaultAndCartoIsFallback() {
        assertEquals(MapTileSources.OSM, MapTileSources.ALL.first())
        assertEquals(MapTileSources.CARTO, MapTileSources.ALL[1])
    }

    @Test fun styleJsonUsesProviderTemplate() {
        val osmStyle = MapTileSources.styleJson(MapTileSources.OSM)
        assertTrue(osmStyle.contains("https://tile.openstreetmap.org/{z}/{x}/{y}.png"))
        assertTrue(osmStyle.contains("© OpenStreetMap contributors"))
        val cartoStyle = MapTileSources.styleJson(MapTileSources.CARTO)
        assertTrue(cartoStyle.contains("https://basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}.png"))
        assertTrue(cartoStyle.contains("CARTO"))
    }

    @Test fun probeUrlBuildsRealTileCoordinates() {
        assertEquals(
            "https://tile.openstreetmap.org/12/2550/1870.png",
            MapTileSources.probeTileUrl(MapTileSources.OSM),
        )
        assertEquals(
            "https://basemaps.cartocdn.com/rastertiles/voyager/12/2550/1870.png",
            MapTileSources.probeTileUrl(MapTileSources.CARTO),
        )
    }
}
