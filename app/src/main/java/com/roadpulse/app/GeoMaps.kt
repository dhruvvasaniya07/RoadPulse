package com.roadpulse.app

import android.content.Context
import android.graphics.drawable.Drawable
import kotlinx.coroutines.*
import org.json.JSONObject
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.modules.*
import org.osmdroid.tileprovider.tilesource.*
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import java.util.concurrent.atomic.AtomicBoolean

internal val bright = XYTileSource("RoadPulseBright",0,19,256,".png",arrayOf("https://maps.geoapify.com/v1/tile/osm-bright/"))
internal val nightTiles = XYTileSource("RoadPulseDarkMatter",0,19,256,".png",arrayOf("https://maps.geoapify.com/v1/tile/dark-matter/"))
internal class PilotTiles(ctx: Context): MapTileProviderBasic(ctx,TileSourceFactory.MAPNIK) {
    var onFailure: (() -> Unit)? = null
    private val failed = AtomicBoolean()
    override fun createDownloaderProvider(network: INetworkAvailablityCheck, source: ITileSource): MapTileDownloader {
        return super.createDownloaderProvider(network,source).apply {
            setTileDownloader(object: TileDownloader() {
                override fun downloadTile(index: Long, redirects: Int, url: String, cache: IFilesystemCache?, style: OnlineTileSourceBase): Drawable? {
                    if (style !== bright && style !== nightTiles) return super.downloadTile(index,redirects,url,cache,style)
                    if (failed.get()) return null
                    return try {
                        val bytes = Api.mapData("tile","theme" to (if(style===nightTiles) "dark" else "light"),"z" to MapTileIndex.getZoom(index).toString(),
                            "x" to MapTileIndex.getX(index).toString(),"y" to MapTileIndex.getY(index).toString())
                        val drawable = requireNotNull(style.getDrawable(bytes.inputStream()))
                        cache?.saveFile(style,index,bytes.inputStream(),System.currentTimeMillis()+86400000L)
                        drawable
                    } catch (_: Exception) {
                        if (failed.compareAndSet(false,true)) onFailure?.invoke()
                        null
                    }
                }
            })
        }
    }
}
internal data class Place(val name: String, val point: NavPoint)
internal suspend fun findPlaces(q:String) = withContext(Dispatchers.IO) {
    val results=JSONObject(String(Api.mapData("search","q" to q))).getJSONArray("places")
    List(results.length()) { i ->
        val p=results.getJSONObject(i)
        Place(p.getString("name"),NavPoint(p.getDouble("lat"),p.getDouble("lon")))
    }
}
internal suspend fun primaryRoute(a:NavPoint,b:NavPoint) = withContext(Dispatchers.IO) {
    val data=JSONObject(String(Api.mapData("route","a" to a.lat.toString(),"b" to a.lon.toString(),
        "c" to b.lat.toString(),"d" to b.lon.toString(),"traffic" to "approximated")))
    val path=data.getJSONArray("path")
    val line=RouteLine(List(path.length()) { i ->
        val pair=path.getJSONArray(i)
        NavPoint(pair.getDouble(1),pair.getDouble(0))
    })
    require(line.lengths.last()>0)
    val turns=data.getJSONArray("turns")
    Guide(line,List(turns.length()) { i ->
        val step=turns.getJSONArray(i)
        line.lengths[step.getInt(0)] to step.getString(1)
    } + (line.lengths.last() to "Destination"), data.getDouble("seconds"),data.optString("traffic")=="approximated")
}
