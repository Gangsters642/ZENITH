package com.zenith.assistant.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class NewsHeadline(
    val title: String,
    val source: String,
    val published: String,
    val link: String
)

object ZenithNewsAndKnowledgeEngine {

    private const val UA = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0 Mobile Safari/537.36"

    suspend fun fetchFreshNews(topic: String = "", category: String = "general"): Pair<String, JSONObject> = withContext(Dispatchers.IO) {
        val cleanTopic = topic.trim()
        val cat = category.trim().lowercase()
        val encoded = URLEncoder.encode(cleanTopic.ifEmpty { "Pakistan world latest news" }, "UTF-8")

        val feeds = mutableListOf<Pair<String, String>>()
        if (cleanTopic.isNotEmpty()) {
            feeds.add("Google News" to "https://news.google.com/rss/search?q=$encoded&hl=en-PK&gl=PK&ceid=PK:en")
            feeds.add("Google Global" to "https://news.google.com/rss/search?q=$encoded&hl=en-US&gl=US&ceid=US:en")
        } else {
            feeds.add("Google News PK" to "https://news.google.com/rss?hl=en-PK&gl=PK&ceid=PK:en")
            when (cat) {
                "tech", "technology", "ai" -> {
                    feeds.add("BBC Tech" to "https://feeds.bbci.co.uk/news/technology/rss.xml")
                    feeds.add("TechCrunch" to "https://techcrunch.com/feed/")
                }
                "sports", "cricket" -> {
                    feeds.add("Google Sports" to "https://news.google.com/rss/search?q=cricket+sports+latest&hl=en-PK&gl=PK&ceid=PK:en")
                    feeds.add("BBC Sport" to "https://feeds.bbci.co.uk/sport/rss.xml")
                }
                else -> {
                    feeds.add("BBC World" to "https://feeds.bbci.co.uk/news/world/rss.xml")
                    feeds.add("Al Jazeera" to "https://www.aljazeera.com/xml/rss/all.xml")
                }
            }
        }

        val allItems = coroutineScope {
            feeds.map { (srcName, url) ->
                async { parseRssFeed(url, srcName, limit = 5) }
            }.awaitAll().flatten()
        }

        val deduped = mutableListOf<NewsHeadline>()
        val seen = HashSet<String>()
        for (item in allItems) {
            val key = item.title.lowercase().take(48)
            if (key.isNotBlank() && seen.add(key)) {
                deduped.add(item)
                if (deduped.size >= 8) break
            }
        }

        val arr = JSONArray()
        deduped.forEach {
            arr.put(JSONObject().apply {
                put("title", it.title)
                put("source", it.source)
                put("published", it.published)
                put("link", it.link)
            })
        }

        val data = JSONObject().put("topic", cleanTopic.ifEmpty { cat }).put("count", deduped.size).put("headlines", arr)
        val summary = if (deduped.isEmpty()) {
            "Could not fetch live news right now (check internet connection)."
        } else {
            "Fresh headlines (${deduped.size}):\n" + deduped.joinToString("\n") { "- [${it.source}] ${it.title} (${it.published})" }
        }
        summary to data
    }

    suspend fun searchWikipedia(query: String): Pair<String, JSONObject> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext "Query cannot be empty." to JSONObject()

        val encoded = URLEncoder.encode(clean, "UTF-8")
        // 1. OpenSearch to resolve exact Wikipedia article title
        val openJson = httpGet("https://en.wikipedia.org/w/api.php?action=opensearch&search=$encoded&limit=3&format=json")
        val resolvedTitle = runCatching {
            val root = JSONArray(openJson)
            val titles = root.optJSONArray(1)
            if (titles != null && titles.length() > 0) titles.optString(0) else clean
        }.getOrDefault(clean)

        // 2. REST v1 Summary API for clean encyclopedia extract
        val titleEnc = URLEncoder.encode(resolvedTitle.replace(" ", "_"), "UTF-8")
        val summaryBody = httpGet("https://en.wikipedia.org/api/rest_v1/page/summary/$titleEnc")
        val obj = runCatching { JSONObject(summaryBody) }.getOrNull()
        val extract = obj?.optString("extract")?.trim().orEmpty()
        val pageUrl = obj?.optJSONObject("content_urls")?.optJSONObject("desktop")?.optString("page").orEmpty()

        val data = JSONObject().apply {
            put("title", obj?.optString("title").orEmpty().ifBlank { resolvedTitle })
            put("extract", extract)
            put("url", pageUrl)
        }
        val msg = if (extract.isNotBlank()) {
            "Wikipedia (${data.optString("title")}): ${extract.take(1200)}"
        } else {
            "No Wikipedia summary found for \"$clean\". Try web_search instead."
        }
        msg to data
    }

    private fun parseRssFeed(feedUrl: String, defaultSource: String, limit: Int): List<NewsHeadline> {
        val xml = httpGet(feedUrl)
        if (xml.isBlank()) return emptyList()
        val out = mutableListOf<NewsHeadline>()
        val itemRegex = Regex("<item>([\\s\\S]*?)</item>", RegexOption.IGNORE_CASE)
        val titleRegex = Regex("<title>(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?<\\/title>", RegexOption.IGNORE_CASE)
        val linkRegex = Regex("<link>([\\s\\S]*?)<\\/link>", RegexOption.IGNORE_CASE)
        val dateRegex = Regex("<pubDate>([\\s\\S]*?)<\\/pubDate>", RegexOption.IGNORE_CASE)
        val srcRegex = Regex("<source[^>]*>([\\s\\S]*?)<\\/source>", RegexOption.IGNORE_CASE)

        for (match in itemRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val title = decodeHtml(titleRegex.find(block)?.groupValues?.get(1).orEmpty()).trim()
            val link = linkRegex.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            val pub = dateRegex.find(block)?.groupValues?.get(1)?.trim()?.take(22).orEmpty()
            val src = decodeHtml(srcRegex.find(block)?.groupValues?.get(1).orEmpty()).trim().ifEmpty { defaultSource }
            if (title.isNotBlank()) {
                out.add(NewsHeadline(title, src, pub, link))
                if (out.size >= limit) break
            }
        }
        return out
    }

    private fun httpGet(urlStr: String): String {
        return runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 7000
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "application/json, application/xml, text/xml, */*")
            }
            try {
                if (conn.responseCode in 200..299) {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } else ""
            } finally {
                conn.disconnect()
            }
        }.getOrDefault("")
    }

    private fun decodeHtml(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("<[^>]+>"), "")
            .replace(Regex("\\s+"), " ")
    }
}
