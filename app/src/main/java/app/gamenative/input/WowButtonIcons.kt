package app.gamenative.input

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache

internal data class WowIcon(val key: String, val chinese: String, val english: String, val group: String, val page: Int, val tile: Int, val texture: String = key) {
    private val keywords = "$chinese $english $group $key $texture".lowercase()
    fun matches(terms: List<String>) = terms.all(keywords::contains)
}

object WowButtonIcons {
    private var index: Map<String, WowIcon>? = null
    private val pages = LruCache<Int, Bitmap>(2)
    private val tiles = LruCache<String, Bitmap>(96)

    @Synchronized
    internal fun entries(context: Context): Map<String, WowIcon> = index ?: context.assets.open("wowicons/index.tsv")
        .bufferedReader().useLines { lines ->
            lines.map { line ->
                val fields = line.split('\t')
                WowIcon(fields[0], fields[1], fields[2], fields[3], fields[4].toInt(), fields[5].toInt(), fields.getOrElse(6) { fields[0] })
            }.associateBy { it.key }
        }.also { index = it }

    @JvmStatic
    @Synchronized
    fun bitmap(context: Context, key: String): Bitmap? {
        tiles.get(key)?.let { return it }
        val item = entries(context)[key] ?: return null
        val sheet = pages.get(item.page) ?: context.assets.open("wowicons/${item.page}.webp").use {
            BitmapFactory.decodeStream(it)
        }?.also { pages.put(item.page, it) } ?: return null
        return Bitmap.createBitmap(sheet, item.tile % 4 * 64, item.tile / 4 * 64, 64, 64)
            .also { tiles.put(key, it) }
    }
}
