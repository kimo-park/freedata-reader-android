package com.freedata.reader

import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URI

/** Logged-out public post preview. This does not enumerate or import chapter pages. */
data class PostPreview(val title: String?, val description: String?, val hasFacebookImage: Boolean)

object PostInspector {
    private const val MAX_HTML = 2 * 1024 * 1024
    private const val MAX_REDIRECTS = 5
    private fun exactOrSubdomain(host: String, base: String) = host == base || host.endsWith(".$base")

    fun allowedUrl(value: String, image: Boolean = false): Boolean {
        return try {
            val uri = URI(value)
            val host = uri.host?.lowercase(java.util.Locale.ROOT) ?: return false
            uri.scheme.equals("https", ignoreCase = true) && uri.rawUserInfo == null &&
                (uri.port == -1 || uri.port == 443) && uri.fragment == null &&
                if (image) exactOrSubdomain(host, "fbcdn.net") || exactOrSubdomain(host, "cdninstagram.com")
                else exactOrSubdomain(host, "facebook.com") || host == "fb.watch"
        } catch (_: Exception) { false }
    }

    fun parse(html: String): PostPreview {
        val doc = Jsoup.parse(html)
        fun meta(key: String): String? = doc.selectFirst("meta[property=$key]")?.attr("content")
            ?.trim()?.takeIf { it.isNotBlank() }?.take(300)
        val img = doc.selectFirst("meta[property=og:image]")?.attr("content")?.trim()?.takeIf { it.length <= 8192 }
        return PostPreview(meta("og:title"), meta("og:description"), img != null && allowedUrl(img, image = true))
    }

    /** Returns only post links present in the public HTML; never uses a login session. */
    fun postLinks(html: String, base: String): List<String> {
        if (!allowedUrl(base)) return emptyList()
        return Jsoup.parse(html, base).select("a[href]").asSequence().mapNotNull { a ->
            try {
                val u = URI(a.absUrl("href"))
                val path = u.path ?: ""
                val postPath = Regex("^/[^/]+/posts/(?:[^/]+/)?[0-9]+/?$").matches(path) ||
                    Regex("^/[0-9]+/posts/[0-9]+/?$").matches(path) ||
                    Regex("^/groups/[^/]+/posts/[0-9]+/?$").matches(path)
                if (!postPath) null else URI("https", null, u.host?.lowercase(java.util.Locale.ROOT), -1, path.trimEnd('/'), null, null).toString().takeIf { allowedUrl(it) }
            } catch (_: Exception) { null }
        }.distinct().take(500).toList()
    }
    fun discover(source: String): List<String> = postLinks(fetchPage(source).html, source)
    fun inspect(raw: String): PostPreview = parse(fetchPage(raw).html)
    data class HtmlPage(val html: String, val finalUrl: String)
    fun resolvePost(raw: String): String {
        val page = fetchPage(raw)
        // The final redirected permalink works with Facebook embeds more reliably than
        // og:url, which may include a descriptive slug that the embed rejects.
        return page.finalUrl
    }
    fun publicHtml(raw: String): String = fetchPage(raw).html

    private fun fetchPage(raw: String): HtmlPage {
        var current = URI(raw.trim()).normalize().toString()
        repeat(MAX_REDIRECTS + 1) { hop ->
            require(allowedUrl(current)) { "Disallowed destination" }
            val conn = URI(current).toURL().openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                conn.setRequestProperty("Accept", "text/html")
                conn.setRequestProperty("Accept-Encoding", "identity")
                val status = conn.responseCode
                if (status in 300..399) {
                    require(hop < MAX_REDIRECTS) { "Too many redirects" }
                    val location = conn.getHeaderField("Location") ?: error("Missing redirect")
                    current = URI(current).resolve(location).normalize().toString()
                } else {
                    check(status == 200) { "Post unavailable" }
                    check(conn.contentType?.lowercase(java.util.Locale.ROOT)?.startsWith("text/html") == true) { "Not HTML" }
                    val bytes = conn.inputStream.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            check(out.size() + n <= MAX_HTML) { "Post too large" }
                            out.write(buffer, 0, n)
                        }
                        out.toByteArray()
                    }
                    return HtmlPage(bytes.toString(Charsets.UTF_8), current)
                }
            } finally { conn.disconnect() }
        }
        error("Too many redirects")
    }
}
