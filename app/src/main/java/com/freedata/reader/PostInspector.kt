package com.freedata.reader

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

/** Logged-out public post preview. This does not enumerate or import chapter pages. */
data class PostPreview(val title: String?, val description: String?, val hasFacebookImage: Boolean)

data class HtmlPage(val html: String, val finalUrl: String, val retryAfterMs: Long? = null)

/** A fetch that failed for a reason we can classify. Carries the wall we hit. */
class FetchFailure(val failure: Failure, message: String, cause: Throwable? = null) : Exception(message, cause)

/** A page we reached, but that clearly needs a login (private group, age gate, consent wall). */
class LoginWall(message: String) : Exception(message)

/** A response that parsed as HTML but not as anything we recognise (Facebook changed shape). */
class UnexpectedShape(message: String) : Exception(message)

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

    /**
     * Canonical metadata for a public Page or post: title, description and a CDN-hosted cover.
     * The cover URL is only returned when it really lives on a Facebook CDN host.
     */
    data class Meta(val title: String?, val description: String?, val image: String?)

    fun meta(html: String): Meta {
        val doc = Jsoup.parse(html)
        fun prop(name: String): String? = doc.selectFirst("meta[property=$name]")?.attr("content")
            ?.trim()?.takeIf { it.isNotBlank() }
        val image = (prop("og:image") ?: prop("og:image:url"))
            ?.takeIf { it.length <= 8192 && allowedUrl(it, image = true) }
        return Meta(
            title = prop("og:title")?.take(120),
            description = prop("og:description")?.take(600) ?: prop("description")?.take(600),
            image = image)
    }

    /** Find public permalinks exposed directly by Facebook, including SSR JSON. */
    fun postLinks(html: String, base: String): List<String> {
        if (!allowedUrl(base)) return emptyList()
        val links = linkedSetOf<String>()

        fun add(raw: String) {
            if (links.size >= 500 || raw.length > 8192) return
            try {
                val resolved = URI(base).resolve(raw.trim())
                val clean = URI(resolved.scheme, resolved.rawAuthority, resolved.rawPath, resolved.rawQuery, null).toString()
                if (!allowedUrl(clean)) return
                val path = resolved.path ?: return
                val story = "(?:[0-9]+|pfbid[A-Za-z0-9]+)"
                val postPath = Regex("^/[^/]+/posts/(?:[^/]+/)?$story/?$").matches(path) ||
                    Regex("^/groups/[^/]+/posts/$story/?$").matches(path) ||
                    Regex("^/[^/]+/photos/(?:[^/]+/)?$story/?$").matches(path)
                if (!postPath) return
                links.add(URI("https", null, resolved.host.lowercase(java.util.Locale.ROOT), -1, path.trimEnd('/'), null, null).toString())
            } catch (_: Exception) { /* invalid URL */ }
        }

        val doc = Jsoup.parse(html, base)
        doc.select("a[href]").forEach { add(it.absUrl("href")) }
        // Facebook also ships permalinks inside script payloads and escaped JSON blobs.
        val embedded = Regex("https:\\\\?/\\\\?/[^\"'\\\\s<>]+?/(?:posts|photos)/[^\"'\\\\s<>]+")
        embedded.findAll(html.take(MAX_HTML)).take(400).forEach { match ->
            add(match.value.replace("\\/", "/").replace("\\\\u0025", "%"))
        }

        var nodes = 0
        fun visit(element: JsonElement, depth: Int) {
            if (++nodes > 50000 || depth > 35 || links.size >= 500) return
            if (element.isJsonObject) {
                element.asJsonObject.entrySet().forEach { (key, value) ->
                    if ((key == "url" || key == "permalink" || key == "permalink_url" || key == "story_url") &&
                        value.isJsonPrimitive && value.asJsonPrimitive.isString) add(value.asString)
                    if (value.isJsonObject || value.isJsonArray) visit(value, depth + 1)
                }
            } else if (element.isJsonArray) element.asJsonArray.forEach { visit(it, depth + 1) }
        }
        doc.select("script[type=application/json]").forEach { script ->
            if (nodes < 50000) try { visit(JsonParser.parseString(script.data()), 0) } catch (_: Exception) { /* non-JSON */ }
        }
        return links.toList()
    }

    /**
     * Public Page / group timeline URLs worth trying for one source. Facebook's public
     * surfaces differ per source type, so try the calm ones first and stop at the first hit.
     */
    fun timelineCandidates(source: String): List<String> {
        val uri = try { URI(source) } catch (_: Exception) { return emptyList() }
        val path = (uri.path ?: return emptyList()).trimEnd('/')
        val slug = path.trimStart('/').split('/').firstOrNull()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val isGroup = path.startsWith("/groups/")
        val groupId = if (isGroup) path.trimStart('/').split('/').getOrNull(1) else null
        val base = "https://www.facebook.com"
        return when {
            isGroup && groupId != null -> listOf("$base/groups/$groupId", source)
            path.startsWith("/profile.php") -> listOf(source)
            else -> listOf("$base/$slug/posts", "$base/$slug", source)
        }.distinct()
    }

    fun discover(source: String): List<String> {
        var best: List<String> = emptyList()
        for (candidate in timelineCandidates(source)) {
            val links = runCatching { postLinks(fetchPage(candidate).html, candidate) }.getOrDefault(emptyList())
            if (links.size > best.size) best = links
            if (best.size >= 40) break
        }
        return best
    }

    fun inspect(raw: String): PostPreview = parse(fetchPage(raw).html)

    fun inspectMeta(raw: String): Meta = meta(fetchPage(raw).html)

    /** Title/description for a saved source, following the same candidate ladder as discovery. */
    fun sourceMeta(source: String): Meta {
        for (candidate in timelineCandidates(source)) {
            val result = runCatching { meta(fetchPage(candidate).html) }.getOrNull() ?: continue
            if (result.title != null) return result
        }
        return Meta(null, null, null)
    }

    fun resolvePost(raw: String): String = fetchPage(raw).finalUrl

    fun publicHtml(raw: String): String = fetchPage(raw).html

    /** Public Page search for a query string. Used only to organise an explicit source list. */
    fun searchPages(query: String): List<Triple<String, String?, String?>> {
        if (query.isBlank() || query.length > 80) return emptyList()
        val url = "https://www.facebook.com/public/" + URLEncoder.encode(query.trim(), "UTF-8")
        val html = fetchPage(url).html
        val doc = Jsoup.parse(html, url)
        val out = linkedSetOf<Triple<String, String?, String?>>()
        doc.select("a[href]").forEach { a ->
            val href = a.absUrl("href")
            if (!allowedUrl(href)) return@forEach
            val path = runCatching { URI(href).path ?: "" }.getOrDefault("")
            // /public/ pages link to profile slugs; keep simple top-level slugs only.
            if (!Regex("^/[A-Za-z0-9.\\-_]{2,60}/?$").matches(path)) return@forEach
            val name = a.text().trim().takeIf { it.length in 1..120 } ?: return@forEach
            if (out.size < 20) out.add(Triple(href.substringBefore('?'), name, null))
        }
        return out.toList()
    }

    fun fetchPage(raw: String): HtmlPage {
        val start = try {
            URI(raw.trim()).normalize().toString()
        } catch (e: Exception) {
            throw FetchFailure(Failure.BLOCKED, "Malformed URL", e)
        }
        var current = start
        repeat(MAX_REDIRECTS + 1) { hop ->
            if (!allowedUrl(current)) throw FetchFailure(Failure.BLOCKED, "Disallowed destination")
            val conn = try {
                URI(current).toURL().openConnection() as HttpURLConnection
            } catch (e: Exception) {
                throw FetchFailure(Failure.NETWORK, "Cannot open connection", e)
            }
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", MOBILE_UA)
                conn.setRequestProperty("Accept", "text/html")
                conn.setRequestProperty("Accept-Encoding", "identity")
                conn.setRequestProperty("Connection", "close")
                val status = conn.responseCode
                if (status in 300..399) {
                    if (hop >= MAX_REDIRECTS) throw FetchFailure(Failure.NETWORK, "Too many redirects")
                    val location = conn.getHeaderField("Location")
                        ?: throw FetchFailure(Failure.NETWORK, "Missing redirect")
                    val next = URI(current).resolve(location).normalize().toString()
                    // A redirect into the login flow is a wall, not a navigation.
                    if (isLoginUrl(next)) throw FetchFailure(Failure.LOGIN_WALL, "Redirected to login")
                    current = next
                } else if (status == 429) {
                    throw FetchFailure(Failure.RATE_LIMITED, "Rate limited", null)
                } else if (status == 403 || status == 451) {
                    throw FetchFailure(Failure.BLOCKED, "Blocked ($status)")
                } else if (status == 404 || status == 410) {
                    throw FetchFailure(Failure.EMPTY, "Post removed ($status)")
                } else if (status >= 500) {
                    throw FetchFailure(Failure.NETWORK, "Server error ($status)")
                } else {
                    check(status == 200) { "Post unavailable ($status)" }
                    check(conn.contentType?.lowercase(java.util.Locale.ROOT)?.startsWith("text/html") == true) { "Not HTML" }
                    val bytes = conn.inputStream.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            if (Thread.currentThread().isInterrupted) error("Cancelled")
                            val n = input.read(buffer)
                            if (n < 0) break
                            check(out.size() + n <= MAX_HTML) { "Post too large" }
                            out.write(buffer, 0, n)
                        }
                        out.toByteArray()
                    }
                    val retryAfter = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()?.times(1000)
                    return HtmlPage(bytes.toString(Charsets.UTF_8), current, retryAfter)
                }
            } catch (e: FetchFailure) {
                throw e
            } catch (e: java.io.IOException) {
                // Timeouts, DNS, reset connections: transient by definition.
                throw FetchFailure(Failure.NETWORK, e.message ?: "Network error", e)
            } finally { conn.disconnect() }
        }
        throw FetchFailure(Failure.NETWORK, "Too many redirects")
    }

    /** True when a URL is part of Facebook's login/consent flow. */
    fun isLoginUrl(url: String): Boolean {
        val u = url.lowercase(java.util.Locale.ROOT)
        return u.contains("/login") || u.contains("checkpoint") || u.contains("/consent") ||
            u.contains("cookies_not_supported") || u.contains("login.php") || u.contains("/recover")
    }

    /** True when a fetched page is really a gate rather than content. */
    fun looksLikeLoginWall(html: String): Boolean {
        if (html.length > 400_000) return false
        val h = html.lowercase(java.util.Locale.ROOT)
        return h.contains("you must log in") || h.contains("log in to continue") ||
            h.contains("content isn't available") || h.contains("requires you to log in") ||
            (h.contains("id=\"login_form\"") && h.length < 120_000)
    }

    /** Mobile UA keeps the logged-out HTML light and avoids the desktop login interstitial. */
    private const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 13; Pixel 5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    /** Every request in the app runs under this budget so a trickling server cannot hang a scan. */
    const val REQUEST_BUDGET_MS = 25_000L
}
