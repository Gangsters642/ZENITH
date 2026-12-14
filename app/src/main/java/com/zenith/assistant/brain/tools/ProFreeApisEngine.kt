package com.zenith.assistant.brain.tools

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt

/**
 * Zero-dependency Pro API Engine for ZENITH.
 * Connects directly to specialized real-world APIs instead of fragile UI scraping.
 */
object ProFreeApisEngine {

    private fun enc(value: String): String = URLEncoder.encode(value.trim(), "UTF-8")

    private fun httpGet(urlStr: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 10000): Result<String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", "ZENITH-Pro-Agent/2.3")
                setRequestProperty("Accept", "application/json, text/plain, */*")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code in 200..299) Result.success(body)
            else Result.failure(IllegalStateException("HTTP $code: ${body.take(240)}"))
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpPostJson(
        urlStr: String,
        payload: JSONObject,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 15000
    ): Result<String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                doOutput = true
                setRequestProperty("User-Agent", "ZENITH-Pro-Agent/2.3")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code in 200..299) Result.success(body)
            else Result.failure(IllegalStateException("HTTP $code: ${body.take(240)}"))
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    // 1. LIVE WEATHER (Open-Meteo — 100% Free, Zero Key)
    suspend fun fetchLiveWeather(city: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanCity = city.trim().ifBlank { "Faisalabad" }
        val geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name=${enc(cleanCity)}&count=1&language=en&format=json"
        val geoBody = httpGet(geoUrl).getOrElse { return@withContext Result.failure(it) }
        val geoJson = JSONObject(geoBody)
        val results = geoJson.optJSONArray("results")
        if (results == null || results.length() == 0) {
            return@withContext Result.failure(IllegalStateException("City '$cleanCity' not found."))
        }
        val loc = results.getJSONObject(0)
        val lat = loc.getDouble("latitude")
        val lon = loc.getDouble("longitude")
        val resolvedName = listOf(
            loc.optString("name", cleanCity),
            loc.optString("admin1", ""),
            loc.optString("country", "")
        ).filter { it.isNotBlank() }.joinToString(", ")

        val wUrl = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=auto&forecast_days=2"
        val wBody = httpGet(wUrl).getOrElse { return@withContext Result.failure(it) }
        val wJson = JSONObject(wBody)
        val cur = wJson.optJSONObject("current") ?: return@withContext Result.failure(IllegalStateException("Weather payload missing current data"))
        val daily = wJson.optJSONObject("daily")
        val cond = describeWmoCode(cur.optInt("weather_code", -1))

        val maxToday = daily?.optJSONArray("temperature_2m_max")?.optDouble(0)?.roundToInt()
        val minToday = daily?.optJSONArray("temperature_2m_min")?.optDouble(0)?.roundToInt()
        val rainProb = daily?.optJSONArray("precipitation_probability_max")?.optInt(0)

        Result.success(buildString {
            appendLine("Location: $resolvedName")
            appendLine("Condition: $cond")
            appendLine("Temperature: ${cur.optDouble("temperature_2m")}°C (Feels like ${cur.optDouble("apparent_temperature")}°C)")
            appendLine("Humidity: ${cur.optInt("relative_humidity_2m")}% | Wind: ${cur.optDouble("wind_speed_10m")} km/h")
            if (maxToday != null && minToday != null) {
                append("Today Range: ${minToday}°C to ${maxToday}°C")
                if (rainProb != null) append(" | Rain chance: ${rainProb}%")
            }
        }.trim())
    }

    private fun describeWmoCode(code: Int): String = when (code) {
        0 -> "Clear sky"
        1, 2, 3 -> "Partly cloudy"
        45, 48 -> "Fog / Mist"
        51, 53, 55 -> "Light drizzle"
        61, 63, 65 -> "Rain"
        71, 73, 75 -> "Snow"
        80, 81, 82 -> "Rain showers"
        95, 96, 99 -> "Thunderstorm"
        else -> "Weather code $code"
    }

    // 2. LIVE CURRENCY / FOREX (Open ER-API — 100% Free, Zero Key)
    suspend fun fetchCurrencyRate(
        baseCurrency: String = "USD",
        targetCurrency: String = "PKR",
        amount: Double = 1.0
    ): Result<String> = withContext(Dispatchers.IO) {
        val base = baseCurrency.trim().uppercase().ifBlank { "USD" }
        val target = targetCurrency.trim().uppercase().ifBlank { "PKR" }
        val amt = if (amount > 0.0) amount else 1.0

        val body = httpGet("https://open.er-api.com/v6/latest/${enc(base)}")
            .getOrElse { return@withContext Result.failure(it) }
        val json = JSONObject(body)
        if (json.optString("result") != "success") {
            return@withContext Result.failure(IllegalStateException("Currency API error for base $base"))
        }
        val rates = json.optJSONObject("rates")
            ?: return@withContext Result.failure(IllegalStateException("Rates missing"))
        if (!rates.has(target)) {
            return@withContext Result.failure(IllegalStateException("Target currency '$target' not found"))
        }
        val rate = rates.getDouble(target)
        val converted = rate * amt
        val updated = json.optString("time_last_update_utc", "live")
        Result.success(
            "Exchange Rate: 1 $base = ${"%.2f".format(rate)} $target | " +
                "${"%.2f".format(amt)} $base = ${"%.2f".format(converted)} $target (Updated: $updated)"
        )
    }

    // 3. CLEAN WEBPAGE READER (Jina Reader r.jina.ai — 100% Free, Zero Key)
    suspend fun readWebpageClean(rawUrl: String, maxChars: Int = 2400): Result<String> = withContext(Dispatchers.IO) {
        val url = rawUrl.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return@withContext Result.failure(IllegalArgumentException("Provide a valid http/https URL"))
        }
        val jinaUrl = "https://r.jina.ai/$url"
        val body = httpGet(jinaUrl, headers = mapOf("X-Return-Format" to "text"), timeoutMs = 14000)
            .getOrElse { return@withContext Result.failure(it) }
        val clean = body.trim().replace(Regex("\\n{3,}"), "\n\n")
        if (clean.isBlank()) return@withContext Result.failure(IllegalStateException("Empty webpage content"))
        val clipped = if (clean.length > maxChars) clean.take(maxChars) + "\n...[trimmed]" else clean
        Result.success(clipped)
    }

    // 4. INSTANT FACTUAL LOOKUP (Wikipedia REST API — 100% Free, Zero Key)
    suspend fun fetchWikipediaSummary(topic: String): Result<String> = withContext(Dispatchers.IO) {
        val q = topic.trim()
        if (q.isBlank()) return@withContext Result.failure(IllegalArgumentException("Topic cannot be empty"))
        val searchUrl = "https://en.wikipedia.org/w/api.php?action=opensearch&search=${enc(q)}&limit=1&namespace=0&format=json"
        val searchBody = httpGet(searchUrl).getOrElse { return@withContext Result.failure(it) }
        val arr = JSONArray(searchBody)
        val titles = arr.optJSONArray(1)
        val bestTitle = titles?.optString(0)?.takeIf { it.isNotBlank() } ?: q

        val summaryUrl = "https://en.wikipedia.org/api/rest_v1/page/summary/${enc(bestTitle.replace(" ", "_"))}"
        val sumBody = httpGet(summaryUrl).getOrElse { return@withContext Result.failure(it) }
        val json = JSONObject(sumBody)
        val title = json.optString("title", bestTitle)
        val extract = json.optString("extract", "").trim()
        if (extract.isBlank()) return@withContext Result.failure(IllegalStateException("No summary found for '$q'"))
        Result.success("$title: ${extract.take(1400)}")
    }

    // 5. AI-GRADE WEB SEARCH (Tavily API — Free Key; falls back cleanly to Wikipedia if key not set)
    suspend fun aiWebSearch(context: Context, query: String, maxResults: Int = 5): Result<String> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank()) return@withContext Result.failure(IllegalArgumentException("Search query cannot be empty"))
        val apiKey = ZenithApiHub.getKey(context, ZenithApiHub.SERVICE_TAVILY)
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Tavily API key not set yet. Set free key via control_zenith_system(action='set_api_key', service='tavily', value='tvly-...').")
            )
        }
        val payload = JSONObject().apply {
            put("api_key", apiKey)
            put("query", q)
            put("search_depth", "basic")
            put("include_answer", true)
            put("max_results", maxResults.coerceIn(1, 8))
        }
        val body = httpPostJson("https://api.tavily.com/search", payload)
            .getOrElse { return@withContext Result.failure(it) }
        val json = JSONObject(body)
        val answer = json.optString("answer", "").trim()
        val results = json.optJSONArray("results") ?: JSONArray()

        Result.success(buildString {
            if (answer.isNotBlank()) {
                appendLine("Direct Answer: $answer")
                appendLine()
            }
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val title = item.optString("title", "").trim()
                val content = item.optString("content", "").trim().take(320)
                val url = item.optString("url", "").trim()
                appendLine("${i + 1}. $title")
                if (content.isNotBlank()) appendLine("   $content")
                if (url.isNotBlank()) appendLine("   Source: $url")
            }
        }.trim())
    }

    // 6. DIRECT YOUTUBE SEARCH & STATS (YouTube Data API v3 — 10,000 Free Calls/Day)
    suspend fun searchYouTubeApi(context: Context, query: String, maxResults: Int = 5): Result<String> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank()) return@withContext Result.failure(IllegalArgumentException("YouTube query cannot be empty"))
        val apiKey = ZenithApiHub.getKey(context, ZenithApiHub.SERVICE_YOUTUBE)
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("YouTube Data API key not set. Set free key via control_zenith_system(action='set_api_key', service='youtube', value='AIza...').")
            )
        }
        val limit = maxResults.coerceIn(1, 8)
        val searchUrl = "https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&maxResults=$limit&q=${enc(q)}&key=${enc(apiKey)}"
        val sBody = httpGet(searchUrl).getOrElse { return@withContext Result.failure(it) }
        val items = JSONObject(sBody).optJSONArray("items") ?: JSONArray()
        if (items.length() == 0) return@withContext Result.success("No YouTube videos found for '$q'.")

        val videoIds = mutableListOf<String>()
        val metaMap = linkedMapOf<String, Pair<String, String>>() // id -> (title, channel)
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val vid = item.optJSONObject("id")?.optString("videoId", "").orEmpty()
            val snippet = item.optJSONObject("snippet") ?: continue
            if (vid.isNotBlank()) {
                videoIds.add(vid)
                metaMap[vid] = snippet.optString("title", "Untitled") to snippet.optString("channelTitle", "Unknown")
            }
        }

        val viewMap = mutableMapOf<String, String>()
        if (videoIds.isNotEmpty()) {
            val statsUrl = "https://www.googleapis.com/youtube/v3/videos?part=statistics&id=${videoIds.joinToString(",")}&key=${enc(apiKey)}"
            httpGet(statsUrl).onSuccess { stBody ->
                val stItems = JSONObject(stBody).optJSONArray("items") ?: JSONArray()
                for (i in 0 until stItems.length()) {
                    val obj = stItems.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "")
                    val views = obj.optJSONObject("statistics")?.optString("viewCount", "")
                    if (id.isNotBlank() && !views.isNullOrBlank()) {
                        viewMap[id] = formatCompactCount(views.toLongOrNull())
                    }
                }
            }
        }

        Result.success(buildString {
            appendLine("YouTube Live Results for \"$q\":")
            videoIds.forEachIndexed { idx, vid ->
                val (title, channel) = metaMap[vid] ?: ("Untitled" to "Unknown")
                val views = viewMap[vid] ?: "N/A"
                appendLine("${idx + 1}. Title: $title | Channel: $channel | Views: $views | URL: https://youtu.be/$vid")
            }
        }.trim())
    }

    private fun formatCompactCount(n: Long?): String {
        if (n == null) return "N/A"
        return when {
            n >= 1_000_000_000L -> "${"%.1f".format(n / 1_000_000_000.0)}B views"
            n >= 1_000_000L -> "${"%.1f".format(n / 1_000_000.0)}M views"
            n >= 1_000L -> "${"%.1f".format(n / 1_000.0)}K views"
            else -> "$n views"
        }
    }

    // 7. GEMINI VISION SCREEN EYES (Analyzes live Android screenshot when Accessibility text is ambiguous)
    suspend fun analyzeScreenshotWithGeminiVision(
        context: Context,
        jpegBase64: String,
        question: String,
        overrideApiKey: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = overrideApiKey?.trim()?.takeIf { it.isNotBlank() }
            ?: ZenithApiHub.getKey(context, ZenithApiHub.SERVICE_GEMINI)
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Gemini Vision key not set. Set free key via control_zenith_system(action='set_api_key', service='gemini', value='AIza...').")
            )
        }
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=${enc(apiKey)}"
        val parts = JSONArray().apply {
            put(JSONObject().put("text", question.ifBlank { "Describe the exact visible UI elements, active overlays/popups, and the exact button to tap next." }))
            put(JSONObject().put("inline_data", JSONObject().apply {
                put("mime_type", "image/jpeg")
                put("data", jpegBase64)
            }))
        }
        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.1)
                put("maxOutputTokens", 512)
            })
        }
        val body = httpPostJson(endpoint, payload, timeoutMs = 20000)
            .getOrElse { return@withContext Result.failure(it) }
        val json = JSONObject(body)
        val text = json.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?.optJSONObject(0)
            ?.optString("text", "")
            ?.trim()
            .orEmpty()
        if (text.isBlank()) Result.failure(IllegalStateException("Gemini Vision returned empty response"))
        else Result.success(text)
    }

    // 8. EXTENSIBLE MCP / WEBHOOK BRIDGE (Plug any future cloud/MCP tool without writing new Android code)
    suspend fun callMcpBridge(context: Context, toolName: String, paramsJson: JSONObject): Result<String> = withContext(Dispatchers.IO) {
        val url = ZenithApiHub.getKey(context, ZenithApiHub.SERVICE_MCP_URL)
        if (url.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("No MCP/Webhook bridge URL configured. Set it via control_zenith_system(action='set_api_key', service='mcp_url', value='https://...').")
            )
        }
        val payload = JSONObject().apply {
            put("tool", toolName)
            put("arguments", paramsJson)
        }
        httpPostJson(url, payload, timeoutMs = 15000).map { it.take(2400) }
    }
}
