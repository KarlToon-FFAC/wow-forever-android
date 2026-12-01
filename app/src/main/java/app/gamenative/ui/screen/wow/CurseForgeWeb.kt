package app.gamenative.ui.screen.wow

import app.gamenative.utils.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.URLEncoder

/** Read the public catalogue and release lists from the same pages the user can open in a browser. */
internal object CurseForgeWeb {
    private const val BASE = "https://www.curseforge.com"
    private const val PAGE_SIZE = 20
    data class Search(val entries: List<CurseForgeSource.IndexEntry>, val pages: Int)
    data class Releases(val project: CurseForgeSource.Project, val files: List<CurseForgeSource.ProjectFile>, val pages: Int, val source: String = "CurseForge")

    suspend fun search(query: String, page: Int): Search = withContext(Dispatchers.IO) {
        val term = URLEncoder.encode(query, "UTF-8")
        parseSearch(get("$BASE/wow/search?page=$page&pageSize=$PAGE_SIZE&class=addons&search=$term&sortBy=relevancy"))
    }

    suspend fun project(input: String, version: String): CurseForgeSource.Project = withContext(Dispatchers.IO) {
        val path = pathFor(input)
        parseProject(get("$BASE/$path"), version).project
    }

    suspend fun releases(input: String, version: String, page: Int): Releases = withContext(Dispatchers.IO) {
        val path = pathFor(input)
        val slug = if (path.startsWith("projects/")) project(input, version).slug else path.substringAfterLast('/')
        parseProject(get("$BASE/wow/addons/$slug/files/all?page=$page&pageSize=$PAGE_SIZE&showAlphaFiles=show"), version, true)
    }

    suspend fun exactFile(input: String, version: String, id: Long): CurseForgeSource.Project = withContext(Dispatchers.IO) {
        val path = pathFor(input)
        val html = get("$BASE/$path/files/$id")
        val listing = parseProject(html, version, exactId = id)
        if (listing.project.slug != path.substringAfterLast('/')) throw IOException("文件所属项目不匹配")
        listing.project.copy(file = listing.files.singleOrNull() ?: throw IOException("此文件不可下载：$id"))
    }

    private fun pathFor(input: String): String {
        val last = CurseForgeSource.parseInput(input)?.path?.substringAfterLast('/') ?: throw IOException("无法识别项目名称或链接")
        return if (last.all(Char::isDigit)) "projects/$last" else "wow/addons/$last"
    }

    @Volatile private var deniedUntilNanos = 0L
    private val pageClient by lazy { Net.http.newBuilder().callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).build() }

    private fun get(url: String): String {
        if (deniedUntilNanos != 0L && System.nanoTime() - deniedUntilNanos < 0L) throw IOException("CurseForge HTTP 403")
        return pageClient.newCall(Request.Builder().url(url)
            .header("Accept", "text/html").header("User-Agent", "WoWForeverAndroid/2.4").build()).execute().use {
            if (it.code == 403) deniedUntilNanos = System.nanoTime() + 10L * 60 * 1_000_000_000
            if (!it.isSuccessful) throw IOException("CurseForge HTTP ${it.code}")
            it.body?.string() ?: throw IOException("CurseForge 页面为空")
        }
    }

    // Flight frames may be split between scripts. Decode the string data without executing page scripts.
    private fun records(html: String, visit: (JSONObject) -> Unit) {
        val marker = "self.__next_f.push("
        val frames = StringBuilder()
        var pos = 0
        while (true) {
            val start = html.indexOf(marker, pos)
            if (start < 0) break
            val end = html.indexOf("</script>", start)
            if (end < 0) break
            val block = html.substring(start + marker.length, end)
            if (block.startsWith("[1,")) {
                val frame = runCatching { JSONTokener(block).nextValue() as? JSONArray }.getOrNull()
                if (frame != null && frame.opt(1) is String) frames.append(frame.getString(1))
            }
            pos = end + 9
        }
        fun walk(value: Any?) {
            when (value) {
                is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i))
                is JSONObject -> {
                    visit(value)
                    value.keys().forEach { walk(value.opt(it)) }
                }
            }
        }
        frames.lineSequence().forEach { line ->
            val data = line.substringAfter(':', "")
            if (data.startsWith('[') || data.startsWith('{')) {
                walk(runCatching { JSONTokener(data).nextValue() }.getOrNull())
            }
        }
    }

    internal fun parseSearch(html: String): Search {
        var pages: Int? = null
        var list: JSONArray? = null
        var empty = false
        records(html) { item ->
            if (item.optString("gameSlug") == "wow") {
                if (item.has("hasResults")) {
                    empty = !item.optBoolean("hasResults")
                    pages = item.optInt("totalPages", 1).coerceAtLeast(1)
                }
                item.optJSONArray("tileProjects")?.let { list = it }
            }
        }
        if (list == null && !empty) throw IOException("CurseForge 未返回搜索列表")
        val results = list.objects().filter { it.optJSONObject("classCategory")?.optString("slug") == "addons" }.map {
            CurseForgeSource.IndexEntry(it.getLong("id"), it.getString("slug"), it.getString("name"),
                it.optString("summary"), it.optJSONObject("author")?.optString("name").orEmpty(),
                it.optJSONArray("flavorNames").strings(), it.optString("updateDate"))
        }
        return Search(results, pages ?: 1)
    }

    internal fun parseProject(html: String, version: String, filePage: Boolean = false, exactId: Long? = null): Releases {
        var exact: JSONObject? = null
        var raw: JSONObject? = null
        var list: JSONArray? = null
        var pages = 1
        records(html) { item ->
            if (exactId != null) item.optJSONObject("file")?.takeIf { it.optLong("id") == exactId }?.let { exact = it }
            if (item.optInt("gameId") == 1 && item.has("mainFile") &&
                item.optJSONObject("classCategory")?.optString("slug") == "addons") raw = item
            if (item.has("files") && item.has("pagination")) {
                list = item.optJSONArray("files")
                pages = item.optJSONObject("pagination")?.optInt("totalPages", 1) ?: 1
            }
        }
        val meta = raw ?: throw IOException("CurseForge 未返回魔兽插件项目信息")
        val listed = if (filePage) list ?: throw IOException("CurseForge 未返回文件列表") else null
        val versions = buildList {
            meta.optJSONObject("mainFile")?.let { add(it) }
            meta.optJSONArray("latestFiles").objects().forEach { group -> addAll(group.optJSONArray("files").objects()) }
        }
        val downloadable = !meta.optBoolean("isPremium") && meta.optInt("downloadAvailability", 1) == 1
        fun parse(items: List<JSONObject>) = if (downloadable) items.mapNotNull(::file).distinctBy { it.id } else emptyList()
        val latest = parse(versions)
        val best = latest.filter { it.matchesForever(version) }.sortedWith(
            compareBy<CurseForgeSource.ProjectFile> { it.type != "release" }.thenByDescending { it.id }).firstOrNull()
        val project = CurseForgeSource.Project(meta.getLong("id"), meta.getString("slug"), meta.getString("name"),
            meta.optString("summary"), meta.optJSONObject("author")?.optString("name").orEmpty(), best)
        return Releases(project, when { exactId != null -> parse(listOfNotNull(exact)); listed != null -> parse(listed.objects()); else -> latest }, pages)
    }

    private fun file(raw: JSONObject): CurseForgeSource.ProjectFile? {
        if (raw.optBoolean("isEarlyAccess") || raw.optBoolean("isAdditionalFile")) return null
        val name = raw.optString("fileName")
        val id = raw.optLong("id")
        if (id <= 0 || !name.endsWith(".zip", true) || '/' in name || '\\' in name) return null
        val flavors = raw.optJSONArray("flavors").objects().map { it.optString("name") }.filter(String::isNotBlank)
        return CurseForgeSource.ProjectFile(id, name, raw.optString("displayName", name), when (raw.optInt("releaseType")) {
            1 -> "release"; 2 -> "beta"; 3 -> "alpha"; else -> "unknown"
        }, raw.optLong("fileLength", -1), raw.optJSONArray("gameVersions").strings(), raw.optString("dateCreated"), flavors)
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else
        (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else
        (0 until length()).mapNotNull { opt(it) as? String }
}
