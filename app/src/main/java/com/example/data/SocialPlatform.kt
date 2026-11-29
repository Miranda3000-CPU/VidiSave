package com.example.data

enum class SocialPlatform(val displayName: String) {
    INSTAGRAM("Instagram"),
    FACEBOOK("Facebook"),
    DIRECT("Link Direto");

    companion object {
        fun normalizeUrl(rawInput: String): String {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return ""

            // Fix Windows/chat-escaped backslashes like https:\\www.facebook.com/...
            val fixedSlashes = trimmed
                .replace("\\", "/")
                .replace(Regex("""^(https?:)/+""", RegexOption.IGNORE_CASE), "$1//")

            val extracted = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
                .find(fixedSlashes)
                ?.value
                ?: fixedSlashes

            val normalizedPrefix = extracted
                .replace(Regex("""^(https?:)/+""", RegexOption.IGNORE_CASE), "$1//")

            // Strip trailing hash fragments (#), trailing punctuation or quotes
            return normalizedPrefix
                .substringBefore('#')
                .trimEnd(',', '.', ';', ')', ']', '"', '\'')
        }

        fun detectFromUrl(url: String): SocialPlatform? {
            val normalized = normalizeUrl(url).lowercase()
            if (normalized.isBlank()) return null
            return when {
                normalized.contains("instagram.com") || normalized.contains("instagr.am") -> INSTAGRAM
                normalized.contains("facebook.com") ||
                    normalized.contains("fb.watch") ||
                    normalized.contains("fb.com") -> FACEBOOK
                normalized.startsWith("http://") || normalized.startsWith("https://") -> DIRECT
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
