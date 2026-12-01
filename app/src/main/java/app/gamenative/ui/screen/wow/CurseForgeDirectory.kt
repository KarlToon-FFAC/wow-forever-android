package app.gamenative.ui.screen.wow

import android.content.Context
import app.gamenative.utils.Net
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber

/** Alternative online providers for devices on which the public CurseForge website is unavailable. */
internal object CurseForgeDirectory {
    enum class Provider(val label: String) {
        WEB("CurseForge"), CATALOGUE("instawow 目录"), WAGO("Wago 关联项目")
    }
    data class Page(val items: List<CurseForgeSource.IndexEntry>, val pages: Int, val provider: Provider)

    private const val PAGE_SIZE = 20
    private const val FRESH_MS = 12 * 60 * 60 * 1000L
    private const val CATALOGUE = "base-catalogue-v8.compact.json"
    private val endpoints = listOf(
        "https://cdn.jsdelivr.net/gh/layday/instawow-data@data/$CATALOGUE",
        "https://raw.githubusercontent.com/layday/instawow-data/data/$CATALOGUE",
    )
    private val directoryClient by lazy { Net.http.newBuilder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build() }
    private val lock = Mutex()
    private var memory = emptyList<CurseForgeSource.IndexEntry>()
    private var expiresAt = 0L

    suspend fun search(context: Context, term: String, page: Int, previous: Provider?): Page = withContext(Dispatchers.IO) {
        if (previous == null || previous == Provider.WEB) {
            try {
                val result = CurseForgeWeb.search(term, page)
                return@withContext Page(result.entries, result.pages, Provider.WEB)
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: IOException) {
                if (previous != null) throw error
                Timber.w(error, "Using an independent WoW project directory")
            }
        }
        var cataloguePage: Page? = null
        if (previous != Provider.WAGO) {
            try {
                cataloguePage = pageOf(catalogue(context), term, page)
                if (cataloguePage.items.isNotEmpty() || previous != null) return@withContext cataloguePage
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: IOException) {
                if (previous != null) throw error
                Timber.w(error, "WoW catalogue unavailable, trying Wago")
            }
        }
        try {
            wago(term, page)
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: IOException) { cataloguePage ?: throw error }
    }

    private suspend fun catalogue(context: Context): List<CurseForgeSource.IndexEntry> = lock.withLock {
        val now = System.currentTimeMillis()
        if (memory.isNotEmpty() && now < expiresAt) return@withLock memory
        val file = File(context.cacheDir, CATALOGUE)
        fun cached(): List<CurseForgeSource.IndexEntry>? = if (!file.isFile) null else
            runCatching { parseCatalogue(file.readText()) }.getOrNull()
        if (now - file.lastModified() in 0 until FRESH_MS) cached()?.let {
            memory = it
            expiresAt = file.lastModified() + FRESH_MS
            return@withLock it
        }
        var last: IOException? = null
        for (url in endpoints) {
            try {
                val request = Request.Builder().url(url).build()
                val raw = directoryClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("目录 HTTP ${response.code}")
                    response.body?.string() ?: throw IOException("在线目录为空")
                }
                val parsed = parseCatalogue(raw)
                val temp = File.createTempFile("catalogue-", ".tmp", context.cacheDir)
                try {
                    temp.writeText(raw)
                    temp.renameTo(file)
                } catch (e: IOException) { Timber.w(e, "Could not cache WoW catalogue") }
                finally { temp.delete() }
                memory = parsed
                expiresAt = now + FRESH_MS
                return@withLock parsed
            } catch (e: IOException) { last = e }
        }
        memory = memory.ifEmpty { cached().orEmpty() }
        if (memory.isEmpty()) throw last ?: IOException("在线目录不可用")
        expiresAt = now + 5 * 60_000L
        memory
    }

    internal fun parseCatalogue(raw: String): List<CurseForgeSource.IndexEntry> {
        val json = try { JSONObject(raw) } catch (e: org.json.JSONException) { throw IOException("目录格式无效", e) }
        val entries = json.optJSONArray("entries") ?: throw IOException("缺少项目列表")
        if (json.optInt("version") != 8) throw IOException("不支持的目录版本")
        val projects = buildList {
            for (i in 0 until entries.length()) {
                val row = entries.optJSONObject(i) ?: continue
                if (row.optString("source") != "curse") continue
                val id = row.optLong("id")
                val slug = row.optString("slug")
                val name = row.optString("name")
                if (id <= 0 || name.isBlank() || CurseForgeSource.parseInput(row.optString("url"))?.path != "wow/addons/$slug") continue
                val flavors = row.optJSONArray("game_flavours")
                val labels = (0 until (flavors?.length() ?: 0)).map { index ->
                    when (val flavor = flavors!!.getString(index)) {
                        "forever_classic" -> "Forever"
                        "mainline" -> "Retail"
                        "vanilla_classic" -> "Classic"
                        else -> flavor.replace('_', ' ')
                    }
                }
                add(CurseForgeSource.IndexEntry(id, slug, name, "", flavors = labels, updatedAt = row.optString("last_updated")))
            }
        }
        if (projects.isEmpty()) throw IOException("目录中没有魔兽 CurseForge 项目")
        return projects
    }

    private fun normalized(s: String) = s.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)

    internal fun pageOf(entries: List<CurseForgeSource.IndexEntry>, term: String, page: Int): Page {
        val q = normalized(term)
        val ranked = if (q.isEmpty()) entries else entries.mapNotNull { entry ->
            val title = normalized(entry.title)
            val slug = normalized(entry.slug)
            val score = when {
                title == q || slug == q || entry.id.toString() == q -> 0
                title.startsWith(q) || slug.startsWith(q) -> 1
                q in title || q in slug -> 2
                else -> return@mapNotNull null
            }
            score to entry
        }.sortedBy { it.first }.map { it.second }
        return Page(ranked.drop((page - 1) * PAGE_SIZE).take(PAGE_SIZE),
            ((ranked.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1), Provider.CATALOGUE)
    }

    private suspend fun wago(term: String, page: Int): Page = coroutineScope {
        val result = WagoAddonSource.search(term, page)
        val semaphore = Semaphore(4)
        val rows = result.results.map { hit -> async {
            semaphore.withPermit {
                try {
                    val addon = WagoAddonSource.addon(hit.slug)
                    val ref = CurseForgeSource.parseInput(addon.website)
                    if (!CurseForgeSource.isDirectQuery(addon.website) || ref == null) null
                    else CurseForgeSource.IndexEntry(0, ref.path.substringAfterLast('/'), addon.name, addon.summary, addon.author)
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: IOException) { null }
            }
        } }.awaitAll().filterNotNull().distinctBy { it.slug }
        Page(rows, result.lastPage.coerceAtLeast(1), Provider.WAGO)
    }
}
