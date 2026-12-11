package com.example.download

import android.content.Context
import com.example.data.SocialPlatform
import com.example.data.VideoQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

data class ExtractionResult(
    val title: String,
    val author: String,
    val platform: SocialPlatform,
    val hdUrl: String?,
    val sdUrl: String?
) {
    fun selectUrl(preferredQuality: VideoQuality): Pair<String, String> {
        return when (preferredQuality) {
            VideoQuality.HD -> {
                if (!hdUrl.isNullOrBlank()) hdUrl to VideoQuality.HD.shortLabel
                else (sdUrl ?: "") to VideoQuality.SD.shortLabel
            }
            VideoQuality.SD -> {
                if (!sdUrl.isNullOrBlank()) sdUrl to VideoQuality.SD.shortLabel
                else (hdUrl ?: "") to VideoQuality.HD.shortLabel
            }
        }
    }
}

class ExtractionException(message: String) : Exception(message)

class InMemoryCookieJar : CookieJar {
    private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val host = url.host
        val existing = store.getOrPut(host) { mutableListOf() }
        synchronized(existing) {
            cookies.forEach { newCookie ->
                existing.removeAll { it.name == newCookie.name }
                existing.add(newCookie)
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val host = url.host
        val now = System.currentTimeMillis()
        val collected = mutableListOf<Cookie>()
        store.entries.forEach { (cookieHost, list) ->
            if (host == cookieHost || host.endsWith(".$cookieHost") || cookieHost.endsWith(".$host")) {
                synchronized(list) {
                    list.removeAll { it.expiresAt < now }
                    collected.addAll(list)
                }
            }
        }
        return collected
    }
}

class SocialVideoExtractor(
    private val context: Context? = null,
    private val client: OkHttpClient = defaultHttpClient()
) {
    data class ParsedStreams(
        val hdUrl: String?,
        val sdUrl: String?,
        val title: String,
        val author: String
    )

    companion object {
        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        const val GOOGLEBOT_UA = "Googlebot/2.1 (+http://www.google.com/bot.html)"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(InMemoryCookieJar())
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .build()

        fun parseFacebookPayloadStatic(html: String): ParsedStreams {
            val hdPatterns = listOf(
                """"browser_native_hd_url"\s*:\s*"([^"]+)"""",
                """"playable_url_quality_hd"\s*:\s*"([^"]+)"""",
                """"hd_src_no_ratelimit"\s*:\s*"([^"]+)"""",
                """"hd_src"\s*:\s*"([^"]+)""""
            )
            val sdPatterns = listOf(
                """"browser_native_sd_url"\s*:\s*"([^"]+)"""",
                """"playable_url"\s*:\s*"([^"]+)"""",
                """"sd_src_no_ratelimit"\s*:\s*"([^"]+)"""",
                """"sd_src"\s*:\s*"([^"]+)""""
            )

            var hdUrl = findFirstUrlFromPatterns(html, hdPatterns)
            var sdUrl = findFirstUrlFromPatterns(html, sdPatterns)

            // Parse modern Facebook videoDeliveryResponseFragment progressive_urls array
            val progressiveBlocks = Regex(""""progressive_urls"\s*:\s*\[((?:[^\[\]]|\[[^\[\]]*\])*)\]""", RegexOption.DOT_MATCHES_ALL)
                .findAll(html)
            for (block in progressiveBlocks) {
                val content = block.groupValues[1]
                val entries = Regex("""\{(?:[^{}]|\{[^{}]*\})*?"progressive_url"\s*:\s*"([^"]+)"(?:[^{}]|\{[^{}]*\})*?\}""")
                    .findAll(content)
                for (entry in entries) {
                    val rawEntry = entry.value
                    val urlCandidate = unescapeJsonUrl(entry.groupValues[1]) ?: continue
                    if (rawEntry.contains("\"HD\"", ignoreCase = true)) {
                        if (hdUrl == null) hdUrl = urlCandidate
                    } else {
                        if (sdUrl == null) sdUrl = urlCandidate
                    }
                }
                // Fallback inside progressive_urls when field is named "url"
                val altEntries = Regex("""\{(?:[^{}]|\{[^{}]*\})*?"url"\s*:\s*"([^"]+\.mp4[^"]*)"(?:[^{}]|\{[^{}]*\})*?\}""")
                    .findAll(content)
                for (entry in altEntries) {
                    val rawEntry = entry.value
                    val urlCandidate = unescapeJsonUrl(entry.groupValues[1]) ?: continue
                    if (rawEntry.contains("\"HD\"", ignoreCase = true)) {
                        if (hdUrl == null) hdUrl = urlCandidate
                    } else {
                        if (sdUrl == null) sdUrl = urlCandidate
                    }
                }
            }

            // Direct progressive_url field anywhere in JSON
            if (hdUrl == null) {
                hdUrl = findFirstUrlFromPatterns(html, listOf(""""progressive_url"\s*:\s*"([^"]+)""""))
            }

            // mbasic / mobile video_redirect/?src=...
            if (hdUrl == null && sdUrl == null) {
                val redirectMatch = extractFirstRegex(html, """/video_redirect/\?src=([^"&]+)""")
                if (!redirectMatch.isNullOrBlank()) {
                    sdUrl = runCatching { URLDecoder.decode(redirectMatch, "UTF-8") }.getOrNull()
                }
            }

            // OpenGraph & Schema fallback
            if (hdUrl == null) {
                val ogVideo = extractMetaContent(html, "og:video:secure_url")
                    ?: extractMetaContent(html, "og:video")
                    ?: extractFirstRegex(html, """"contentUrl"\s*:\s*"([^"]+)"""")
                val decoded = unescapeJsonUrl(ogVideo)
                if (!decoded.isNullOrBlank()) {
                    if (sdUrl == null) sdUrl = decoded else hdUrl = decoded
                }
            }

            // Scan for direct fbcdn.net .mp4 URLs in Relay script payloads (ignoring audio-only tracks)
            if (hdUrl == null && sdUrl == null) {
                val mp4Matches = Regex("""https?:\\?/\\?/[^"'\s<>]*fbcdn\.net[^"'\s<>]*\.mp4[^"'\s<>]*""")
                    .findAll(html)
                    .mapNotNull { unescapeJsonUrl(it.value) }
                    .filter { candidate ->
                        val lower = candidate.lowercase()
                        !lower.contains("bytestart=") &&
                            !lower.contains("dash_audio") &&
                            !lower.contains("mp4a")
                    }
                    .distinct()
                    .toList()
                hdUrl = mp4Matches.firstOrNull()
                sdUrl = mp4Matches.drop(1).firstOrNull()
            }

            val rawTitle = extractMetaContent(html, "og:title")
                ?: extractFirstRegex(html, """"message"\s*:\s*\{\s*"text"\s*:\s*"([^"]+)"""")
                ?: extractFirstRegex(html, """<title[^>]*>([^<]+)</title>""")
                ?: ""
            val cleanTitle = decodeHtmlEntities(unescapeUnicode(rawTitle))
                .replace("| Facebook", "")
                .replace("- Facebook", "")
                .trim()

            val author = (extractFirstRegex(html, """"ownerName"\s*:\s*"([^"]+)"""")
                ?: extractFirstRegex(html, """"owning_profile"[^}]*"name"\s*:\s*"([^"]+)"""")
                ?: "")
                .let(::unescapeUnicode)
                .trim()

            return ParsedStreams(
                hdUrl = hdUrl ?: sdUrl,
                sdUrl = if (hdUrl != null) sdUrl else null,
                title = cleanTitle,
                author = author
            )
        }

        fun instagramShortcodeToMediaId(shortcode: String): String? {
            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
            if (shortcode.isBlank() || shortcode.length > 20) return null

            var id = BigInteger.ZERO
            for (character in shortcode) {
                val digit = alphabet.indexOf(character)
                if (digit < 0) return null
                id = id.multiply(BigInteger.valueOf(64L)).add(BigInteger.valueOf(digit.toLong()))
            }
            return id.toString()
        }

        fun parseInstagramPayloadStatic(
            payload: String,
            shortcode: String? = null
        ): ParsedStreams {
            val candidates = mutableListOf<Pair<Int, String>>()
            val expectedMediaId = shortcode?.let(::instagramShortcodeToMediaId)

            // Modern Instagram pages embed media metadata in data-sjs / Polaris JSON.
            val dataSjsPattern = Regex(
                """<script\b(?=[^>]*\bdata-sjs\b)[^>]*>(.*?)</script>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            )
            dataSjsPattern.findAll(payload).forEach { match ->
                val root = runCatching { JSONObject(match.groupValues[1].trim()) }.getOrNull()
                if (root != null) {
                    collectInstagramVideoCandidates(root, candidates, expectedMediaId)
                }
            }

            // Some endpoints return the same Polaris structure as a bare JSON document.
            runCatching { JSONObject(payload.trim()) }.getOrNull()?.let { root ->
                collectInstagramVideoCandidates(root, candidates, expectedMediaId)
            }

            // Older responses still expose video_versions as flat JSON fields.
            val versionRegex = Regex(
                """"width"\s*:\s*(\d+)[^}]*?"url"\s*:\s*"([^"]+\.mp4[^"]*)"|"url"\s*:\s*"([^"]+\.mp4[^"]*)"[^}]*?"width"\s*:\s*(\d+)"""
            )
            versionRegex.findAll(payload).forEach { match ->
                val width = (match.groupValues[1].ifBlank { match.groupValues[4] }).toIntOrNull() ?: 720
                val raw = match.groupValues[2].ifBlank { match.groupValues[3] }
                unescapeJsonUrl(raw)?.let { candidates.add(width to it) }
            }

            val directPatterns = listOf(
                """"video_url"\s*:\s*"([^"]+)"""",
                """"contentUrl"\s*:\s*"([^"]+)""""
            )
            directPatterns.forEach { pattern ->
                extractFirstRegex(payload, pattern)?.let { raw ->
                    unescapeJsonUrl(raw)?.let { candidates.add(1080 to it) }
                }
            }

            // Final fallback for escaped CDN URLs embedded outside structured video fields.
            val cdnPattern = Regex(
                """https?:\\?/\\?/[^"'\\s<>]*?(?:cdninstagram\.com|fbcdn\.net)[^"'\\s<>]*?\.mp4[^"'\\s<>]*""",
                RegexOption.IGNORE_CASE
            )
            cdnPattern.findAll(payload).forEach { match ->
                unescapeJsonUrl(match.value)?.let { candidates.add(720 to it) }
            }

            extractMetaContent(payload, "og:video:secure_url")?.let { raw ->
                unescapeJsonUrl(raw)?.let { candidates.add(720 to it) }
            }
            extractMetaContent(payload, "og:video")?.let { raw ->
                unescapeJsonUrl(raw)?.let { candidates.add(720 to it) }
            }

            val sorted = candidates.distinctBy { it.second }.sortedByDescending { it.first }
            val hdUrl = sorted.firstOrNull()?.second
            val sdUrl = sorted.lastOrNull()?.takeIf { it.second != hdUrl }?.second

            val author = extractFirstRegex(payload, """"username"\s*:\s*"([^"]+)"""")
                ?.let { "@$it" }
                ?: ""

            val rawTitle = extractMetaContent(payload, "og:title")
                ?: extractFirstRegex(payload, """"caption"\s*:\s*\{[^}]*"text"\s*:\s*"([^"]+)"""")
                ?: extractFirstRegex(payload, """"accessibility_caption"\s*:\s*"([^"]+)"""")
                ?: ""
            val cleanTitle = decodeHtmlEntities(unescapeUnicode(rawTitle))
                .replace(Regex("""\s*on Instagram:.*"""), "")
                .trim()

            return ParsedStreams(hdUrl = hdUrl, sdUrl = sdUrl, title = cleanTitle, author = author)
        }

        private fun collectInstagramVideoCandidates(
            value: Any?,
            candidates: MutableList<Pair<Int, String>>,
            expectedMediaId: String?,
            depth: Int = 0
        ) {
            if (depth > 32) return

            when (value) {
                is JSONObject -> {
                    val publicMedia = value.optJSONObject("if_not_gated_logged_out")
                    if (publicMedia != null) {
                        collectInstagramVideoCandidates(publicMedia, candidates, expectedMediaId, depth + 1)
                    }

                    val mediaId = value.optString("pk").ifBlank { value.optString("id") }
                    val matchesTarget = expectedMediaId == null || mediaId == expectedMediaId
                    if (matchesTarget) {
                        val versions = value.optJSONArray("video_versions")
                        if (versions != null) {
                            for (index in 0 until versions.length()) {
                                val rendition = versions.optJSONObject(index) ?: continue
                                val rawUrl = rendition.optString("url")
                                val url = unescapeJsonUrl(rawUrl) ?: continue
                                val width = rendition.optInt("width").takeIf { it > 0 } ?: 720
                                candidates.add(width to url)
                            }
                        }

                        val directUrl = unescapeJsonUrl(value.optString("video_url"))
                        if (!directUrl.isNullOrBlank()) {
                            candidates.add(1080 to directUrl)
                        }
                    }

                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (key == "if_not_gated_logged_out" || key == "video_versions" || key == "video_url") {
                            continue
                        }
                        collectInstagramVideoCandidates(value.opt(key), candidates, expectedMediaId, depth + 1)
                    }
                }

                is JSONArray -> {
                    for (index in 0 until value.length()) {
                        collectInstagramVideoCandidates(value.opt(index), candidates, expectedMediaId, depth + 1)
                    }
                }
            }
        }

        private fun findFirstUrlFromPatterns(input: String, patterns: List<String>): String? {
            for (p in patterns) {
                val found = extractFirstRegex(input, p)?.let(::unescapeJsonUrl)
                if (!found.isNullOrBlank()) return found
            }
            return null
        }

        private fun extractMetaContent(html: String, propertyName: String): String? {
            val patterns = listOf(
                """<meta[^>]+property=["']$propertyName["'][^>]+content=["']([^"']+)["']""",
                """<meta[^>]+content=["']([^"']+)["'][^>]+property=["']$propertyName["']""",
                """<meta[^>]+name=["']$propertyName["'][^>]+content=["']([^"']+)["']"""
            )
            for (p in patterns) {
                val found = extractFirstRegex(html, p)
                if (!found.isNullOrBlank()) return found
            }
            return null
        }

        private fun extractFirstRegex(input: String, pattern: String): String? {
            val matcher = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE).matcher(input)
            return if (matcher.find()) matcher.group(1) else null
        }

        private fun unescapeJsonUrl(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val decoded = decodeHtmlEntities(
                raw.replace("""\/""", "/")
                    .replace("""\u0026""", "&")
                    .replace("""\u0025""", "%")
                    .replace("""\u003d""", "=")
                    .replace("""\u003f""", "?")
                    .replace("""\u00253A""", ":")
            ).trim()
            return if (decoded.startsWith("http://") || decoded.startsWith("https://")) decoded else null
        }

        private fun unescapeUnicode(text: String): String {
            return runCatching {
                JSONObject("""{"v":"$text"}""").getString("v")
            }.getOrDefault(text)
        }

        private fun decodeHtmlEntities(text: String): String {
            return text
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#039;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&#x27;", "'")
        }
    }

    suspend fun extract(rawUrl: String): ExtractionResult = withContext(Dispatchers.IO) {
        val cleanUrl = SocialPlatform.normalizeUrl(rawUrl)
        val platform = SocialPlatform.detectFromUrl(cleanUrl)
            ?: throw ExtractionException("Link inválido. Cole uma URL completa do Facebook, Instagram ou vídeo direto.")

        // Fast-path for direct video URLs (.mp4, .mov, .webm) or Content-Type: video/*
        if (platform == SocialPlatform.DIRECT || isDirectVideoExtension(cleanUrl)) {
            val contentType = probeContentType(cleanUrl)
            if (contentType.startsWith("video/") || isDirectVideoExtension(cleanUrl)) {
                val fileNameTitle = cleanUrl.substringAfterLast('/').substringBefore('?')
                    .substringBeforeLast('.').ifBlank { "Vídeo HD" }
                return@withContext ExtractionResult(
                    title = fileNameTitle,
                    author = "Link direto",
                    platform = platform,
                    hdUrl = cleanUrl,
                    sdUrl = null
                )
            }
        }

        when (platform) {
            SocialPlatform.INSTAGRAM -> extractInstagram(cleanUrl)
            SocialPlatform.FACEBOOK -> extractFacebook(cleanUrl)
            SocialPlatform.DIRECT -> extractGenericOpenGraph(cleanUrl)
        }
    }

    private suspend fun extractInstagram(url: String): ExtractionResult {
        val normalizedUrl = normalizeInstagramUrl(url)
        var hdUrl: String? = null
        var sdUrl: String? = null
        var title = "Vídeo do Instagram"
        var author = extractInstagramAuthorFromUrl(normalizedUrl)

        val resolvedUrl = if (normalizedUrl.contains("/share/")) {
            resolveRedirectViaGet(normalizedUrl, MOBILE_UA).finalUrl
        } else {
            normalizedUrl
        }

        val shortcode = extractInstagramShortcode(resolvedUrl)
        if (shortcode != null) {
            val requestedPath = extractInstagramMediaPath(resolvedUrl)
            // Instagram can expose the same public media through /reel/ and /p/ routes.
            // Try the original route first, then the canonical alternatives.
            val routePaths = listOf(requestedPath, "reel", "p").distinct()
            val pageUrls = routePaths.map { path ->
                "https://www.instagram.com/$path/$shortcode/"
            }.distinct()

            fun absorb(payload: String?) {
                if (payload.isNullOrBlank()) return
                val parsed = parseInstagramPayloadStatic(payload, shortcode)
                hdUrl = parsed.hdUrl ?: hdUrl
                sdUrl = parsed.sdUrl ?: sdUrl
                if (parsed.title.isNotBlank()) title = parsed.title
                if (parsed.author.isNotBlank()) author = parsed.author
            }

            // 1. Read the current public page payload (Polaris data-sjs).
            // Googlebot-style navigation can receive the public HTML where generic clients
            // are redirected to the login interstitial.
            for (pageUrl in pageUrls) {
                if (!hdUrl.isNullOrBlank()) break
                absorb(fetchHtml(
                    pageUrl,
                    GOOGLEBOT_UA,
                    extraHeaders = desktopNavHeaders() + mapOf("Referer" to "https://www.instagram.com/")
                ))
            }

            // 2. Embed endpoints remain as a compatibility fallback.
            for (pageUrl in pageUrls) {
                if (!hdUrl.isNullOrBlank()) break
                val path = pageUrl.substringAfter("instagram.com/").substringBefore('/')
                val embedUrls = listOf(
                    "https://www.instagram.com/$path/$shortcode/embed/captioned/",
                    "https://www.instagram.com/$path/$shortcode/embed/"
                )
                for (embedUrl in embedUrls) {
                    absorb(fetchHtml(
                        embedUrl,
                        DESKTOP_UA,
                        extraHeaders = mapOf("Referer" to "https://www.instagram.com/")
                    ))
                    if (!hdUrl.isNullOrBlank()) break
                }
            }

            // 3. Try the legacy JSON response on both Reel and post routes.
            if (hdUrl.isNullOrBlank()) {
                for (pageUrl in pageUrls) {
                    val apiUrls = listOf(
                        "${pageUrl}?__a=1&__d=dis",
                        "${pageUrl}?__a=1"
                    )
                    for (apiUrl in apiUrls) {
                        absorb(fetchHtml(
                            apiUrl,
                            MOBILE_UA,
                            extraHeaders = mapOf(
                                "Accept" to "application/json",
                                "X-IG-App-ID" to "936619743392459",
                                "Referer" to pageUrl
                            )
                        ))
                        if (!hdUrl.isNullOrBlank()) break
                    }
                    if (!hdUrl.isNullOrBlank()) break
                }
            }

            // 4. Fetch the canonical page and alternate public route as HTML.
            if (hdUrl.isNullOrBlank()) {
                for (pageUrl in pageUrls) {
                    absorb(fetchHtml(pageUrl, MOBILE_UA))
                    if (!hdUrl.isNullOrBlank()) break
                    absorb(fetchHtml(pageUrl, DESKTOP_UA))
                    if (!hdUrl.isNullOrBlank()) break
                }
            }
        }

        // 5. JS-rendered fallback: captures the actual video element/CDN URL from a public page.
        if (hdUrl.isNullOrBlank() && sdUrl.isNullOrBlank() && context != null) {
            val webResult = WebViewVideoFallback.extract(context, resolvedUrl, SocialPlatform.INSTAGRAM)
            if (webResult != null) {
                hdUrl = webResult.hdUrl
                sdUrl = webResult.sdUrl
                if (webResult.title.isNotBlank()) title = webResult.title
                if (webResult.author.isNotBlank()) author = webResult.author
            }
        }

        if (hdUrl.isNullOrBlank() && sdUrl.isNullOrBlank()) {
            throw ExtractionException(
                "O Instagram não disponibilizou o arquivo de vídeo. Confirme se o Reel é público e tente novamente mais tarde."
            )
        }

        return ExtractionResult(
            title = title.take(120),
            author = author.ifBlank { "@instagram" },
            platform = SocialPlatform.INSTAGRAM,
            hdUrl = hdUrl,
            sdUrl = sdUrl
        )
    }

    private suspend fun extractFacebook(url: String): ExtractionResult {
        var hdUrl: String? = null
        var sdUrl: String? = null
        var title = "Vídeo do Facebook"
        var author = "Facebook"

        // Normalize mobile/touch hosts to www.facebook.com while preserving path & query
        val desktopTarget = toDesktopFacebookUrl(url)

        // 1. Resolve /share/r/..., fb.watch/... and fetch full desktop HTML via GET (preserves cookies!)
        val initialFetch = resolveRedirectViaGet(desktopTarget, DESKTOP_UA)
        val resolvedDesktopUrl = toDesktopFacebookUrl(initialFetch.finalUrl)

        if (!initialFetch.body.isNullOrBlank()) {
            val parsed = parseFacebookPayloadStatic(initialFetch.body)
            hdUrl = parsed.hdUrl ?: hdUrl
            sdUrl = parsed.sdUrl ?: sdUrl
            if (parsed.title.isNotBlank()) title = parsed.title
            if (parsed.author.isNotBlank()) author = parsed.author
        }

        // If share redirect yielded a canonical reel/video URL that differs from initial URL, fetch it too
        if (hdUrl.isNullOrBlank() && sdUrl.isNullOrBlank() && resolvedDesktopUrl != desktopTarget) {
            val canonicalHtml = fetchHtml(resolvedDesktopUrl, DESKTOP_UA, desktopNavHeaders())
            if (!canonicalHtml.isNullOrBlank()) {
                val parsed = parseFacebookPayloadStatic(canonicalHtml)
                hdUrl = parsed.hdUrl ?: hdUrl
                sdUrl = parsed.sdUrl ?: sdUrl
                if (parsed.title.isNotBlank()) title = parsed.title
                if (parsed.author.isNotBlank()) author = parsed.author
            }
        }

        // 2. Try Facebook's official public video embed plugin endpoint (works cleanly for Reels, story.php, Watch)
        if (hdUrl.isNullOrBlank() && sdUrl.isNullOrBlank()) {
            val encodedHref = URLEncoder.encode(resolvedDesktopUrl, "UTF-8")
            val pluginUrl = "https://www.facebook.com/plugins/video.php?href=$encodedHref&show_text=0"
            val pluginHtml = fetchHtml(
                pluginUrl,
                DESKTOP_UA,
                desktopNavHeaders() + mapOf("Referer" to "https://www.facebook.com/")
            )
            if (!pluginHtml.isNullOrBlank()) {
                val parsed = parseFacebookPayloadStatic(pluginHtml)
                hdUrl = parsed.hdUrl ?: hdUrl
                sdUrl = parsed.sdUrl ?: sdUrl
                if (parsed.title.isNotBlank()) title = parsed.title
                if (parsed.author.isNotBlank()) author = parsed.author
            }
        }

        // 3. Try mobile Facebook page (often exposes progressive video_redirect or browser_native_sd_url)
        if (hdUrl.isNullOrBlank() && sdUrl.isNullOrBlank()) {
            val mobileUrl = resolvedDesktopUrl.replace("://www.facebook.com", "://m.facebook.com")
            val mobileHtml = fetchHtml(mobileUrl, MOBILE_UA)
            if (!mobileHtml.isNullOrBlank()) {
                val parsed = parseFacebookPayloadStatic(mobileHtml)
                hdUrl = parsed.hdUrl ?: hdUrl
                sdUrl = parsed.sdUrl ?: sdUrl
                if (parsed.title.isNotBlank()) title = parsed.title
                if (parsed.author.isNotBlank()) author = parsed.author
            }
        }

        // 4. WebView JS-rendered fallback (executes Facebook Relay/JS redirects & captures <video> stream)
        if (hdUrl.isNullOrBlank() && sdUrl.isNullOrBlank() && context != null) {
            val mobileForWebView = resolvedDesktopUrl.replace("://www.facebook.com", "://m.facebook.com")
            val webResult = WebViewVideoFallback.extract(context, mobileForWebView, SocialPlatform.FACEBOOK)
                ?: WebViewVideoFallback.extract(context, resolvedDesktopUrl, SocialPlatform.FACEBOOK)
            if (webResult != null) {
                hdUrl = webResult.hdUrl
                sdUrl = webResult.sdUrl
                if (webResult.title.isNotBlank()) title = webResult.title
                if (webResult.author.isNotBlank()) author = webResult.author
            }
        }

        if (hdUrl.isNullOrBlank() && sdUrl.isNullOrBlank()) {
            throw ExtractionException(
                "Não foi possível extrair o vídeo deste link do Facebook. Verifique se o vídeo é público (publicações privadas ou que exigem login não podem ser baixadas)."
            )
        }

        return ExtractionResult(
            title = title.take(120),
            author = author.ifBlank { "Facebook" },
            platform = SocialPlatform.FACEBOOK,
            hdUrl = hdUrl,
            sdUrl = sdUrl
        )
    }

    private fun extractGenericOpenGraph(url: String): ExtractionResult {
        val html = fetchHtml(url, DESKTOP_UA)
            ?: throw ExtractionException("Não foi possível acessar o endereço informado.")
        val ogVideo = Regex("""<meta[^>]+property=["']og:video(?::secure_url)?["'][^>]+content=["']([^"']+)["']""")
            .find(html)?.groupValues?.get(1)
            ?: Regex(""""contentUrl"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.get(1)
        val resolved = ogVideo?.replace("&amp;", "&")?.replace("""\/""", "/")
            ?.takeIf { it.startsWith("http") }
            ?: throw ExtractionException("Nenhum vídeo compatível foi encontrado neste link.")
        val title = Regex("""<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""")
            .find(html)?.groupValues?.get(1) ?: "Vídeo HD"
        return ExtractionResult(
            title = title.replace("&amp;", "&").take(120),
            author = "Web",
            platform = SocialPlatform.DIRECT,
            hdUrl = resolved,
            sdUrl = null
        )
    }

    private data class FetchResult(val finalUrl: String, val body: String?)

    private fun resolveRedirectViaGet(url: String, userAgent: String): FetchResult {
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .apply {
                    desktopNavHeaders().forEach { (k, v) -> header(k, v) }
                }
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val finalUrl = response.request.url.toString()
                val body = response.body?.string()
                var canonicalUrl = finalUrl
                if (!body.isNullOrBlank()) {
                    val ogUrl = Regex("""<meta[^>]+property=["']og:url["'][^>]+content=["']([^"']+)["']""")
                        .find(body)?.groupValues?.get(1)
                    val canonical = Regex("""<link[^>]+rel=["']canonical["'][^>]+href=["']([^"']+)["']""")
                        .find(body)?.groupValues?.get(1)
                    val candidate = (ogUrl ?: canonical)?.replace("&amp;", "&")
                    if (!candidate.isNullOrBlank() && candidate.startsWith("http") &&
                        !candidate.contains("/login") && !candidate.contains("/share/")
                    ) {
                        canonicalUrl = candidate
                    }
                }
                FetchResult(canonicalUrl, body)
            }
        }.getOrDefault(FetchResult(url, null))
    }

    private fun desktopNavHeaders(): Map<String, String> = mapOf(
        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
        "Accept-Language" to "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7",
        "Sec-Fetch-Dest" to "document",
        "Sec-Fetch-Mode" to "navigate",
        "Sec-Fetch-Site" to "none",
        "Sec-Fetch-User" to "?1",
        "Upgrade-Insecure-Requests" to "1"
    )

    private fun toDesktopFacebookUrl(url: String): String {
        return url
            .replace("://m.facebook.com", "://www.facebook.com")
            .replace("://mobile.facebook.com", "://www.facebook.com")
            .replace("://touch.facebook.com", "://www.facebook.com")
            .replace("://mbasic.facebook.com", "://www.facebook.com")
            .replace("://web.facebook.com", "://www.facebook.com")
            .substringBefore('#')
    }

    private fun fetchHtml(
        url: String,
        userAgent: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): String? {
        return runCatching {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            extraHeaders.forEach { (k, v) -> builder.header(k, v) }
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string()
            }
        }.getOrNull()
    }

    private fun probeContentType(url: String): String {
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
                .head()
                .build()
            client.newCall(request).execute().use { response ->
                response.header("Content-Type")?.lowercase().orEmpty()
            }
        }.getOrDefault("")
    }

    private fun isDirectVideoExtension(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return path.endsWith(".mp4") || path.endsWith(".mov") || path.endsWith(".m4v") || path.endsWith(".webm")
    }

    private fun normalizeInstagramUrl(url: String): String {
        return url.substringBefore('?').trimEnd('/') + "/"
    }

    private fun extractInstagramMediaPath(url: String): String {
        val matcher = Pattern.compile("""/(p|reel|reels|tv)/[A-Za-z0-9_-]+""", Pattern.CASE_INSENSITIVE).matcher(url)
        return if (matcher.find()) matcher.group(1).lowercase() else "p"
    }

    private fun extractInstagramShortcode(url: String): String? {
        val matcher = Pattern.compile("""/(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)""").matcher(url)
        return if (matcher.find()) matcher.group(1) else null
    }

    private fun extractInstagramAuthorFromUrl(url: String): String {
        val matcher = Pattern.compile("""instagram\.com/([A-Za-z0-9_.]+)/(?:p|reel|reels|tv)/""").matcher(url)
        val handle = if (matcher.find()) matcher.group(1) else null
        return if (!handle.isNullOrBlank()) "@$handle" else ""
    }
}
