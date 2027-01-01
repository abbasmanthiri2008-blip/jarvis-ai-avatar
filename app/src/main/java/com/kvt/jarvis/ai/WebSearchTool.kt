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
 * Free DuckDuckGo internet search tool (no API key required) giving offline
 * llama.cpp models live web access when enabled (ON by default, toggleable OFF
 * anytime via globe icon).
 *
 * Uses a 3-layer fallback chain:
 *  1. DuckDuckGo Instant Answer JSON API
 *  2. DuckDuckGo Lite HTML snippets
 *  3. Wikipedia REST summary API (English & Tamil)
 */
class WebSearchTool(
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

                // 1. DuckDuckGo Instant Answer JSON API
                runCatching {
                    val iaUrl = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"
                    val iaReq = Request.Builder()
                        .url(iaUrl)
                        .header("User-Agent", "JARVIS-Android/1.6")
                        .get()
                        .build()
                    http.newCall(iaReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            snippets += parseInstantAnswerJson(resp.body?.string().orEmpty(), maxResults)
                        }
                    }
                }

                // 2. Fallback to DuckDuckGo Lite HTML snippets
                if (snippets.isEmpty()) {
                    runCatching {
                        val htmlUrl = "https://html.duckduckgo.com/html/?q=$encoded"
                        val htmlReq = Request.Builder()
                            .url(htmlUrl)
                            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) JARVIS/1.6")
                            .get()
                            .build()
                        http.newCall(htmlReq).execute().use { resp ->
                            if (resp.isSuccessful) {
                                snippets += parseLiteHtmlSnippets(resp.body?.string().orEmpty(), maxResults)
                            }
                        }
                    }
                }

                // 3. Fallback to Wikipedia REST summary API (Tamil script -> ta.wikipedia, else en.wikipedia)
                if (snippets.isEmpty()) {
                    runCatching {
                        val isTamil = query.any { it in '\u0B80'..'\u0BFF' }
                        val lang = if (isTamil) "ta" else "en"
                        val cleanedTopic = cleanTopicForWiki(query)
                        if (cleanedTopic.isNotBlank()) {
                            val wikiEncoded = URLEncoder.encode(cleanedTopic.replace(' ', '_'), "UTF-8")
                            val wikiUrl = "https://$lang.wikipedia.org/api/rest_v1/page/summary/$wikiEncoded"
                            val wikiReq = Request.Builder()
                                .url(wikiUrl)
                                .header("User-Agent", "JARVIS-Android/1.6")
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
                Result.failure(IllegalStateException("DuckDuckGo search failed: ${e.message ?: "offline"}", e))
            }
        }

    companion object {
        private val explicitPrefix = Regex("""^/(web|search|ddg|net)\s+""", RegexOption.IGNORE_CASE)

        private val webIntentKeywords = listOf(
            "today", "latest", "news", "weather", "temperature", "price", "rate", "score",
            "live", "current", "now", "update", "search", "duckduckgo", "internet", "online",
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
                append("\nLive DuckDuckGo search results (answer concisely using these facts):\n")
                snippets.forEachIndexed { idx, s ->
                    append("${idx + 1}. ${s.title}: ${s.snippet.take(220)}")
                    if (s.url.isNotBlank()) append(" (${s.url})")
                    append("\n")
                }
            }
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

        fun parseInstantAnswerJson(json: String, maxResults: Int = 3): List<WebSearchSnippet> {
            val results = mutableListOf<WebSearchSnippet>()
            try {
                val root = JSONObject(json)
                val abstractText = root.optString("AbstractText").trim()
                if (abstractText.isNotEmpty()) {
                    results += WebSearchSnippet(
                        title = root.optString("Heading", "Summary").ifBlank { "Summary" },
                        snippet = abstractText.take(360),
                        url = root.optString("AbstractURL")
                    )
                }
                val answer = root.optString("Answer").trim()
                if (answer.isNotEmpty() && results.size < maxResults) {
                    results += WebSearchSnippet("Answer", answer.take(280), "")
                }
                val topics = root.optJSONArray("RelatedTopics")
                if (topics != null) {
                    for (i in 0 until topics.length()) {
                        if (results.size >= maxResults) break
                        val obj = topics.optJSONObject(i) ?: continue
                        val text = obj.optString("Text").trim()
                        val firstUrl = obj.optString("FirstURL")
                        if (text.isNotEmpty()) {
                            results += WebSearchSnippet(
                                title = text.substringBefore(" - ").take(60),
                                snippet = text.take(260),
                                url = firstUrl
                            )
                        }
                    }
                }
            } catch (_: Exception) {}
            return results.take(maxResults)
        }

        fun parseLiteHtmlSnippets(html: String, maxResults: Int = 3): List<WebSearchSnippet> {
            val results = mutableListOf<WebSearchSnippet>()
            val titleRegex = Regex("""class="result__a"[^>]*href="([^"]*)"[^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val snippetRegex = Regex("""class="result__snippet"[^>]*>(.*?)</(?:a|div|span)>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val tagRegex = Regex("""<[^>]+>""")

            val titles = titleRegex.findAll(html).toList()
            val snippets = snippetRegex.findAll(html).toList()
            val count = minOf(maxResults, titles.size)
            for (i in 0 until count) {
                val url = titles[i].groupValues[1]
                val cleanTitle = titles[i].groupValues[2].replace(tagRegex, "").decodeHtml().trim()
                val cleanSnippet = snippets.getOrNull(i)?.groupValues?.get(1)
                    ?.replace(tagRegex, "")?.decodeHtml()?.trim().orEmpty()
                if (cleanTitle.isNotEmpty() || cleanSnippet.isNotEmpty()) {
                    results += WebSearchSnippet(cleanTitle.take(90), cleanSnippet.take(280), url)
                }
            }
            return results
        }

        private fun String.decodeHtml(): String = this
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#x27;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("""\s+"""), " ")
    }
}
