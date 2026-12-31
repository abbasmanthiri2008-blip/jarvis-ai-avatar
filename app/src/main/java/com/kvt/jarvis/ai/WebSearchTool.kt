package com.kvt.jarvis.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class WebSearchSnippet(
    val title: String,
    val snippet: String,
    val url: String
)

/**
 * Google Search tool giving offline llama.cpp models live internet access
 * when enabled (ON by default, toggleable OFF anytime via globe icon).
 *
 * Uses a 3-layer Google-first fallback chain (no DuckDuckGo, no HTML scraping of blocked pages):
 *  1. Google Custom Search JSON API (when user configures optional API Key + Search Engine ID `cx`)
 *  2. Google News RSS Search (official public Google feed, no API key required, Tamil & English)
 *  3. Wikipedia REST summary API (English & Tamil) for encyclopedia/definition lookups
 */
class WebSearchTool(
    private val googleApiKeyProvider: () -> String = { "" },
    private val googleCxProvider: () -> String = { "" },
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    suspend fun search(rawQuery: String, maxResults: Int = 3): Result<List<WebSearchSnippet>> =
        withContext(Dispatchers.IO) {
            val query = stripPrefix(rawQuery).trim()
            if (query.isEmpty()) return@withContext Result.success(emptyList())

            try {
                val encoded = URLEncoder.encode(query, "UTF-8")
                val snippets = mutableListOf<WebSearchSnippet>()
                val isTamil = query.any { it in '\u0B80'..'\u0BFF' }

                // 1. Official Google Custom Search JSON API (optional user API key + cx)
                val apiKey = googleApiKeyProvider().trim()
                val cx = googleCxProvider().trim()
                if (apiKey.isNotEmpty() && cx.isNotEmpty()) {
                    runCatching {
                        val encKey = URLEncoder.encode(apiKey, "UTF-8")
                        val encCx = URLEncoder.encode(cx, "UTF-8")
                        val googleUrl = "https://www.googleapis.com/customsearch/v1" +
                            "?key=$encKey&cx=$encCx&q=$encoded&num=${maxResults.coerceIn(1, 5)}" +
                            if (isTamil) "&lr=lang_ta" else ""
                        val googleReq = Request.Builder()
                            .url(googleUrl)
                            .header("User-Agent", "JARVIS-Android/1.3")
                            .get()
                            .build()
                        http.newCall(googleReq).execute().use { resp ->
                            if (resp.isSuccessful) {
                                snippets += parseGoogleCustomSearchJson(resp.body?.string().orEmpty(), maxResults)
                            }
                        }
                    }
                }

                // 2. Key-free Google News RSS Search (public Google feed, Tamil & English India edition)
                if (snippets.isEmpty()) {
                    runCatching {
                        val rssUrl = if (isTamil) {
                            "https://news.google.com/rss/search?q=$encoded&hl=ta&gl=IN&ceid=IN:ta"
                        } else {
                            "https://news.google.com/rss/search?q=$encoded&hl=en-IN&gl=IN&ceid=IN:en"
                        }
                        val rssReq = Request.Builder()
                            .url(rssUrl)
                            .header("User-Agent", "JARVIS-Android/1.3")
                            .get()
                            .build()
                        http.newCall(rssReq).execute().use { resp ->
                            if (resp.isSuccessful) {
                                snippets += parseGoogleNewsRss(resp.body?.string().orEmpty(), maxResults)
                            }
                        }
                    }
                }

                // 3. Fallback to Wikipedia REST summary API (Tamil script -> ta.wikipedia, else en.wikipedia)
                if (snippets.isEmpty()) {
                    runCatching {
                        val lang = if (isTamil) "ta" else "en"
                        val cleanedTopic = cleanTopicForWiki(query)
                        if (cleanedTopic.isNotBlank()) {
                            val wikiEncoded = URLEncoder.encode(cleanedTopic.replace(' ', '_'), "UTF-8")
                            val wikiUrl = "https://$lang.wikipedia.org/api/rest_v1/page/summary/$wikiEncoded"
                            val wikiReq = Request.Builder()
                                .url(wikiUrl)
                                .header("User-Agent", "JARVIS-Android/1.3")
                                .get()
                                .build()
                            http.newCall(wikiReq).execute().use { resp ->
                                if (resp.isSuccessful) {
                                    snippets += parseWikipediaSummaryJson(resp.body?.string().orEmpty())
                                }
                            }
                        }
                    }
                }

                Result.success(snippets.take(maxResults))
            } catch (e: Exception) {
                Result.failure(IllegalStateException("Google search failed: ${e.message ?: "offline"}", e))
            }
        }

    companion object {
        private val explicitPrefix = Regex("""^/(web|search|google|net)\s+""", RegexOption.IGNORE_CASE)

        private val webIntentKeywords = listOf(
            "today", "latest", "news", "weather", "temperature", "price", "rate", "score",
            "live", "current", "now", "update", "search", "google", "internet", "online",
            "who is", "what is", "when is", "where is", "date", "time in", "2026", "2027",
            "stock", "gold", "petrol", "diesel", "cricket", "match", "movie", "release",
            "இன்று", "செய்தி", "வானிலை", "விலை", "தேடு", "இணையம்", "தற்போது", "யார்",
            "என்ன", "ஸ்கோர்", "நடப்பு", "நேரம்", "தேதி", "மேட்ச்", "தங்கம்"
        )

        fun stripPrefix(prompt: String): String =
            prompt.replaceFirst(explicitPrefix, "").trim()

        fun shouldSearch(prompt: String): Boolean {
            val trimmed = prompt.trim()
            if (trimmed.isEmpty()) return false
            if (explicitPrefix.containsMatchIn(trimmed)) return true
            val lower = trimmed.lowercase()
            return webIntentKeywords.any { lower.contains(it) }
        }

        private fun cleanTopicForWiki(raw: String): String = raw
            .replace(Regex("""^(who is|what is|tell me about|about)\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[?!.,]+$"""), "")
            .trim()
            .take(64)

        fun formatSnippetsForPrompt(snippets: List<WebSearchSnippet>): String {
            if (snippets.isEmpty()) return ""
            return buildString {
                append("\nLive Google search results (answer concisely using these facts):\n")
                snippets.forEachIndexed { idx, s ->
                    append("${idx + 1}. ${s.title}: ${s.snippet.take(220)}")
                    if (s.url.isNotBlank()) append(" (${s.url})")
                    append("\n")
                }
            }
        }

        fun parseGoogleCustomSearchJson(json: String, maxResults: Int = 3): List<WebSearchSnippet> {
            val results = mutableListOf<WebSearchSnippet>()
            try {
                val items = JSONObject(json).optJSONArray("items") ?: return emptyList()
                for (i in 0 until items.length()) {
                    if (results.size >= maxResults) break
                    val item = items.optJSONObject(i) ?: continue
                    val title = item.optString("title").trim()
                    val snippet = item.optString("snippet").replace(Regex("""\s+"""), " ").trim()
                    val link = item.optString("link").trim()
                    if (title.isNotEmpty() || snippet.isNotEmpty()) {
                        results += WebSearchSnippet(
                            title = title.ifBlank { "Google Result" }.take(100),
                            snippet = snippet.take(320),
                            url = link
                        )
                    }
                }
            } catch (_: Exception) {}
            return results.take(maxResults)
        }

        fun parseGoogleNewsRss(xml: String, maxResults: Int = 3): List<WebSearchSnippet> {
            val results = mutableListOf<WebSearchSnippet>()
            val itemRegex = Regex("""<item>(.*?)</item>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val titleRegex = Regex("""<title>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val linkRegex = Regex("""<link>(.*?)</link>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val sourceRegex = Regex("""<source[^>]*>(.*?)</source>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val pubDateRegex = Regex("""<pubDate>(.*?)</pubDate>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

            for (match in itemRegex.findAll(xml)) {
                if (results.size >= maxResults) break
                val block = match.groupValues[1]
                val rawTitle = titleRegex.find(block)?.groupValues?.get(1)?.stripCdata()?.decodeXml().orEmpty().trim()
                val link = linkRegex.find(block)?.groupValues?.get(1)?.stripCdata()?.decodeXml().orEmpty().trim()
                val source = sourceRegex.find(block)?.groupValues?.get(1)?.stripCdata()?.decodeXml().orEmpty().trim()
                val pubDate = pubDateRegex.find(block)?.groupValues?.get(1)?.stripCdata()?.decodeXml().orEmpty()
                    .substringBeforeLast(" GMT").trim()
                if (rawTitle.isNotEmpty()) {
                    val headline = if (source.isNotEmpty() && rawTitle.endsWith(" - $source")) {
                        rawTitle.removeSuffix(" - $source").trim()
                    } else rawTitle
                    val meta = listOfNotNull(
                        source.takeIf { it.isNotEmpty() },
                        pubDate.takeIf { it.isNotEmpty() }
                    ).joinToString(" • ")
                    results += WebSearchSnippet(
                        title = headline.take(120),
                        snippet = if (meta.isNotEmpty()) "$headline ($meta)" else headline,
                        url = link
                    )
                }
            }
            return results
        }

        fun parseWikipediaSummaryJson(json: String): List<WebSearchSnippet> = try {
            val root = JSONObject(json)
            val extract = root.optString("extract").trim()
            if (extract.isEmpty()) emptyList()
            else listOf(
                WebSearchSnippet(
                    title = root.optString("title", "Wikipedia").ifBlank { "Wikipedia" },
                    snippet = extract.take(300),
                    url = root.optJSONObject("content_urls")
                        ?.optJSONObject("desktop")
                        ?.optString("page")
                        .orEmpty()
                )
            )
        } catch (_: Exception) {
            emptyList()
        }

        private fun String.stripCdata(): String = this
            .removePrefix("<![CDATA[")
            .removeSuffix("]]>")

        private fun String.decodeXml(): String = this
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#x27;", "'")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("""\s+"""), " ")
    }
}
