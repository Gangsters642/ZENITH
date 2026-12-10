package com.zenith.assistant.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

data class WebSearchHit(
    val title: String,
    val url: String,
    val domain: String,
    val snippet: String,
    val engine: String
)

class ZenithWebSearchEngine {

    suspend fun searchOpenWeb(query: String, maxResults: Int = 10): JSONObject = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        val limit = maxResults.coerceIn(3, 15)
        ZenithLiveAgentBus.startProgress("Live Web Search", "Searching web: \"$cleanQuery\"")

        val hits = mutableListOf<WebSearchHit>()

        // 1. Open-Web HTML Search (DuckDuckGo Lite — indexes millions of sites globally)
        ZenithLiveAgentBus.addStep("Scanning global web index...")
        hits += searchDuckDuckGoHtml(cleanQuery, limit)

        // 2. Live News RSS (Google News — real-time breaking news, sports, rates, weather)
        ZenithLiveAgentBus.addStep("Checking live news & updates...")
        hits += searchGoogleNewsRss(cleanQuery, 6)

        // 3. Knowledge Base (Wikipedia OpenSearch — encyclopedic facts)
        if (hits.size < limit) {
            ZenithLiveAgentBus.addStep("Cross-checking knowledge sources...")
            hits += searchWikipedia(cleanQuery, 4)
        }

        val uniqueHits = hits.distinctBy { it.url.trimEnd('/') }.take(limit)
        ZenithLiveAgentBus.addSources(
            uniqueHits.map { WebSourceChip(title = it.title, domain = it.domain, url = it.url) }
        )
        ZenithLiveAgentBus.addStep("Grabbed ${uniqueHits.size} live sources — synthesizing answer...")

        val arr = JSONArray()
        uniqueHits.forEach { h ->
            arr.put(JSONObject().apply {
                put("title", h.title)
                put("domain", h.domain)
                put("url", h.url)
                put("snippet", h.snippet)
                put("engine", h.engine)
            })
        }

        JSONObject().apply {
            put("query", cleanQuery)
            put("resultCount", uniqueHits.size)
            put("results", arr)
        }
    }

    suspend fun readWebpage(urlString: String, maxChars: Int = 4500): JSONObject = withContext(Dispatchers.IO) {
        val cleanUrl = urlString.trim()
        val domain = extractDomain(cleanUrl)
        ZenithLiveAgentBus.addStep("Reading $domain...")

        val rawHtml = httpGet(cleanUrl, timeoutMs = 12_000)
        if (rawHtml.isBlank()) {
            return@withContext JSONObject().apply {
                put("url", cleanUrl)
                put("domain", domain)
                put("success", false)
                put("error", "Could not fetch webpage content.")
            }
        }

        val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(rawHtml)?.groupValues?.getOrNull(1)?.let { cleanHtml(it) }.orEmpty()

        val text = rawHtml
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<noscript[\\s\\S]*?</noscript>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), " ")
            .let { decodeEntities(it) }
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(maxChars)

        ZenithLiveAgentBus.addSources(listOf(WebSourceChip(title.ifEmpty { domain }, domain, cleanUrl)))

        JSONObject().apply {
            put("url", cleanUrl)
            put("domain", domain)
            put("title", title)
            put("success", true)
            put("content", text)
        }
    }

    private fun searchDuckDuckGoHtml(query: String, limit: Int): List<WebSearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val html = httpGet("https://html.duckduckgo.com/html/?q=$encoded", timeoutMs = 10_000)
        if (html.isBlank()) return emptyList()

        val linkRegex = Regex(
            """<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val snippetRegex = Regex(
            """<a[^>]*class="result__snippet"[^>]*>(.*?)</a>|<div[^>]*class="result__snippet"[^>]*>(.*?)</div>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )

        val links = linkRegex.findAll(html).toList()
        val snippets = snippetRegex.findAll(html).map { m ->
            cleanHtml(m.groupValues[1].ifEmpty { m.groupValues[2] })
        }.toList()

        val out = mutableListOf<WebSearchHit>()
        links.forEachIndexed { idx, match ->
            if (out.size >= limit) return@forEachIndexed
            val rawHref = decodeEntities(match.groupValues[1])
            val resolvedUrl = unwrapDuckDuckGoUrl(rawHref)
            val title = cleanHtml(match.groupValues[2])
            if (resolvedUrl.startsWith("http") && title.isNotBlank()) {
                out.add(
                    WebSearchHit(
                        title = title.take(140),
                        url = resolvedUrl,
                        domain = extractDomain(resolvedUrl),
                        snippet = snippets.getOrNull(idx).orEmpty().take(240),
                        engine = "OpenWeb"
                    )
                )
            }
        }
        return out
    }

    private fun searchGoogleNewsRss(query: String, limit: Int): List<WebSearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val xml = httpGet("https://news.google.com/rss/search?q=$encoded&hl=en-PK&gl=PK&ceid=PK:en", timeoutMs = 9_000)
        if (xml.isBlank()) return emptyList()

        val itemRegex = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL)
        val titleRegex = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
        val linkRegex = Regex("<link>(.*?)</link>", RegexOption.DOT_MATCHES_ALL)
        val sourceRegex = Regex("<source[^>]*>(.*?)</source>", RegexOption.DOT_MATCHES_ALL)

        return itemRegex.findAll(xml).take(limit).mapNotNull { item ->
            val block = item.groupValues[1]
            val title = cleanHtml(titleRegex.find(block)?.groupValues?.getOrNull(1).orEmpty())
            val url = cleanHtml(linkRegex.find(block)?.groupValues?.getOrNull(1).orEmpty())
            val src = cleanHtml(sourceRegex.find(block)?.groupValues?.getOrNull(1).orEmpty())
            if (title.isBlank() || !url.startsWith("http")) null
            else WebSearchHit(
                title = title.take(140),
                url = url,
                domain = src.ifBlank { extractDomain(url) },
                snippet = "Live news via ${src.ifBlank { "Google News" }}",
                engine = "LiveNews"
            )
        }.toList()
    }

    private fun searchWikipedia(query: String, limit: Int): List<WebSearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val raw = httpGet("https://en.wikipedia.org/w/api.php?action=opensearch&search=$encoded&limit=$limit&format=json", timeoutMs = 8_000)
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val root = JSONArray(raw)
            val titles = root.optJSONArray(1) ?: return@runCatching emptyList()
            val descs = root.optJSONArray(2)
            val urls = root.optJSONArray(3) ?: return@runCatching emptyList()
            (0 until titles.length()).mapNotNull { i ->
                val t = titles.optString(i)
                val u = urls.optString(i)
                if (t.isBlank() || !u.startsWith("http")) null
                else WebSearchHit(
                    title = t,
                    url = u,
                    domain = "wikipedia.org",
                    snippet = descs?.optString(i).orEmpty().take(220),
                    engine = "Wikipedia"
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun unwrapDuckDuckGoUrl(raw: String): String {
        val idx = raw.indexOf("uddg=")
        if (idx != -1) {
            val enc = raw.substring(idx + 5).substringBefore("&")
            return runCatching { java.net.URLDecoder.decode(enc, "UTF-8") }.getOrDefault(raw)
        }
        return if (raw.startsWith("//")) "https:$raw" else raw
    }

    private fun extractDomain(url: String): String {
        return runCatching {
            URI(url).host?.removePrefix("www.").orEmpty().ifBlank { "web" }
        }.getOrDefault("web")
    }

    private fun cleanHtml(raw: String): String =
        decodeEntities(raw.replace(Regex("<[^>]+>"), " ").replace("<![CDATA[", "").replace("]]>", ""))
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun decodeEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")

    private fun httpGet(urlStr: String, timeoutMs: Int): String {
        return runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
            }
            val code = conn.responseCode
            val body = if (code in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else ""
            conn.disconnect()
            body
        }.getOrDefault("")
    }
}
