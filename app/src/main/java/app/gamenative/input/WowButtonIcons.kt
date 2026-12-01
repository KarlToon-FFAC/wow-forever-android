package app.gamenative.input

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.util.zip.GZIPInputStream

internal data class WowIcon(val key: String, val chinese: String, val english: String, val group: String, val page: Int, val tile: Int, val texture: String = key) {
    val category get() = when {
        key.startsWith("menu.") -> 1
        key.startsWith("equipment.") -> 3
        else -> 2
    }
    private val keywords = "$chinese $english $group $key $texture".lowercase()
    fun matches(terms: List<String>) = terms.all(keywords::contains)
}

object WowButtonIcons {
    private var base: Map<String, WowIcon>? = null
    private var index: Map<String, WowIcon>? = null
    private val pages = LruCache<Int, Bitmap>(2)
    private val tiles = LruCache<Int, Bitmap>(96)

    private fun readIndex(context: Context, filename: String): Map<String, WowIcon> {
        val input = context.assets.open("wowicons/$filename")
        val stream = if (filename == "equipment.bin") GZIPInputStream(input) else input
        return stream.bufferedReader().useLines { lines ->
            lines.map { line ->
                val f = line.split('\t')
                WowIcon(f[0], f[1], f[2], f[3], f[4].toInt(), f[5].toInt(), f.getOrElse(6) { f[0] })
            }.associateBy { it.key }
        }
    }

    private fun baseEntries(context: Context) = base ?: readIndex(context, "index.tsv").also { base = it }

    @Synchronized
    internal fun entries(context: Context): Map<String, WowIcon> = index ?:
        (baseEntries(context) + readIndex(context, "equipment.bin")).also { index = it }

    @JvmStatic
    @Synchronized
    fun bitmap(context: Context, key: String): Bitmap? {
        val catalog = if (key.startsWith("equipment.")) entries(context) else baseEntries(context)
        val item = catalog[key] ?: return null
        val tileId = (item.page shl 16) or item.tile
        tiles.get(tileId)?.let { return it }
        val sheet = pages.get(item.page) ?: context.assets.open("wowicons/${item.page}.webp").use {
            BitmapFactory.decodeStream(it)
        }?.also { pages.put(item.page, it) } ?: return null
        val columns = sheet.width / 64
        return Bitmap.createBitmap(sheet, item.tile % columns * 64, item.tile / columns * 64, 64, 64)
            .also { tiles.put(tileId, it) }
    }
}
