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
 * labelled, SPBU with their brand's headline price and toll-road rest areas.
 */
object MapLayers {

    const val FUEL = "hu-fuel"
    const val REST = "hu-rest"
    private const val BUILDINGS = "hu-buildings-3d"
    private const val REST_SOURCE = "hu-rest-areas"
    private const val REST_ICON = "hu-rest-icon"
    private const val TILES = "openmaptiles"
    private val FONT = arrayOf("Noto Sans Bold")

    /** Buildings go under the style's labels; call before adding the route. */
    fun addBuildings(s: Style, dark: Boolean) {
        // Liberty ships its own 3D buildings; use one look in day and night.
        s.removeLayer("building-3d")
        val layer = FillExtrusionLayer(BUILDINGS, TILES).withSourceLayer("building").withProperties(
            PropertyFactory.fillExtrusionColor(if (dark) 0xFF2E3A50.toInt() else 0xFFDCD6CC.toInt()),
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
        val text = if (dark) 0xFFFFFFFF.toInt() else 0xFF1C1C1E.toInt()
        val halo = if (dark) 0xFF0B1626.toInt() else 0xFFFFFFFF.toInt()
        fun label(vararg extra: org.maplibre.android.style.layers.PropertyValue<*>) = arrayOf(
            PropertyFactory.textFont(FONT),
            PropertyFactory.textColor(text),
            PropertyFactory.textHaloColor(halo),
            PropertyFactory.textHaloWidth(1.6f),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
            PropertyFactory.textOffset(arrayOf(0f, 1.1f)),
            PropertyFactory.textMaxWidth(10f),
            PropertyFactory.textOptional(true),
            PropertyFactory.iconAllowOverlap(false),
            *extra,
        )

        // SPBU: name plus the brand's headline price ("Pertalite Rp10.000").
        val hay = concat(literal(" "), downcase(coalesce(get("name"), literal(""))), literal(" "))
        val cases = ArrayList<Expression>()
        FuelBrands.needles.forEach { (brand, words) ->
            val line = literal(FuelBrands.headline(prices.brands[brand]))
            words.forEach { w -> cases += Expression.`in`(literal(w), hay); cases += line }
        }
        cases += literal(FuelBrands.headline(prices.brands[FuelBrands.DEFAULT]))
        s.addLayer(SymbolLayer(FUEL, TILES).withSourceLayer("poi").withProperties(
            PropertyFactory.iconImage("fuel"),
            PropertyFactory.iconSize(1.7f),
            PropertyFactory.textField(concat(coalesce(get("name"), literal("SPBU")), literal("\n"), Expression.switchCase(*cases.toTypedArray()))),
            PropertyFactory.textSize(14f),
            *label(),
        ).apply { minZoom = 13f; setFilter(eq(get("class"), literal("fuel"))) })

        s.addImage(REST_ICON, restIcon(context))
        s.addSource(GeoJsonSource(REST_SOURCE))
        s.addLayer(SymbolLayer(REST, REST_SOURCE).withProperties(
            PropertyFactory.iconImage(REST_ICON),
            PropertyFactory.iconSize(1f),
            PropertyFactory.textField(get("name")),
            PropertyFactory.textSize(15f),
            *label(),
        ).apply { minZoom = 9f })
    }

    fun setRestAreas(s: Style, places: List<RestAreas.Place>) {
        s.getSourceAs<GeoJsonSource>(REST_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(places.map { p ->
            Feature.fromGeometry(Point.fromLngLat(p.lng, p.lat)).apply { addStringProperty("name", p.name) }
        }))
    }

    /** Green disc with a white "P", like a road sign for a rest area. */
    private fun restIcon(context: Context): Bitmap {
        val size = (context.resources.displayMetrics.density * 30).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFFFFFFF.toInt(); c.drawCircle(size / 2f, size / 2f, size / 2f, p)
        p.color = 0xFF1E8E3E.toInt(); c.drawCircle(size / 2f, size / 2f, size / 2f - size * 0.08f, p)
        val icon = ContextCompat.getDrawable(context, R.drawable.ic_circle_parking)!!.toBitmap((size * 0.62).toInt(), (size * 0.62).toInt())
        c.drawBitmap(icon, (size - icon.width) / 2f, (size - icon.height) / 2f, null)
        return bmp
    }
}
