package com.example.download

import com.example.data.SocialPlatform
import com.example.data.VideoQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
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

class SocialVideoExtractor(
    private val client: OkHttpClient = defaultHttpClient()
) {
    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    suspend fun extract(rawUrl: String): ExtractionResult = withContext(Dispatchers.IO) {
        val cleanUrl = rawUrl.trim()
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

    private fun extractInstagram(url: String): ExtractionResult {
        val normalizedUrl = normalizeInstagramUrl(url)
        var hdUrl: String? = null
        var sdUrl: String? = null
        var title = "Vídeo do Instagram"
        var author = extractInstagramAuthorFromUrl(normalizedUrl)

        // 1. Try public embed endpoint (often exposes direct video_url without login)
        val shortcode = extractInstagramShortcode(normalizedUrl)
        if (shortcode != null) {
            val embedUrl = "https://www.instagram.com/p/$shortcode/embed/captioned/"
            val embedHtml = fetchHtml(embedUrl, DESKTOP_UA)
            if (!embedHtml.isNullOrBlank()) {
                val parsed = parseInstagramPayload(embedHtml)
                hdUrl = parsed.hdUrl ?: hdUrl
                sdUrl = parsed.sdUrl ?: sdUrl
                if (parsed.title.isNotBlank()) title = parsed.title
                if (parsed.author.isNotBlank()) author = parsed.author
            }
        }

        // 2. Try ?__a=1&__d=dis JSON endpoint if still missing
        if (hdUrl.isNullOrBlank() && shortcode != null) {
            val apiUrl = "https://www.instagram.com/p/$shortcode/?__a=1&__d=dis"
            val jsonBody = fetchHtml(
                apiUrl,
                MOBILE_UA,
                extraHeaders = mapOf(
                    "Accept" to "application/json",
                    "X-IG-App-ID" to "936619743392459"
                )
            )
            if (!jsonBody.isNullOrBlank()) {
                val parsed = parseInstagramPayload(jsonBody)
                hdUrl = parsed.hdUrl ?: hdUrl
                sdUrl = parsed.sdUrl ?: sdUrl
                if (parsed.title.isNotBlank()) title = parsed.title
                if (parsed.author.isNotBlank()) author = parsed.author
            }
        }

        // 3. Fallback: main post/reel page OpenGraph & embedded scripts
        if (hdUrl.isNullOrBlank()) {
            val mainHtml = fetchHtml(normalizedUrl, DESKTOP_UA)
            if (!mainHtml.isNullOrBlank()) {
                val parsed = parseInstagramPayload(mainHtml)
                hdUrl = parsed.hdUrl ?: hdUrl
                sdUrl = parsed.sdUrl ?: sdUrl
                if (parsed.title.isNotBlank()) title = parsed.title
                if (parsed.author.isNotBlank()) author = parsed.author
            }
        }

        if (hdUrl.isNullOrBlank() && sdUrl.isNullOrBlank()) {
            throw ExtractionException(
                "Não foi possível obter o vídeo público deste link do Instagram. Verifique se o perfil é público ou se o link é um Reel/vídeo válido."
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

    private fun extractFacebook(url: String): ExtractionResult {
        val resolvedUrl = resolveFinalUrl(url)
        var hdUrl: String? = null
        var sdUrl: String? = null
        var title = "Vídeo do Facebook"
        var author = "Facebook"

        // 1. Fetch desktop page HTML (contains browser_native_hd_url / playable_url_quality_hd / og:video)
        val desktopHtml = fetchHtml(
            resolvedUrl,
            DESKTOP_UA,
            extraHeaders = mapOf(
                "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                "Accept-Language" to "pt-BR,pt;q=0.9,en-US;q=0.8"
            )
        )
        if (!desktopHtml.isNullOrBlank()) {
            val parsed = parseFacebookHtml(desktopHtml)
            hdUrl = parsed.hdUrl ?: hdUrl
            sdUrl = parsed.sdUrl ?: sdUrl
            if (parsed.title.isNotBlank()) title = parsed.title
            if (parsed.author.isNotBlank()) author = parsed.author
        }

        // 2. Fallback to mbasic.facebook.com (exposes /video_redirect/?src=... on public videos)
        if (hdUrl.isNullOrBlank() && sdUrl.isNullOrBlank()) {
            val mbasicUrl = resolvedUrl
                .replace("://www.facebook.com", "://mbasic.facebook.com")
                .replace("://m.facebook.com", "://mbasic.facebook.com")
                .replace("://web.facebook.com", "://mbasic.facebook.com")
            val mbasicHtml = fetchHtml(mbasicUrl, MOBILE_UA)
            if (!mbasicHtml.isNullOrBlank()) {
                val parsed = parseFacebookHtml(mbasicHtml)
                hdUrl = parsed.hdUrl ?: hdUrl
                sdUrl = parsed.sdUrl ?: sdUrl
                if (parsed.title.isNotBlank()) title = parsed.title
                if (parsed.author.isNotBlank()) author = parsed.author
            }
        }

        if (hdUrl.isNullOrBlank() && sdUrl.isNullOrBlank()) {
            throw ExtractionException(
                "Não foi possível extrair o fluxo de vídeo deste link do Facebook. Confirme se a publicação é pública."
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
        val ogVideo = extractMetaContent(html, "og:video:secure_url")
            ?: extractMetaContent(html, "og:video")
            ?: extractFirstRegex(html, """"contentUrl"\s*:\s*"([^"]+)"""")
        val resolved = unescapeJsonUrl(ogVideo)
            ?: throw ExtractionException("Nenhum vídeo compatível foi encontrado neste link.")
        val title = extractMetaContent(html, "og:title") ?: "Vídeo HD"
        return ExtractionResult(
            title = decodeHtmlEntities(title).take(120),
            author = "Web",
            platform = SocialPlatform.DIRECT,
            hdUrl = resolved,
            sdUrl = null
        )
    }

    private data class ParsedStreams(
        val hdUrl: String?,
        val sdUrl: String?,
        val title: String,
        val author: String
    )

    private fun parseInstagramPayload(payload: String): ParsedStreams {
        val candidates = mutableListOf<Pair<Int, String>>()

        // Try JSON video_versions array entries with width/height
        val versionRegex = Regex(
            """"width"\s*:\s*(\d+)[^}]*?"url"\s*:\s*"([^"]+\.mp4[^"]*)"|"url"\s*:\s*"([^"]+\.mp4[^"]*)"[^}]*?"width"\s*:\s*(\d+)"""
        )
        versionRegex.findAll(payload).forEach { match ->
            val width = (match.groupValues[1].ifBlank { match.groupValues[4] }).toIntOrNull() ?: 720
            val raw = match.groupValues[2].ifBlank { match.groupValues[3] }
            unescapeJsonUrl(raw)?.let { candidates.add(width to it) }
        }

        // Single video_url fields
        val directPatterns = listOf(
            """"video_url"\s*:\s*"([^"]+)"""",
            """"contentUrl"\s*:\s*"([^"]+)""""
        )
        directPatterns.forEach { pattern ->
            extractFirstRegex(payload, pattern)?.let { raw ->
                unescapeJsonUrl(raw)?.let { candidates.add(1080 to it) }
            }
        }

        // OpenGraph tags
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

    private fun parseFacebookHtml(html: String): ParsedStreams {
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

        var hdUrl: String? = null
        for (p in hdPatterns) {
            val found = extractFirstRegex(html, p)?.let(::unescapeJsonUrl)
            if (!found.isNullOrBlank()) {
                hdUrl = found
                break
            }
        }

        var sdUrl: String? = null
        for (p in sdPatterns) {
            val found = extractFirstRegex(html, p)?.let(::unescapeJsonUrl)
            if (!found.isNullOrBlank()) {
                sdUrl = found
                break
            }
        }

        // mbasic video_redirect/?src=...
        if (hdUrl == null && sdUrl == null) {
            val redirectMatch = extractFirstRegex(html, """/video_redirect/\?src=([^"&]+)""")
            if (!redirectMatch.isNullOrBlank()) {
                sdUrl = runCatching { URLDecoder.decode(redirectMatch, "UTF-8") }.getOrNull()
            }
        }

        // OpenGraph fallback
        if (hdUrl == null) {
            val ogVideo = extractMetaContent(html, "og:video:secure_url")
                ?: extractMetaContent(html, "og:video")
            val decoded = unescapeJsonUrl(ogVideo)
            if (!decoded.isNullOrBlank()) {
                if (sdUrl == null) sdUrl = decoded else hdUrl = decoded
            }
        }

        val rawTitle = extractMetaContent(html, "og:title")
            ?: extractFirstRegex(html, """<title[^>]*>([^<]+)</title>""")
            ?: ""
        val cleanTitle = decodeHtmlEntities(unescapeUnicode(rawTitle))
            .replace("| Facebook", "")
            .replace("- Facebook", "")
            .trim()

        val author = extractFirstRegex(html, """"ownerName"\s*:\s*"([^"]+)"""")
            ?.let(::unescapeUnicode)
            ?: ""

        return ParsedStreams(
            hdUrl = hdUrl ?: sdUrl,
            sdUrl = if (hdUrl != null) sdUrl else null,
            title = cleanTitle,
            author = author
        )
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

    private fun resolveFinalUrl(url: String): String {
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
                .head()
                .build()
            client.newCall(request).execute().use { response ->
                response.request.url.toString()
            }
        }.getOrDefault(url)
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

    private fun extractInstagramShortcode(url: String): String? {
        val matcher = Pattern.compile("""/(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)""").matcher(url)
        return if (matcher.find()) matcher.group(1) else null
    }

    private fun extractInstagramAuthorFromUrl(url: String): String {
        val matcher = Pattern.compile("""instagram\.com/([A-Za-z0-9_.]+)/(?:p|reel|reels|tv)/""").matcher(url)
        val handle = if (matcher.find()) matcher.group(1) else null
        return if (!handle.isNullOrBlank()) "@$handle" else ""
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
