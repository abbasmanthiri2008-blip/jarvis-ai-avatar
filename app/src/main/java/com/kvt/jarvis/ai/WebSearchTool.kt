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
 * Optional free internet search tool (no API key required) giving offline
 * llama.cpp models live web access when the user explicitly turns on
 * "Offline Model Internet Search".
 *
 * Queries DuckDuckGo Instant Answer API first and falls back to DuckDuckGo Lite HTML snippets.
 */
class WebSearchTool(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    suspend fun search(rawQuery: String, maxResults: Int = 3): Result<List<WebSearchSnippet>> =
        withContext(Dispatchers.IO) {
            val query = stripPrefix(rawQuery).trim()
            if (query.isEmpty()) return@withContext Result.success(emptyList())

            try {
                val encoded = URLEncoder.encode(query, "UTF-8")
                // 1. DuckDuckGo Instant Answer JSON API
                val iaUrl = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"
                val iaReq = Request.Builder()
                    .url(iaUrl)
                    .header("User-Agent", "JARVIS-Android/0.6")
                    .get()
                    .build()

                val snippets = mutableListOf<WebSearchSnippet>()
                http.newCall(iaReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        snippets += parseInstantAnswerJson(body, maxResults)
                    }
                }

                // 2. Fallback to DuckDuckGo HTML snippets if Instant Answer returned empty
                if (snippets.isEmpty()) {
                    val htmlUrl = "https://html.duckduckgo.com/html/?q=$encoded"
                    val htmlReq = Request.Builder()
                        .url(htmlUrl)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) JARVIS/0.6")
                        .get()
                        .build()
                    http.newCall(htmlReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val html = resp.body?.string().orEmpty()
                            snippets += parseLiteHtmlSnippets(html, maxResults)
                        }
                    }
                }

                Result.success(snippets.take(maxResults))
            } catch (e: Exception) {
                Result.failure(IllegalStateException("Web search failed: ${e.message ?: "offline"}", e))
            }
        }

    companion object {
        private val explicitPrefix = Regex("""^/(web|search|net)\s+""", RegexOption.IGNORE_CASE)

        private val webIntentKeywords = listOf(
            "today", "latest", "news", "weather", "temperature", "price", "score",
            "live", "current", "now", "update", "search", "google", "internet", "online",
            "who is", "what is the date", "time in", "2026", "2027", "stock", "gold rate",
            "இன்று", "செய்தி", "வானிலை", "விலை", "தேடு", "இணையம்", "தற்போது", "யார்", "ஸ்கோர்", "நடப்பு"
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

        fun formatSnippetsForPrompt(snippets: List<WebSearchSnippet>): String {
            if (snippets.isEmpty()) return ""
            return buildString {
                append("\nLive web search results (use these facts accurately and cite concisely):\n")
                snippets.forEachIndexed { idx, s ->
                    append("${idx + 1}. ${s.title}: ${s.snippet}")
                    if (s.url.isNotBlank()) append(" (${s.url})")
                    append("\n")
                }
            }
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
            } catch (_: Exception) {
                // Ignore malformed response and fall back to HTML parser
            }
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
