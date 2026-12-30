package com.localmind.app.core.tool

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lightweight, approval-gated HTTP GET reader for the opt-in `web_fetch` tool.
 *
 * Security boundaries:
 * - Only `http://` and `https://` URLs are allowed.
 * - Rejects `localhost`, loopback, link-local, and private RFC1918 addresses
 *   to prevent accidental SSRF against device-local services.
 * - Caps response bytes and strips scripts/styles/HTML markup to compact text
 *   safe for a model context window.
 */
object WebFetchClient {

    const val MAX_OUTPUT_CHARS = 4_000
    private const val MAX_RAW_BYTES = 256_000
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    /** Pure syntactic validation (safe on JVM without DNS lookups). */
    fun isAllowedUrlSyntax(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase() ?: return false
        if (host.isBlank()) return false
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".localhost")) return false
        if (isPrivateLiteralIp(host)) return false
        return true
    }

    /** Rejects obvious literal private/loopback IPv4/IPv6 hosts without network access. */
    internal fun isPrivateLiteralIp(host: String): Boolean {
        val clean = host.trim().removePrefix("[").removeSuffix("]")
        if (clean == "::1" || clean == "0:0:0:0:0:0:0:1" || clean.startsWith("fe80:") || clean.startsWith("fc") || clean.startsWith("fd")) {
            return true
        }
        val ipv4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$").matchEntire(clean) ?: return false
        val octets = ipv4.groupValues.drop(1).map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return true
        val (a, b) = octets[0] to octets[1]
        return a == 0 || a == 10 || a == 127 ||
            (a == 169 && b == 254) ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168)
    }

    /** Converts HTML documents into compact readable plain text; passes non-HTML text through. */
    fun cleanBody(raw: String, contentType: String?): String {
        val looksHtml = contentType?.contains("html", ignoreCase = true) == true ||
            raw.trimStart().startsWith("<!doctype", ignoreCase = true) ||
            raw.contains("<html", ignoreCase = true) ||
            raw.contains("<body", ignoreCase = true)

        val text = if (!looksHtml) {
            raw
        } else {
            raw
                .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
                .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
                .replace(Regex("(?is)<noscript[^>]*>.*?</noscript>"), " ")
                .replace(Regex("(?is)<!--.*?-->"), " ")
                .replace(Regex("(?i)<(br|p|div|li|tr|h[1-6])\\b[^>]*>"), "\n")
                .replace(Regex("<[^>]+>"), " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
        }

        return text
            .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    suspend fun fetch(urlString: String): Result<Pair<String, Boolean>> = withContext(Dispatchers.IO) {
        if (!isAllowedUrlSyntax(urlString)) {
            return@withContext Result.failure(
                IllegalArgumentException("Only public http:// or https:// URLs are allowed."),
            )
        }
        var connection: HttpURLConnection? = null
        try {
            var currentUrl = urlString.trim()
            var code = 0
            for (hop in 0..3) {
                if (!isAllowedUrlSyntax(currentUrl)) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Only public http:// or https:// URLs are allowed."),
                    )
                }
                val uri = URI(currentUrl)
                val resolved = InetAddress.getAllByName(uri.host)
                if (resolved.any { it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress || it.isAnyLocalAddress }) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Blocked private or local address: ${uri.host}"),
                    )
                }
                connection?.disconnect()
                connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("User-Agent", "LocalMind/0.6.3 (+https://github.com/khafidzamrdn/localmind)")
                    setRequestProperty("Accept", "text/plain, text/markdown, text/html, application/json;q=0.9, */*;q=0.5")
                }
                code = connection.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location")?.takeIf { it.isNotBlank() }
                        ?: return@withContext Result.failure(IllegalStateException("HTTP $code redirect without Location header."))
                    if (hop == 3) {
                        return@withContext Result.failure(IllegalStateException("Too many redirects while fetching URL."))
                    }
                    currentUrl = uri.resolve(location).toString()
                    continue
                }
                break
            }
            val activeConn = connection ?: return@withContext Result.failure(IllegalStateException("Failed to open connection."))
            val stream = if (code in 200..299) activeConn.inputStream else activeConn.errorStream
            val raw = stream?.let { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                    val buf = CharArray(4096)
                    val sb = StringBuilder()
                    while (sb.length < MAX_RAW_BYTES) {
                        val n = reader.read(buf)
                        if (n < 0) break
                        val take = n.coerceAtMost(MAX_RAW_BYTES - sb.length)
                        sb.append(buf, 0, take)
                    }
                    sb.toString()
                }
            }.orEmpty()

            if (code !in 200..299) {
                return@withContext Result.failure(
                    IllegalStateException("HTTP $code while fetching $urlString"),
                )
            }
            val cleaned = cleanBody(raw, connection.contentType)
            val truncated = cleaned.length > MAX_OUTPUT_CHARS
            Result.success(cleaned.take(MAX_OUTPUT_CHARS) to truncated)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(IllegalStateException(error.message ?: "Failed to fetch URL.", error))
        } finally {
            connection?.disconnect()
        }
    }
}
