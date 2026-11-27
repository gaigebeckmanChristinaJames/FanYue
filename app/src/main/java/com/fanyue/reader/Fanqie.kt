package com.fanyue.reader

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

data class SearchItem(val bookId: String, val name: String, val author: String, val cover: String, val intro: String)
data class Chapter(val id: String, val title: String)
data class BookDetail(
    val bookId: String, val name: String, val author: String, val cover: String,
    val intro: String, val chapters: List<Chapter>
)
data class ChapterContent(val html: String, val fontUrl: String?, val locked: Boolean = false)

object Fanqie {
    /** 登录后写入的 Cookie，所有请求自动携带 */
    @Volatile var cookie: String = ""
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36"

    /** 番茄客户端 UA（移动端接口按它放行） */
    const val APP_UA = "com.dragon.read/9050 (Linux; U; Android 13; zh_CN; Pixel 7; Build/TQ3A.230901.001)"
    private const val APP_BASE = "https://api5-normal-lf.fqnovel.com"

    suspend fun apiGet(url: String, referer: String = "https://novel.snssdk.com/"): String =
        withContext(Dispatchers.IO) {
            val b = Request.Builder().url(url)
                .header("User-Agent", APP_UA)
                .header("Referer", referer)
                .header("Accept", "application/json")
            if (cookie.isNotBlank()) b.header("Cookie", cookie)
            client.newCall(b.get().build()).execute().use { it.body?.string().orEmpty() }
        }

    suspend fun get(url: String, referer: String = "https://fanqienovel.com/"): String =
        withContext(Dispatchers.IO) {
            val b = Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Referer", referer)
                .header("Accept-Language", "zh-CN,zh;q=0.9")
            if (cookie.isNotBlank()) b.header("Cookie", cookie)
            val req = b.get().build()
            client.newCall(req).execute().use { resp ->
                resp.body?.string().orEmpty()
            }
        }

    suspend fun getBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url).header("User-Agent", UA)
        if (cookie.isNotBlank()) b.header("Cookie", cookie)
        val req = b.get().build()
        client.newCall(req).execute().use { it.body?.bytes() ?: ByteArray(0) }
    }

    /** 搜索：先试官方搜索 API，失败返回空列表（由调用方提示） */
    suspend fun search(q: String): List<SearchItem> {
        val enc = java.net.URLEncoder.encode(q, "UTF-8")
        // 1) 移动端搜索接口（现状可用，返回真实书库数据）
        val appUrl = "https://novel.snssdk.com/api/novel/channel/homepage/search/search/v1/" +
            "?aid=1967&q=$enc&version_code=9050&version_name=9.0.5"
        val appBody = runCatching { apiGet(appUrl) }.getOrDefault("")
        if (appBody.isNotBlank()) {
            runCatching {
                val arr = JSONObject(appBody).optJSONObject("data")?.optJSONArray("ret_data")
                if (arr != null && arr.length() > 0) {
                    val out = ArrayList<SearchItem>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val id = o.optString("book_id")
                        if (id.isBlank()) continue
                        out.add(
                            SearchItem(
                                id,
                                o.optString("title"),
                                o.optString("author"),
                                o.optString("thumb_url").replace("\\u002F", "/"),
                                buildIntro(o.optString("abstract"), o.optString("score"), o.optString("category"))
                            )
                        )
                    }
                    if (out.isNotEmpty()) return out
                }
            }
        }
        val urls = listOf(
            "https://fanqienovel.com/api/author/search/search_book/v1?filter=127&query=$enc&query_type=0&page_count=20&page_index=0",
            "https://fanqienovel.com/api/author/search/search_book/v1?query=$enc&page_count=20&page_index=0"
        )
        for (u in urls) {
            val body = get(u)
            if (body.isBlank()) continue
            runCatching {
                val json = JSONObject(body)
                val arr = json.optJSONObject("data")?.optJSONArray("book_list")
                    ?: json.optJSONObject("data")?.optJSONArray("search_book_data_list")
                    ?: json.optJSONArray("book_list")
                if (arr != null) return parseSearchArray(arr)
            }
        }
        // 兜底：直接拿书籍页的搜索路由（部分节点返回 HTML）
        val html = get("https://fanqienovel.com/search/$enc")
        val ids = Regex("/page/(\\d{15,})").findAll(html).map { it.groupValues[1] }.distinct().take(20).toList()
        return ids.map { id ->
            runCatching { detail(id) }.getOrNull()?.let {
                SearchItem(it.bookId, it.name, it.author, it.cover, it.intro)
            }
        }.filterNotNull()
    }

    private fun buildIntro(abstract: String, score: String, category: String): String {
        val head = listOfNotNull(
            score.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" },
            category.takeIf { it.isNotBlank() }
        ).joinToString(" · ")
        return if (head.isBlank()) abstract else "$head\n$abstract"
    }

    /** 用 Cookie 查账号信息，失败返回 null */
    suspend fun userInfo(): String? {
        if (cookie.isBlank()) return null
        val body = runCatching { apiGet("$APP_BASE/api/user/info/v2/reading/user/basic_info/get/v?aid=1967") }
            .getOrDefault("")
        if (body.isBlank()) return null
        return runCatching {
            val d = JSONObject(body).optJSONObject("data")
            d?.optString("user_name")?.ifBlank { null }
                ?: d?.optString("name")?.ifBlank { null }
        }.getOrNull()
    }

    private fun parseSearchArray(arr: JSONArray): List<SearchItem> {
        val out = ArrayList<SearchItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("book_id").ifBlank { o.optString("bookId") }
            if (id.isBlank()) continue
            out.add(
                SearchItem(
                    bookId = id,
                    name = o.optString("book_name").ifBlank { o.optString("bookName") },
                    author = o.optString("author").ifBlank { o.optString("author_name") },
                    cover = o.optString("thumb_url").ifBlank { o.optString("thumbUrl") },
                    intro = o.optString("abstract").ifBlank { o.optString("book_abstract") }
                )
            )
        }
        return out
    }

    data class RankBook(
        val bookId: String, val name: String, val author: String, val cover: String,
        val score: String, val category: String, val words: String, val chapters: Int
    )

    /** 书城榜单：/reading/bookapi/bookmall/tab/v → 推荐 tab → 排行榜 cell → 4 个子榜 */
    suspend fun ranks(): List<Pair<String, List<RankBook>>> {
        val body = apiGet("$APP_BASE/reading/bookapi/bookmall/tab/v?aid=1967&version_code=9050&version_name=9.0.5")
        if (body.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(body).optJSONObject("data") ?: return emptyList()
            val tabs = root.optJSONArray("tab_item") ?: return emptyList()
            val out = ArrayList<Pair<String, List<RankBook>>>()
            for (t in 0 until tabs.length()) {
                val cells = tabs.getJSONObject(t).optJSONArray("cell_data") ?: continue
                for (ci in 0 until cells.length()) {
                    val cell = cells.getJSONObject(ci)
                    if (cell.optString("cell_name") != "排行榜") continue
                    val subs = cell.optJSONArray("cell_data") ?: continue
                    for (si in 0 until subs.length()) {
                        val sub = subs.getJSONObject(si)
                        val books = sub.optJSONArray("book_data") ?: continue
                        val list = ArrayList<RankBook>()
                        for (bi in 0 until books.length()) {
                            val b = books.getJSONObject(bi)
                            val id = b.optString("book_id")
                            if (id.isBlank()) continue
                            list.add(
                                RankBook(
                                    id,
                                    b.optString("book_name"),
                                    b.optString("author"),
                                    b.optString("thumb_url"),
                                    b.optString("score"),
                                    b.optString("category"),
                                    formatWordCount(b.optLong("word_number")),
                                    b.optInt("chapter_number")
                                )
                            )
                        }
                        if (list.isNotEmpty()) out.add(sub.optString("cell_name") to list)
                    }
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun formatWordCount(n: Long): String = when {
        n <= 0 -> ""
        n >= 10000 -> String.format("%.1f 万字", n / 10000.0)
        else -> "$n 字"
    }

    /** 书籍详情 + 目录：抓 /page/<id> 页面 */
    suspend fun detail(bookId: String): BookDetail {
        val html = get("https://fanqienovel.com/page/$bookId")
        val doc = Jsoup.parse(html)
        val titleTag = doc.title().substringBefore("完整版").substringBefore("在线免费阅读").trim()
        val name = Regex("\"bookName\":\"(.*?)\"").find(html)?.groupValues?.get(1)
            ?.replace("\\u002F", "/") ?: titleTag
        val author = Regex("\"author\":\\[\\{\"@type\":\"Person\",\"name\":\"(.*?)\"").find(html)?.groupValues?.get(1)
            ?: Regex("\"authorName\":\"(.*?)\"").find(html)?.groupValues?.get(1) ?: ""
        val cover = Regex("\"thumbUrl\":\"(.*?)\"").find(html)?.groupValues?.get(1)
            ?.replace("\\u002F", "/") ?: ""
        val intro = Regex("\"abstract\":\"(.*?)\"").find(html)?.groupValues?.get(1)
            ?.replace("\\n", "\n")?.replace("\\u002F", "/") ?: ""

        val chapters = ArrayList<Chapter>()
        val seen = HashSet<String>()
        val links = doc.select("a[href^=/reader/]")
        for (a in links) {
            val id = Regex("/reader/(\\d{8,})").find(a.attr("href"))?.groupValues?.get(1) ?: continue
            if (!seen.add(id)) continue
            val t = a.text().trim().ifBlank { "第 ${chapters.size + 1} 章" }
            chapters.add(Chapter(id, t))
        }
        if (chapters.isEmpty()) {
            // 页面用 json 内嵌目录时兜底
            val m = Regex("/reader/(\\d{8,})").findAll(html)
            for (r in m) {
                val id = r.groupValues[1]
                if (seen.add(id)) chapters.add(Chapter(id, "第 ${chapters.size + 1} 章"))
            }
        }
        return BookDetail(bookId, name, author, cover, intro, chapters)
    }

    /** 正文：优先纯文本接口，失败回退 reader 页（带字体混淆） */
    suspend fun chapter(itemId: String): ChapterContent {
        val api = "https://novel.snssdk.com/api/novel/book/reader/full/v1/" +
            "?device_platform=android&parent_enterfrom=novel_channel_search.tab.&aid=2329" +
            "&platform_id=1&group_id=$itemId&item_id=$itemId"
        val apiBody = runCatching { get(api) }.getOrDefault("")
        if (apiBody.isNotBlank()) {
            val c = runCatching {
                JSONObject(apiBody).optJSONObject("data")?.optString("content")
            }.getOrNull()
            if (!c.isNullOrBlank()) return ChapterContent(c, null, false)
        }

        val html = get("https://fanqienovel.com/reader/$itemId")
        val fontUrl = Regex("src:url\\((https://[^)]+\\.woff2)\\)").find(html)?.groupValues?.get(1)
            ?: Regex("src:url\\((https://[^)]+)\\)").find(html)?.groupValues?.get(1)
        val content = Regex("\"content\":\"(.*?)\",\"uid\"", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1)
            ?: Regex("\"content\":\"(.*?)\",", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)
        val decoded = content?.let { unescapeJson(it) }.orEmpty()
        val locked = Regex("\"isChapterLock\":true").containsMatchIn(html)
        val body = if (decoded.isBlank()) {
            val doc = Jsoup.parse(html)
            doc.selectFirst("article, .muye-reader-content, div[class*=content]")?.html().orEmpty()
        } else decoded
        val finalBody = if (locked && body.length < 1200) {
            "<div style=\"margin:0 0 14px 0;padding:10px 12px;border-radius:10px;background:#FFF4D6;color:#8A6100;font-size:12px;line-height:1.5\">" +
                "⚠ 本章为付费/锁定章节，网页端只给出预览片段（约 ${body.length} 字）。完整内容需在番茄客户端内阅读。</div>" + body
        } else body
        return ChapterContent(finalBody, fontUrl, locked)
    }

    fun hasObfuscation(html: String): Boolean = html.any { it.code in 0xE000..0xF8FF }

    private fun unescapeJson(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'u' -> {
                        if (i + 5 < s.length) {
                            runCatching { sb.append(s.substring(i + 2, i + 6).toInt(16).toChar()) }
                            i += 6
                            continue
                        }
                    }
                    'n' -> { sb.append('\n'); i += 2; continue }
                    't' -> { sb.append('\t'); i += 2; continue }
                    '"' -> { sb.append('"'); i += 2; continue }
                    '\\' -> { sb.append('\\'); i += 2; continue }
                    '/' -> { sb.append('/'); i += 2; continue }
                    else -> { sb.append(n); i += 2; continue }
                }
            }
            sb.append(c); i++
        }
        return sb.toString()
    }

    /** 网络自检，返回可读报告 */
    suspend fun diagnose(ctx: Context): String {
        val sb = StringBuilder()
        runCatching {
            val page = get("https://fanqienovel.com/page/7143038691944959011")
            sb.append("书籍页 /page: ").append(if (page.length > 1000) "OK (${page.length} 字节)" else "空/异常 (${page.length})").append('\n')
            val d = detail("7143038691944959011")
            sb.append("目录解析: ").append(if (d.chapters.size > 10) "OK (${d.chapters.size} 章)" else "只解析到 ${d.chapters.size} 章").append('\n')
            if (d.chapters.isNotEmpty()) {
                val c = chapter(d.chapters.first().id)
                val plain = c.fontUrl == null
                sb.append("正文: ").append(if (c.html.length > 50) "OK (${c.html.length} 字节, " + (if (plain) "明文" else "字体混淆，已取字体") + ")" else "空 (${c.html.length})").append('\n')
                if (!plain) sb.append("字体: ").append(c.fontUrl ?: "未取到").append('\n')
            }
            val s = search("剑来")
            sb.append("搜索: ").append(if (s.isNotEmpty()) "OK (${s.size} 条)" else "无结果（可能被限流/需登录）").append('\n')
        }.onFailure { sb.append("诊断异常: ").append(it.message).append('\n') }
        sb.append("登录态: ").append(if (cookie.isNotBlank()) "已带 Cookie (${cookie.length} 字符)" else "未登录").append('\n')
        sb.append("网络: ").append(Network.state(ctx))
        return sb.toString()
    }
}

object Network {
    fun state(ctx: Context): String {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val net = cm.activeNetwork ?: return "无网络"
            val caps = cm.getNetworkCapabilities(net) ?: return "无网络"
            when {
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi 已连接"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动网络已连接"
                else -> "其他网络"
            }
        } catch (e: Exception) {
            "未知"
        }
    }
}
