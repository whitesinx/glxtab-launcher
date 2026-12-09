package com.afdalah.headunit.ui.dashboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.afdalah.headunit.R
import com.afdalah.headunit.data.FuelPrices
import com.afdalah.headunit.nav.FuelBrands
import com.afdalah.headunit.nav.RestAreas
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.coalesce
import org.maplibre.android.style.expressions.Expression.concat
import org.maplibre.android.style.expressions.Expression.downcase
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/**
 * What the map card adds on top of the OpenFreeMap style: real 3D building heights (OpenStreetMap), and, always
 * labelled, SPBU with their brand's headline price, toll-road rest areas, coffee places and jogging tracks; and the
 * everyday places (hospitals, stations, shops…) in both day and night maps.
 */
object MapLayers {

    const val FUEL = "hu-fuel"
    const val REST = "hu-rest"
    const val COFFEE = "hu-coffee"
    private const val GENERAL = "hu-places"
    /** The everyday place layers, for taps. */
    val GENERAL_LAYERS = listOf("$GENERAL-1", "$GENERAL-7", "$GENERAL-20", "$GENERAL-transit")

    /** "hospital" → "Hospital", "bus" → "Bus stop": the card's second line for an everyday place. */
    fun kindLabel(cls: String?): String = when (cls) {
        null, "" -> "Place"
        "bus" -> "Bus stop"
        "rail" -> "Station"
        else -> cls.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
    const val JOG = "hu-jog"
    const val JOG_LINE = "hu-jog-line"
    private const val JOG_ICON = "hu-jog-icon"
    private const val FUEL_ICON = "hu-fuel-icon"
    private const val COFFEE_ICON = "hu-coffee-icon"
    // One colour per kind of place, muted so they sit on the map without shouting.
    private const val FUEL_COLOR = 0xFFD9553F.toInt()
    private const val COFFEE_COLOR = 0xFFB07A45.toInt()
    private const val JOG_COLOR = 0xFF2A9286.toInt()
    private const val REST_COLOR = 0xFF2E8B4E.toInt()
    private const val BUILDINGS = "hu-buildings-3d"
    private const val REST_SOURCE = "hu-rest-areas"
    private const val REST_ICON = "hu-rest-icon"
    private const val TILES = "openmaptiles"
    private val FONT = arrayOf("Noto Sans Regular")

    /**
     * The dark map (OpenFreeMap "fiord") is navy; shift its land, water, parks, buildings and roads to neutral greys
     * so the map card matches the head unit's neutral chrome. Water and parks keep a faint tint to stay readable.
     */
    fun neutralizeDark(s: Style) {
        fun fill(id: String, color: Int) {
            when (val l = s.getLayer(id)) {
                is org.maplibre.android.style.layers.BackgroundLayer -> l.setProperties(PropertyFactory.backgroundColor(color))
                is org.maplibre.android.style.layers.FillLayer -> l.setProperties(PropertyFactory.fillColor(color))
                is org.maplibre.android.style.layers.LineLayer -> l.setProperties(PropertyFactory.lineColor(color))
                else -> Unit
            }
        }
        fill("background", 0xFF2A2C31.toInt())
        fill("road_area_pier", 0xFF2A2C31.toInt())
        fill("road_pier", 0xFF2A2C31.toInt())
        fill("water", 0xFF252A33.toInt())
        fill("park", 0xFF2C332F.toInt())
        fill("landcover_wood", 0x802D332F.toInt())
        fill("aeroway-area", 0xFF303238.toInt())
        fill("building", 0xA6383B42.toInt())
        s.layers.filterIsInstance<org.maplibre.android.style.layers.LineLayer>().forEach { l ->
            when {
                l.id.endsWith("_casing") || l.id == "highway_minor" || l.id == "highway_path" -> l.setProperties(PropertyFactory.lineColor(0xFF4A4D55.toInt()))
                l.id.endsWith("_inner") || l.id.endsWith("_subtle") -> l.setProperties(PropertyFactory.lineColor(0xFF3A3D45.toInt()))
            }
        }
    }

    /** Buildings go under the style's labels; call before adding the route. */
    fun addBuildings(s: Style, dark: Boolean) {
        // Liberty ships its own 3D buildings; use one look in day and night.
        s.removeLayer("building-3d")
        val layer = FillExtrusionLayer(BUILDINGS, TILES).withSourceLayer("building").withProperties(
            PropertyFactory.fillExtrusionColor(if (dark) 0xFF3A3D44.toInt() else 0xFFDCD6CC.toInt()),
            PropertyFactory.fillExtrusionHeight(coalesce(get("render_height"), literal(6))),
            PropertyFactory.fillExtrusionBase(coalesce(get("render_min_height"), literal(0))),
            PropertyFactory.fillExtrusionOpacity(0.9f),
            PropertyFactory.fillExtrusionVerticalGradient(true),
        ).apply {
            minZoom = 14f
            setFilter(Expression.not(Expression.has("hide_3d")))
        }
        val firstLabel = s.layers.firstOrNull { it is SymbolLayer }?.id
        if (firstLabel != null) s.addLayerBelow(layer, firstLabel) else s.addLayer(layer)
    }

    /** Places on top of everything (route included). */
    fun addPlaces(context: Context, s: Style, dark: Boolean, prices: FuelPrices) {
        // One quiet label style for every place: small regular text beside the marker, grey, with a soft halo in the
        // map's own background so it reads without a heavy outline.
        val text = if (dark) 0xFFD5DAE3.toInt() else 0xFF3A3A3C.toInt()
        val halo = if (dark) 0xCC2A2C31.toInt() else 0xCCF4F1EA.toInt()
        fun label(vararg extra: org.maplibre.android.style.layers.PropertyValue<*>) = arrayOf(
            PropertyFactory.textFont(FONT),
            PropertyFactory.textSize(13f),
            PropertyFactory.textColor(text),
            PropertyFactory.textHaloColor(halo),
            PropertyFactory.textHaloWidth(1.2f),
            PropertyFactory.textHaloBlur(0.6f),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_LEFT),
            PropertyFactory.textJustify(Property.TEXT_JUSTIFY_LEFT),
            PropertyFactory.textOffset(arrayOf(1.3f, 0f)),
            PropertyFactory.textMaxWidth(9f),
            PropertyFactory.textOptional(true),
            PropertyFactory.iconAllowOverlap(false),
            *extra,
        )
        val stroke = if (dark) 0xFF2A2C31.toInt() else 0xFFFFFFFF.toInt()

        // Everyday places (hospitals, stations, schools, shops, banks…): the day style's own place layers, which
        // the night style lacks, redrawn here for both modes in the quiet label style and under the head unit's own
        // markers. The more important a place (lower rank), the earlier it appears. SPBU, coffee and running are
        // drawn by the head unit, so they are left out here.
        listOf("poi_r20", "poi_r7", "poi_r1", "poi_transit").forEach { s.removeLayer(it) }
        val generalText = if (dark) 0xFFAEB4BE.toInt() else 0xFF5A5A5E.toInt()
        val icon = Expression.match(get("subclass"), literal("florist"), get("subclass"), literal("furniture"), get("subclass"), get("class"))
        val ours = Expression.any(
            eq(get("class"), literal("fuel")), eq(get("class"), literal("cafe")),
            eq(get("class"), literal("running")), eq(get("subclass"), literal("running")),
        )
        val point = Expression.any(eq(Expression.geometryType(), literal("Point")), eq(Expression.geometryType(), literal("MultiPoint")))
        listOf(Triple(1, 7, 15f), Triple(7, 20, 16f), Triple(20, 1_000, 17f)).forEach { (from, to, zoom) ->
            s.addLayer(SymbolLayer("$GENERAL-$from", TILES).withSourceLayer("poi").withProperties(
                PropertyFactory.iconImage(icon),
                PropertyFactory.iconSize(0.9f),
                PropertyFactory.textField(coalesce(get("name"), literal(""))),
                *label(PropertyFactory.textColor(generalText), PropertyFactory.textSize(12f)),
            ).apply {
                minZoom = zoom
                setFilter(Expression.all(point, Expression.gte(get("rank"), literal(from)), Expression.lt(get("rank"), literal(to)), Expression.not(ours)))
            })
        }
        s.addLayer(SymbolLayer("$GENERAL-transit", TILES).withSourceLayer("poi").withProperties(
            PropertyFactory.iconImage(Expression.toString(get("class"))),
            PropertyFactory.iconSize(0.8f),
            PropertyFactory.textField(coalesce(get("name"), literal(""))),
            *label(PropertyFactory.textColor(generalText), PropertyFactory.textSize(12f)),
        ).apply {
            minZoom = 13f
            setFilter(Expression.any(eq(get("class"), literal("airport")), eq(get("class"), literal("bus")), eq(get("class"), literal("rail"))))
        })

        // SPBU: brand over its headline price ("Pertamina" / "Rp10.000"); station codes in names are left out.
        val hay = concat(literal(" "), downcase(coalesce(get("name"), literal(""))), literal(" "))
        val cases = ArrayList<Expression>()
        FuelBrands.needles.forEach { (brand, words) ->
            val line = literal(fuelLine(brand, prices))
            words.forEach { w -> cases += Expression.`in`(literal(w), hay); cases += line }
        }
        cases += literal(fuelLine(FuelBrands.DEFAULT, prices))
        s.addImage(FUEL_ICON, marker(context, R.drawable.ic_fuel, FUEL_COLOR, stroke))
        s.addLayer(SymbolLayer(FUEL, TILES).withSourceLayer("poi").withProperties(
            PropertyFactory.iconImage(FUEL_ICON),
            PropertyFactory.textField(Expression.switchCase(*cases.toTypedArray())),
            *label(),
        ).apply { minZoom = 13f; setFilter(eq(get("class"), literal("fuel"))) })

        // Jogging tracks: running tracks (OSM leisure=track, OpenMapTiles landuse "track") outlined in the jogging
        // colour under the labels, with the jogging marker on the track and on running points.
        val jogOutline = org.maplibre.android.style.layers.LineLayer(JOG_LINE, TILES).withSourceLayer("landuse").withProperties(
            PropertyFactory.lineColor(JOG_COLOR),
            PropertyFactory.lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(14, 1.5f), Expression.stop(18, 4f))),
            PropertyFactory.lineOpacity(0.85f),
        ).apply { minZoom = 13f; setFilter(eq(get("class"), literal("track"))) }
        val firstLabel = s.layers.firstOrNull { it is SymbolLayer }?.id
        if (firstLabel != null) s.addLayerBelow(jogOutline, firstLabel) else s.addLayer(jogOutline)
        s.addImage(JOG_ICON, marker(context, R.drawable.ic_footprints, JOG_COLOR, stroke))
        s.addLayer(SymbolLayer(JOG, TILES).withSourceLayer("landuse").withProperties(
            PropertyFactory.iconImage(JOG_ICON),
            PropertyFactory.textField(literal("Jogging")),
            *label(),
        ).apply { minZoom = 14f; setFilter(eq(get("class"), literal("track"))) })
        s.addLayer(SymbolLayer("$JOG-poi", TILES).withSourceLayer("poi").withProperties(
            PropertyFactory.iconImage(JOG_ICON),
            PropertyFactory.textField(coalesce(get("name"), literal("Jogging"))),
            *label(),
        ).apply { minZoom = 14f; setFilter(Expression.any(eq(get("class"), literal("running")), eq(get("subclass"), literal("running")))) })

        // Coffee places (OpenMapTiles poi class "cafe": coffee shops, kopi stalls, tea shops), from street level.
        s.addImage(COFFEE_ICON, marker(context, R.drawable.ic_coffee, COFFEE_COLOR, stroke))
        s.addLayer(SymbolLayer(COFFEE, TILES).withSourceLayer("poi").withProperties(
            PropertyFactory.iconImage(COFFEE_ICON),
            PropertyFactory.textField(coalesce(get("name"), literal(""))),
            *label(),
        ).apply { minZoom = 15f; setFilter(eq(get("class"), literal("cafe"))) })

        s.addImage(REST_ICON, marker(context, R.drawable.ic_circle_parking, REST_COLOR, stroke, glyphScale = 0.7f))
        s.addSource(GeoJsonSource(REST_SOURCE))
        s.addLayer(SymbolLayer(REST, REST_SOURCE).withProperties(
            PropertyFactory.iconImage(REST_ICON),
            PropertyFactory.textField(get("name")),
            *label(),
        ).apply { minZoom = 9f })
    }

    /** "Pertamina" over "Rp10.000": the brand and its headline (first) price; the brand alone without prices. */
    private fun fuelLine(brand: String, prices: FuelPrices): String {
        val first = prices.brands[brand]?.firstOrNull() ?: return FuelBrands.displayName(brand)
        return "${FuelBrands.displayName(brand)}\n${FuelBrands.rupiah(first.rupiah)}"
    }

    fun setRestAreas(s: Style, places: List<RestAreas.Place>) {
        s.getSourceAs<GeoJsonSource>(REST_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(places.map { p ->
            Feature.fromGeometry(Point.fromLngLat(p.lng, p.lat)).apply { addStringProperty("name", p.name) }
        }))
    }

    /**
     * The one marker shape for every place: a small solid disc in the kind's colour, a thin edge in the map's
     * background so it separates from roads, and a white line glyph.
     */
    private fun marker(context: Context, icon: Int, color: Int, edge: Int, glyphScale: Float = 0.56f): Bitmap {
        val size = (context.resources.displayMetrics.density * 24).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = size / 2f
        p.color = edge; c.drawCircle(r, r, r, p)
        p.color = color; c.drawCircle(r, r, r - context.resources.displayMetrics.density * 1.5f, p)
        val g = (size * glyphScale).toInt()
        val i = ContextCompat.getDrawable(context, icon)!!.toBitmap(g, g)
        c.drawBitmap(i, (size - g) / 2f, (size - g) / 2f, null)
        return bmp
    }
}
