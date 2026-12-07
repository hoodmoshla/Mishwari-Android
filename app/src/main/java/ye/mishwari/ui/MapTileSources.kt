package ye.mishwari.ui

/**
 * Raster tile providers for the MapLibre style. The first entry is the default;
 * the picker falls back to the next entry when the default is unreachable or its
 * tiles fail, instead of leaving a black map with no explanation.
 */
internal data class MapTileSource(
    val id: String,
    val tileUrlTemplate: String,
    val attribution: String,
)

internal object MapTileSources {
    val OSM = MapTileSource(
        id = "osm",
        tileUrlTemplate = "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
        attribution = "© OpenStreetMap contributors",
    )

    /** CARTO basemaps (voyager raster tiles): free, no key, built on the same OSM data. */
    val CARTO = MapTileSource(
        id = "carto",
        tileUrlTemplate = "https://basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}.png",
        attribution = "© OpenStreetMap contributors © CARTO",
    )

    val ALL: List<MapTileSource> = listOf(OSM, CARTO)

    /** Style JSON for one raster source; identical in shape to the original OSM style. */
    fun styleJson(source: MapTileSource): String = """
    {
      "version": 8,
      "sources": {
        "openstreetmap": {
          "type": "raster",
          "tiles": ["${source.tileUrlTemplate}"],
          "tileSize": 256,
          "attribution": "${source.attribution}"
        }
      },
      "layers": [
        {
          "id": "openstreetmap-raster",
          "type": "raster",
          "source": "openstreetmap",
          "minzoom": 0,
          "maxzoom": 19
        }
      ]
    }
    """.trimIndent()

    /** One real tile URL (Sana\u0027a, zoom 12) used to probe whether a provider is reachable. */
    fun probeTileUrl(source: MapTileSource): String =
        source.tileUrlTemplate
            .replace("{z}", "12")
            .replace("{x}", "2550")
            .replace("{y}", "1870")
}
