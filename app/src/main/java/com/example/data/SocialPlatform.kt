package com.example.data

enum class SocialPlatform(val displayName: String) {
    INSTAGRAM("Instagram"),
    FACEBOOK("Facebook"),
    DIRECT("Link Direto");

    companion object {
        fun detectFromUrl(url: String): SocialPlatform? {
            val lower = url.trim().lowercase()
            return when {
                lower.contains("instagram.com") || lower.contains("instagr.am") -> INSTAGRAM
                lower.contains("facebook.com") || lower.contains("fb.watch") || lower.contains("fb.com") -> FACEBOOK
                lower.startsWith("http://") || lower.startsWith("https://") -> DIRECT
                else -> null
            }
        }
    }
}

enum class DownloadStatus {
    EXTRACTING,
    DOWNLOADING,
    COMPLETED,
    FAILED
}

enum class VideoQuality(val shortLabel: String, val label: String) {
    HD("HD", "Alta Definição (HD)"),
    SD("SD", "Padrão (SD)")
}
