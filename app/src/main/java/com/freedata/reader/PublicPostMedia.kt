package com.freedata.reader

import android.content.Context
import android.graphics.BitmapFactory
import androidx.core.content.FileProvider
import com.google.gson.JsonParser
import org.jsoup.Jsoup
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.UUID

/** Public embed image evidence, never a claim that these images make up a complete chapter. */
object PublicPostMedia {
    data class Image(val url: String, val width: Int, val height: Int)
    data class Evidence(val images: List<Image>, val hasMore: Boolean)
    data class Download(val generation: File, val uris: List<String>, val hasMore: Boolean)
    private const val MAX_IMAGE = 15 * 1024 * 1024
    private const val MAX_TOTAL = 80L * 1024 * 1024
    private const val MAX_IMAGES = 20

    fun embedUrl(canonicalPost: String): String {
        require(PostInspector.allowedUrl(canonicalPost))
        return "https://www.facebook.com/plugins/post.php?href=" + URLEncoder.encode(canonicalPost, "UTF-8") + "&show_text=true"
    }
    fun parseEmbed(html: String): Evidence {
        val doc = Jsoup.parse(html)
        val images = mutableListOf<Image>()
        val seen = mutableSetOf<String>()
        doc.select("script[type=application/ld+json]").forEach { script ->
            try {
                val o = JsonParser.parseString(script.data()).asJsonObject
                if (o.get("@type")?.asString != "SocialMediaPosting") return@forEach
                val arr = o.getAsJsonArray("image") ?: return@forEach
                arr.forEach imageLoop@ { element ->
                    try {
                        val image = element.asJsonObject
                        val url = image.get("contentUrl")?.asString ?: return@imageLoop
                        val w = image.get("width")?.asInt ?: 0
                        val h = image.get("height")?.asInt ?: 0
                        if (url.length > 8192 || !PostInspector.allowedUrl(url, image = true) || w !in 1..20000 || h !in 1..50000 || w.toLong() * h > 50000000) return@imageLoop
                        val u = URI(url); val id = (u.host + u.path).lowercase()
                        if (seen.add(id) && images.size < MAX_IMAGES) images.add(Image(url,w,h))
                    } catch (_: Exception) { /* malformed image: ignore */ }
                }
            } catch (_: Exception) { /* unrelated/malformed JSON-LD: ignore */ }
        }
        // The overlay's exact meaning can vary, so retain it only as an incompleteness signal.
        val more = doc.select("div").any { it.ownText().trim().matches(Regex("\\+[0-9]{1,4}")) }
        return Evidence(images, more)
    }
    fun evidence(post: String): Evidence {
        val canonical = PostInspector.resolvePost(post)
        return parseEmbed(PostInspector.publicHtml(embedUrl(canonical)))
    }
    fun download(context: Context, versionId: Long, post: String): Download {
        val result = evidence(post)
        check(result.images.isNotEmpty()) { "No public images available" }
        val parent = File(context.filesDir, "chapters/$versionId")
        val generation = File(parent, UUID.randomUUID().toString())
        check(generation.mkdirs()) { "Unable to create cache" }
        try {
            var total = 0L
            val uris = result.images.mapIndexed { i, image ->
                val dest = File(generation, "${i.toString().padStart(3,'0')}.img")
                val bytes = copyImage(image.url, dest, MAX_TOTAL - total)
                total += bytes
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(dest.path, opts)
                check(opts.outWidth in 1..20000 && opts.outHeight in 1..50000 && opts.outWidth.toLong() * opts.outHeight <= 50000000) { "Invalid image" }
                FileProvider.getUriForFile(context, context.packageName + ".files", dest).toString()
            }
            return Download(generation, uris, result.hasMore)
        } catch (e: Exception) { generation.deleteRecursively(); throw e }
    }
    private fun copyImage(raw: String, dest: File, remaining: Long): Long {
        var url = raw
        repeat(6) { hop ->
            require(PostInspector.allowedUrl(url, image = true)) { "Disallowed image destination" }
            val conn = URI(url).toURL().openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false; conn.connectTimeout = 12000; conn.readTimeout = 20000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0"); conn.setRequestProperty("Accept", "image/*"); conn.setRequestProperty("Accept-Encoding", "identity")
                val status = conn.responseCode
                if (status in 300..399) {
                    check(hop < 5); url = URI(url).resolve(conn.getHeaderField("Location") ?: error("Missing redirect")).normalize().toString()
                } else {
                    check(status == 200) { "Image unavailable" }
                    val type = conn.contentType?.substringBefore(';')?.lowercase() ?: ""
                    check(type in setOf("image/jpeg", "image/png", "image/webp")) { "Unsupported image" }
                    var size = 0L
                    dest.outputStream().use { out -> conn.inputStream.use { input ->
                        val buf = ByteArray(8192)
                        while (true) { val n = input.read(buf); if (n < 0) break; size += n; check(size <= MAX_IMAGE && size <= remaining); out.write(buf,0,n) }
                    } }
                    check(size > 0); return size
                }
            } finally { conn.disconnect() }
        }
        error("Too many redirects")
    }
}
