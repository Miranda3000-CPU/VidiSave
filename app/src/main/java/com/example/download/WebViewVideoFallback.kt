package com.example.download

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.SocialPlatform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

data class WebViewExtractionResult(
    val hdUrl: String?,
    val sdUrl: String?,
    val title: String,
    val author: String
)

object WebViewVideoFallback {
    private const val TIMEOUT_MS = 15_000L

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun extract(
        context: Context,
        targetUrl: String,
        platform: SocialPlatform
    ): WebViewExtractionResult? = withTimeoutOrNull(TIMEOUT_MS) {
        withContext(Dispatchers.Main.immediate) {
            val resultDeferred = CompletableDeferred<WebViewExtractionResult?>()
            val finished = AtomicBoolean(false)
            val capturedMediaUrls = LinkedHashSet<String>()
            val mainHandler = Handler(Looper.getMainLooper())

            val webView = WebView(context.applicationContext)

            fun finishWith(result: WebViewExtractionResult?) {
                if (finished.compareAndSet(false, true)) {
                    mainHandler.removeCallbacksAndMessages(null)
                    runCatching {
                        webView.stopLoading()
                        webView.destroy()
                    }
                    resultDeferred.complete(result)
                }
            }

            fun inspectDomAndScripts() {
                if (finished.get()) return
                val js = """
                    (function() {
                        try {
                            var videos = [];
                            var vEls = document.querySelectorAll('video');
                            for (var i = 0; i < vEls.length; i++) {
                                if (vEls[i].currentSrc && vEls[i].currentSrc.indexOf('http') === 0) videos.push(vEls[i].currentSrc);
                                if (vEls[i].src && vEls[i].src.indexOf('http') === 0) videos.push(vEls[i].src);
                                var sources = vEls[i].querySelectorAll('source');
                                for (var j = 0; j < sources.length; j++) {
                                    if (sources[j].src && sources[j].src.indexOf('http') === 0) videos.push(sources[j].src);
                                }
                            }
                            return JSON.stringify({
                                url: window.location.href || '',
                                title: document.title || '',
                                videos: videos,
                                html: document.documentElement ? document.documentElement.outerHTML : ''
                            });
                        } catch (e) {
                            return '';
                        }
                    })();
                """.trimIndent()

                webView.evaluateJavascript(js) { rawJson ->
                    if (finished.get() || rawJson.isNullOrBlank() || rawJson == "null") return@evaluateJavascript
                    val parsedPayload = runCatching {
                        // evaluateJavascript wraps string return in quotes
                        val unquoted = if (rawJson.startsWith("\"")) {
                            JSONObject("{\"s\":$rawJson}").getString("s")
                        } else {
                            rawJson
                        }
                        JSONObject(unquoted)
                    }.getOrNull() ?: return@evaluateJavascript

                    val pageTitle = parsedPayload.optString("title")
                        .replace("| Facebook", "")
                        .replace("- Facebook", "")
                        .trim()
                    val html = parsedPayload.optString("html")

                    val domVideos = mutableListOf<String>()
                    val arr = parsedPayload.optJSONArray("videos")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val v = arr.optString(i)
                            if (v.startsWith("http") && !v.startsWith("blob:")) {
                                domVideos.add(v)
                            }
                        }
                    }

                    // 1. Parse Relay / Meta / progressive_urls inside live DOM HTML
                    val parsed = when (platform) {
                        SocialPlatform.FACEBOOK -> SocialVideoExtractor.parseFacebookPayloadStatic(html)
                        SocialPlatform.INSTAGRAM -> SocialVideoExtractor.parseInstagramPayloadStatic(html)
                        SocialPlatform.DIRECT -> null
                    }

                    if (parsed != null && (!parsed.hdUrl.isNullOrBlank() || !parsed.sdUrl.isNullOrBlank())) {
                        finishWith(
                            WebViewExtractionResult(
                                hdUrl = parsed.hdUrl,
                                sdUrl = parsed.sdUrl,
                                title = parsed.title.ifBlank { pageTitle },
                                author = parsed.author
                            )
                        )
                        return@evaluateJavascript
                    }

                    // 2. Check <video src="..."> from DOM
                    val directDomVideo = domVideos.firstOrNull { !isLikelyAudioOnly(it) }
                    if (!directDomVideo.isNullOrBlank()) {
                        finishWith(
                            WebViewExtractionResult(
                                hdUrl = directDomVideo,
                                sdUrl = null,
                                title = pageTitle,
                                author = if (platform == SocialPlatform.FACEBOOK) "Facebook" else ""
                            )
                        )
                        return@evaluateJavascript
                    }

                    // 3. Check network-intercepted MP4 URLs (non-bytestart progressive preferred)
                    val progressiveNet = synchronized(capturedMediaUrls) {
                        capturedMediaUrls.firstOrNull {
                            !it.contains("bytestart=") && !isLikelyAudioOnly(it)
                        }
                    }
                    if (!progressiveNet.isNullOrBlank()) {
                        finishWith(
                            WebViewExtractionResult(
                                hdUrl = progressiveNet,
                                sdUrl = null,
                                title = pageTitle,
                                author = if (platform == SocialPlatform.FACEBOOK) "Facebook" else ""
                            )
                        )
                    }
                }
            }

            with(webView.settings) {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadsImagesAutomatically = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                // Mobile UA causes Facebook mobile web to attach progressive <video src> directly
                userAgentString =
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            }

            webView.webChromeClient = WebChromeClient()
            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString().orEmpty()
                    if (isVideoStreamCandidate(reqUrl)) {
                        synchronized(capturedMediaUrls) {
                            capturedMediaUrls.add(reqUrl)
                        }
                        if (!reqUrl.contains("bytestart=") && !isLikelyAudioOnly(reqUrl)) {
                            mainHandler.post { inspectDomAndScripts() }
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    inspectDomAndScripts()
                    mainHandler.postDelayed({ inspectDomAndScripts() }, 1500L)
                    mainHandler.postDelayed({ inspectDomAndScripts() }, 3500L)
                    mainHandler.postDelayed({ inspectDomAndScripts() }, 6500L)
                    mainHandler.postDelayed({ inspectDomAndScripts() }, 9500L)
                }
            }

            mainHandler.postDelayed({
                val fallback = synchronized(capturedMediaUrls) {
                    capturedMediaUrls.firstOrNull { !it.contains("bytestart=") && !isLikelyAudioOnly(it) }
                        ?: capturedMediaUrls.firstOrNull { !isLikelyAudioOnly(it) }
                            ?.replace(Regex("""[&?]bytestart=\d+"""), "")
                            ?.replace(Regex("""[&?]byteend=\d+"""), "")
                }
                if (!fallback.isNullOrBlank()) {
                    finishWith(
                        WebViewExtractionResult(
                            hdUrl = fallback,
                            sdUrl = null,
                            title = "",
                            author = if (platform == SocialPlatform.FACEBOOK) "Facebook" else ""
                        )
                    )
                } else {
                    finishWith(null)
                }
            }, TIMEOUT_MS - 1000L)

            resultDeferred.invokeOnCompletion {
                mainHandler.post {
                    runCatching {
                        webView.stopLoading()
                        webView.destroy()
                    }
                }
            }

            webView.loadUrl(targetUrl)
            resultDeferred.await()
        }
    }

    private fun isVideoStreamCandidate(url: String): Boolean {
        if (!url.startsWith("http")) return false
        val lower = url.lowercase()
        val isMediaHost = lower.contains("fbcdn.net") ||
            lower.contains("cdninstagram.com") ||
            lower.contains(".mp4")
        return isMediaHost && lower.contains(".mp4")
    }

    private fun isLikelyAudioOnly(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("audio") ||
            lower.contains("_a.") ||
            lower.contains("dash_audio") ||
            lower.contains("mp4a")
    }
}
