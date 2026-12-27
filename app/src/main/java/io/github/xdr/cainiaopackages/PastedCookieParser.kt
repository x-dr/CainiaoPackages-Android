package io.github.xdr.cainiaopackages

import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

@Serializable
data class StoredCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String = "/",
    val secure: Boolean = true,
    val httpOnly: Boolean = false,
    val expiresAt: Long? = null
)

data class ParsedCookieItem(
    val name: String,
    val value: String,
    val domain: String? = null
)

internal object CookieJarUtil {
    fun normalizedDomain(domain: String): String =
        domain.lowercase(Locale.ROOT).trim().trim('.')

    fun hostMatchesDomain(host: String, domain: String): Boolean {
        val h = normalizedDomain(host)
        val d = normalizedDomain(domain)
        if (h.isEmpty() || d.isEmpty()) return false
        return h == d || h.endsWith(".$d")
    }

    fun hostInDomains(host: String, allowedDomains: List<String>): Boolean =
        allowedDomains.any { hostMatchesDomain(host, it) }

    fun filter(cookies: List<StoredCookie>, allowedDomains: List<String>, nowMillis: Long = System.currentTimeMillis()): List<StoredCookie> =
        cookies.filter { c ->
            c.name.isNotEmpty() && c.value.isNotEmpty() && !c.value.equals("EXPIRED", true) &&
                (c.expiresAt == null || c.expiresAt > nowMillis) &&
                hostInDomains(c.domain, allowedDomains)
        }

    fun cookieHeader(targetHost: String, cookies: List<StoredCookie>, nowMillis: Long = System.currentTimeMillis()): String {
        val latest = linkedMapOf<String, String>()
        for (c in cookies) {
            if (c.name.isEmpty() || c.value.isEmpty() || c.value.equals("EXPIRED", true)) continue
            if (c.expiresAt != null && c.expiresAt <= nowMillis) continue
            if (!hostMatchesDomain(targetHost, c.domain)) continue
            latest[c.name] = c.value
        }
        return latest.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun pddCookieHeader(cookies: List<StoredCookie>, nowMillis: Long = System.currentTimeMillis()): String {
        val chosen = linkedMapOf<String, String>()
        fun collect(host: String, overwrite: Boolean) {
            for (c in cookies) {
                if (c.name.isEmpty() || c.value.isEmpty() || c.value.equals("EXPIRED", true)) continue
                if (c.expiresAt != null && c.expiresAt <= nowMillis) continue
                if (!hostMatchesDomain(host, c.domain)) continue
                if (c.name !in chosen || overwrite) chosen[c.name] = c.value
            }
        }
        collect("mobile.yangkeduo.com", overwrite = true)
        collect("api.pinduoduo.com", overwrite = false)
        return chosen.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun merge(existing: List<StoredCookie>, incoming: List<StoredCookie>, nowMillis: Long = System.currentTimeMillis()): List<StoredCookie> {
        val result = existing.filterTo(mutableListOf()) { old ->
            incoming.none {
                it.name == old.name &&
                    normalizedDomain(it.domain) == normalizedDomain(old.domain) &&
                    it.path == old.path
            }
        }
        for (c in incoming) {
            if (c.value.isEmpty() || c.value.equals("EXPIRED", true)) continue
            if (c.expiresAt != null && c.expiresAt <= nowMillis) continue
            result.add(c)
        }
        return result
    }

    fun mergeCookieHeaders(primary: String?, secondary: String?): String {
        val map = linkedMapOf<String, String>()
        fun absorb(header: String?, overwrite: Boolean) {
            if (header.isNullOrBlank()) return
            for (seg in header.split(';')) {
                val idx = seg.indexOf('=')
                if (idx <= 0) continue
                val k = seg.substring(0, idx).trim()
                val v = seg.substring(idx + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty() && !v.equals("EXPIRED", true)) {
                    if (k !in map || overwrite) map[k] = v
                }
            }
        }
        absorb(primary, overwrite = true)
        absorb(secondary, overwrite = false)
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun cookieValue(header: String?, name: String, ignoreCase: Boolean = false): String {
        if (header.isNullOrBlank()) return ""
        var fallback = ""
        for (seg in header.split(';')) {
            val idx = seg.indexOf('=')
            if (idx <= 0) continue
            val k = seg.substring(0, idx).trim()
            val v = seg.substring(idx + 1).trim()
            if (v.isEmpty() || v.equals("EXPIRED", true)) continue
            if (k == name) return v
            if (ignoreCase && fallback.isEmpty() && k.equals(name, true)) fallback = v
        }
        return fallback
    }

    fun normalizePddCookies(cookies: List<StoredCookie>): List<StoredCookie> {
        val ordered = mutableListOf<StoredCookie>()
        var explicitToken = false
        for (raw in cookies) {
            val lower = raw.name.lowercase(Locale.ROOT)
            val cookie = when (lower) {
                "pddaccesstoken", "accesstoken", "access_token", "access-token" -> raw.copy(name = "PDDAccessToken")
                "pdd_user_id", "pdduid", "pdduserid", "pdd-user-id" -> raw.copy(name = "pdd_user_id")
                else -> raw
            }
            if (cookie.name == "PDDAccessToken") {
                val isExplicit = lower == "pddaccesstoken"
                val idx = ordered.indexOfFirst { it.name == "PDDAccessToken" }
                if (idx >= 0) {
                    val existingOnYkd = hostMatchesDomain("mobile.yangkeduo.com", ordered[idx].domain)
                    val incomingOnYkd = hostMatchesDomain("mobile.yangkeduo.com", cookie.domain)
                    if ((isExplicit && !explicitToken) || (isExplicit == explicitToken && (incomingOnYkd || !existingOnYkd))) {
                        ordered[idx] = cookie
                        if (isExplicit) explicitToken = true
                    }
                } else {
                    ordered.add(cookie)
                    explicitToken = isExplicit
                }
            } else {
                val idx = ordered.indexOfFirst {
                    it.name == cookie.name && normalizedDomain(it.domain) == normalizedDomain(cookie.domain)
                }
                if (idx >= 0) ordered[idx] = cookie else ordered.add(cookie)
            }
        }
        return ordered
    }
}

/** Multi-format Cookie parser aligned with upstream iOS PastedCookieParser. */
object PastedCookieParser {
    private val setCookieAttributes = setOf(
        "domain", "path", "expires", "max-age", "samesite", "priority",
        "partitioned", "httponly", "secure", "version", "comment", "charset"
    )
    private val ignoredHttpHeaders = setOf(
        "host", "user-agent", "accept", "accept-encoding", "accept-language",
        "content-type", "content-length", "origin", "referer", "referrer",
        "connection", "keep-alive", "cache-control", "pragma", "etag", "date",
        "server", "upgrade-insecure-requests", "x-requested-with", "x-forwarded-for",
        "authority", "method", "path", "scheme", "dnt", "te", "vary", "location",
        "via", "age", "expires", "last-modified", "if-none-match", "if-modified-since",
        "authorization", "anti-content", "verifyauthtoken", "pdd-config"
    )
    private val knownColonCookieKeys = mapOf(
        "pddaccesstoken" to "PDDAccessToken",
        "accesstoken" to "PDDAccessToken",
        "access_token" to "PDDAccessToken",
        "access-token" to "PDDAccessToken",
        "pdd_user_id" to "pdd_user_id",
        "pdduid" to "pdd_user_id",
        "pdduserid" to "pdd_user_id",
        "pdd-user-id" to "pdd_user_id",
        "api_uid" to "api_uid",
        "pdd_user_uin" to "pdd_user_uin",
        "_nano_fp" to "_nano_fp",
        "pdd_vds" to "pdd_vds"
    )
    private val quoteChars = setOf('"', '\'', '“', '”', '‘', '’')
    private val curlHeaderSingle = Regex("""(?i)(?:^|\s)(?:-H|--header)\s+\$?'([^']+)'""")
    private val curlHeaderDouble = Regex("""(?i)(?:^|\s)(?:-H|--header)\s+"((?:\\.|[^"\\])+)"""")
    private val curlCookieSingle = Regex("""(?i)(?:^|\s)(?:-b|--cookie)\s+\$?'([^']+)'""")
    private val curlCookieDouble = Regex("""(?i)(?:^|\s)(?:-b|--cookie)\s+"((?:\\.|[^"\\])+)"""")
    private val queryUid = Regex("""(?i)(?:[?&]|^)(?:pdduid|pdd_user_id)=(\d{4,20})(?:[&#\s"'“”‘’]|$)""")
    private val fallbackToken = Regex("""(?i)(?:^|[^A-Za-z0-9_])(?:pddaccesstoken|access[_-]?token)["'“”‘’]?\s*(?:[:=]|：|＝)\s*["'“”‘’]?([A-Za-z0-9_.\-+=/]{16,256})["'“”‘’]?""")
    private val fallbackUid = Regex("""(?i)(?:^|[^A-Za-z0-9_])(?:pdd_user_id|pdd-user-id|pdduid)["'“”‘’]?\s*(?:[:=]|：|＝)\s*["'“”‘’]?(\d{4,20})["'“”‘’]?""")

    private fun sanitize(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch.code) {
                0xFEFF, 0x200B, 0x200C, 0x200D, 0x2060 -> continue
                0x00A0 -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    private fun stripOuterQuotes(raw: String): String {
        var s = raw.trim()
        while (s.length >= 2) {
            val first = s.first()
            val last = s.last()
            if ((first == '"' && last == '"') ||
                (first == '\'' && last == '\'') ||
                (first == '“' && last == '”') ||
                (first == '‘' && last == '’')) {
                s = s.substring(1, s.length - 1).trim()
            } else break
        }
        return s
    }

    private fun trimQuotes(raw: String): String =
        raw.trim { it in quoteChars }.trim()

    private fun isValidCookieName(name: String): Boolean {
        if (name.isEmpty() || name.length > 128) return false
        return name.all { c ->
            val v = c.code
            v in 0x30..0x39 || v in 0x41..0x5A || v in 0x61..0x7A ||
                v == 0x5F || v == 0x2D || v == 0x2E || v == 0x24 || v == 0x7E
        }
    }

    private fun cleanValue(raw: String): String {
        var v = raw.trim()
        while (v.endsWith(",") || v.endsWith(";") || v.endsWith("；")) {
            v = v.dropLast(1).trim()
        }
        v = trimQuotes(stripOuterQuotes(v))
        if (v.isEmpty() || v.equals("EXPIRED", true) || '\n' in v || '\r' in v) return ""
        return v
    }

    private fun domainMatches(candidate: String?, allowedDomains: List<String>): Boolean {
        if (allowedDomains.isEmpty() || candidate == null) return true
        var clean = candidate.lowercase(Locale.ROOT).trim().trim('.')
        if ("://" in clean) {
            val host = runCatching { URI(candidate).host }.getOrNull()
            if (!host.isNullOrBlank()) clean = host.lowercase(Locale.ROOT).trim('.')
        }
        if (clean.isEmpty()) return true
        return allowedDomains.any { allowed ->
            val d = allowed.lowercase(Locale.ROOT).trim('.')
            clean == d || clean.endsWith(".$d")
        }
    }

    private fun appendItem(nameRaw: String, valueRaw: String, domain: String? = null,
                           allowedDomains: List<String>, out: MutableList<ParsedCookieItem>) {
        val name = trimQuotes(stripOuterQuotes(nameRaw))
        val value = cleanValue(valueRaw)
        if (!isValidCookieName(name) || name.lowercase(Locale.ROOT) in setCookieAttributes || value.isEmpty()) return
        if (!domainMatches(domain, allowedDomains)) return
        out.add(ParsedCookieItem(name, value, domain))
    }

    private fun parseCookieList(text: String, domain: String? = null,
                                allowedDomains: List<String>, out: MutableList<ParsedCookieItem>) {
        var working = stripOuterQuotes(text)
        if (working.lowercase(Locale.ROOT).startsWith("document.cookie")) {
            val rest = working.drop("document.cookie".length).trim()
            if (rest.startsWith("=") || rest.startsWith("＝")) {
                working = stripOuterQuotes(rest.drop(1))
            }
        }
        var segments = working.split(';', '；')
        if (segments.size == 1 && '&' in segments[0]) {
            val ampParts = segments[0].split('&')
            val allPairs = ampParts.size >= 2 && ampParts.all { part ->
                val trimmed = part.trim()
                val eq = trimmed.indexOfFirst { it == '=' || it == '＝' }
                if (eq <= 0) false
                else isValidCookieName(trimQuotes(stripOuterQuotes(trimmed.substring(0, eq))))
            }
            if (allPairs) segments = ampParts
        }
        for (rawSeg in segments) {
            val seg = rawSeg.trim()
            if (seg.isEmpty()) continue
            val eq = seg.indexOfFirst { it == '=' || it == '＝' }
            if (eq <= 0) continue
            appendItem(seg.substring(0, eq), seg.substring(eq + 1), domain, allowedDomains, out)
        }
    }

    private fun parseSetCookieValue(text: String, allowedDomains: List<String>, out: MutableList<ParsedCookieItem>) {
        val parts = text.split(';', '；')
        val first = parts.firstOrNull()?.trim().orEmpty()
        val eq = first.indexOfFirst { it == '=' || it == '＝' }
        if (eq <= 0) return
        var domain: String? = null
        for (attr in parts.drop(1)) {
            val trimmed = attr.trim()
            val aEq = trimmed.indexOf('=')
            if (aEq <= 0) continue
            if (trimmed.substring(0, aEq).trim().equals("domain", true)) {
                domain = trimmed.substring(aEq + 1).trim()
            }
        }
        appendItem(first.substring(0, eq), first.substring(eq + 1), domain, allowedDomains, out)
    }

    private fun extractQueryUid(text: String): String? =
        queryUid.find(text)?.groupValues?.getOrNull(1)

    private fun isIgnoredHeader(lowerKey: String): Boolean =
        lowerKey in ignoredHttpHeaders || lowerKey.startsWith(":") || lowerKey.startsWith("sec-") || lowerKey.startsWith("x-")

    private fun parseHeaderOrCookieLine(rawLine: String, allowedDomains: List<String>,
                                        out: MutableList<ParsedCookieItem>, fallbackUid: StringBuilder) {
        var line = rawLine.trim()
        while (line.endsWith(",")) line = line.dropLast(1).trim()
        if (line.isEmpty()) return
        if (fallbackUid.isEmpty()) extractQueryUid(line)?.let { fallbackUid.append(it) }
        val upper = line.uppercase(Locale.ROOT)
        if (upper.startsWith("GET ") || upper.startsWith("POST ") || upper.startsWith("PUT ") ||
            upper.startsWith("DELETE ") || upper.startsWith("HEAD ") || upper.startsWith("OPTIONS ") ||
            upper.startsWith("PATCH ") || line.lowercase(Locale.ROOT).startsWith("http://") ||
            line.lowercase(Locale.ROOT).startsWith("https://")) return

        val searchStart = if (line.startsWith(":")) 1 else 0
        val colonOffset = line.substring(searchStart).indexOfFirst { it == ':' || it == '：' }
        val colonIdx = if (colonOffset >= 0) searchStart + colonOffset else -1
        val eqIdx = line.indexOfFirst { it == '=' || it == '＝' }
        if (colonIdx >= 0 && (eqIdx < 0 || colonIdx < eqIdx)) {
            val rawKey = line.substring(0, colonIdx)
            val rawVal = line.substring(colonIdx + 1).trim()
            val key = trimQuotes(stripOuterQuotes(rawKey))
            val lowerKey = key.lowercase(Locale.ROOT)
            if (lowerKey in setOf("cookie", "cookies", "pdd_cookie", "pddcookie")) {
                parseCookieList(rawVal, null, allowedDomains, out)
                return
            }
            if (lowerKey == "set-cookie") {
                parseSetCookieValue(rawVal, allowedDomains, out)
                return
            }
            knownColonCookieKeys[lowerKey]?.let { canonical ->
                appendItem(canonical, rawVal, null, allowedDomains, out)
                return
            }
            if (isIgnoredHeader(lowerKey)) return
            if (eqIdx < 0) return
            if (key.isNotEmpty() && key.all { it.code < 128 && (it.isLetterOrDigit() || it == '-') }) return
            parseCookieList(rawVal, null, allowedDomains, out)
            return
        }
        parseCookieList(line, null, allowedDomains, out)
    }

    private fun parseJson(obj: Any?, allowedDomains: List<String>, out: MutableList<ParsedCookieItem>, depth: Int = 0) {
        if (depth >= 6 || obj == null) return
        if (obj is JSONArray) {
            for (i in 0 until obj.length()) {
                val dict = obj.optJSONObject(i) ?: continue
                val rawName = dict.str("name", "key")
                val rawVal = dict.str("value")
                if (rawName.isEmpty() || rawVal.isEmpty()) continue
                val lower = rawName.lowercase(Locale.ROOT)
                val dom = dict.str("domain", "host", "url").ifEmpty { null }
                when {
                    lower in setOf("cookie", "cookies") -> parseCookieList(rawVal, dom, allowedDomains, out)
                    lower == "set-cookie" -> parseSetCookieValue(rawVal, allowedDomains, out)
                    knownColonCookieKeys.containsKey(lower) -> appendItem(knownColonCookieKeys.getValue(lower), rawVal, dom, allowedDomains, out)
                    !isIgnoredHeader(lower) -> appendItem(rawName, rawVal, dom, allowedDomains, out)
                }
            }
            return
        }
        if (obj !is JSONObject) return
        val singleName = obj.str("name", "key")
        if (singleName.isNotEmpty() && obj.has("value") && !obj.isNull("value")) {
            parseJson(JSONArray().put(obj), allowedDomains, out, depth + 1)
            return
        }
        for (containerKey in listOf("cookies", "data", "list", "headers", "request")) {
            val nested = obj.opt(containerKey)
            if (nested is JSONArray || nested is JSONObject) parseJson(nested, allowedDomains, out, depth + 1)
        }
        val keys = obj.keys().asSequence().toList().sorted()
        for (key in keys) {
            val lower = key.lowercase(Locale.ROOT)
            val v = obj.opt(key)
            if (v is JSONArray || v is JSONObject || v is Boolean || v == null || v == JSONObject.NULL) {
                if (lower == "set-cookie" && v is JSONArray) {
                    for (i in 0 until v.length()) v.optString(i)?.takeIf(String::isNotBlank)?.let {
                        parseSetCookieValue(it, allowedDomains, out)
                    }
                }
                continue
            }
            val strVal = obj.str(key)
            if (strVal.isEmpty()) continue
            when {
                lower in setOf("cookie", "cookies", "pdd_cookie", "pddcookie") -> parseCookieList(strVal, null, allowedDomains, out)
                lower == "set-cookie" -> parseSetCookieValue(strVal, allowedDomains, out)
                knownColonCookieKeys.containsKey(lower) -> appendItem(knownColonCookieKeys.getValue(lower), strVal, null, allowedDomains, out)
                !isIgnoredHeader(lower) && lower !in setOf("cookies", "data", "list", "headers", "request") -> {
                    if ("://" !in strVal && ' ' !in strVal) appendItem(key, strVal, null, allowedDomains, out)
                }
            }
        }
    }

    private fun parseCurl(text: String, allowedDomains: List<String>): List<ParsedCookieItem> {
        var flattened = text
            .replace("\\\r\n", " ")
            .replace("\\\n", " ")
            .replace("^\r\n", " ")
            .replace("^\n", " ")
        if ("^\"" in flattened) flattened = flattened.replace("^\"", "\"")
        val out = mutableListOf<ParsedCookieItem>()
        val fallbackUid = StringBuilder(extractQueryUid(flattened).orEmpty())
        for (regex in listOf(curlCookieSingle, curlCookieDouble)) {
            for (m in regex.findAll(flattened)) {
                val captured = m.groupValues[1].replace("\\\"", "\"")
                parseCookieList(captured, null, allowedDomains, out)
            }
        }
        for (regex in listOf(curlHeaderSingle, curlHeaderDouble)) {
            for (m in regex.findAll(flattened)) {
                val captured = m.groupValues[1].replace("\\\"", "\"")
                parseHeaderOrCookieLine(captured, allowedDomains, out, fallbackUid)
            }
        }
        if (fallbackUid.isNotEmpty() && out.none { it.name.lowercase(Locale.ROOT) in setOf("pdd_user_id", "pdduid") }) {
            out.add(ParsedCookieItem("pdd_user_id", fallbackUid.toString(), null))
        }
        return deduplicate(out)
    }

    private fun deduplicate(items: List<ParsedCookieItem>): List<ParsedCookieItem> {
        val indexByKey = hashMapOf<String, Int>()
        val result = mutableListOf<ParsedCookieItem>()
        for (item in items) {
            val key = item.name.lowercase(Locale.ROOT)
            val existingIdx = indexByKey[key]
            if (existingIdx != null) {
                if (result[existingIdx].name == "PDDAccessToken" && item.name != "PDDAccessToken") continue
                result[existingIdx] = item
            } else {
                indexByKey[key] = result.size
                result.add(item)
            }
        }
        return result
    }

    fun parse(rawText: String, allowedDomains: List<String> = emptyList()): List<ParsedCookieItem> {
        var cleaned = sanitize(rawText)
        if (cleaned.isEmpty()) return emptyList()
        if (cleaned.startsWith("\"") && cleaned.endsWith("\"") && cleaned.length >= 2) {
            val unescaped = runCatching { JSONTokener(cleaned).nextValue() as? String }.getOrNull()
            if (!unescaped.isNullOrBlank()) {
                val t = sanitize(unescaped)
                if (t.isNotEmpty()) cleaned = t
            }
        }
        if ((cleaned.startsWith("[") && cleaned.endsWith("]")) ||
            (cleaned.startsWith("{") && cleaned.endsWith("}"))) {
            val parsed = runCatching { JSONTokener(cleaned).nextValue() }.getOrNull()
            if (parsed is JSONArray || parsed is JSONObject) {
                val out = mutableListOf<ParsedCookieItem>()
                parseJson(parsed, allowedDomains, out)
                if (out.isNotEmpty()) return deduplicate(out)
            }
        }
        val lower = cleaned.lowercase(Locale.ROOT)
        if (lower.startsWith("curl ") || lower.startsWith("curl\t") ||
            " -H " in cleaned || " --header " in cleaned ||
            " -b " in cleaned || " --cookie " in cleaned) {
            val curlItems = parseCurl(cleaned, allowedDomains)
            if (curlItems.isNotEmpty()) return curlItems
        }
        val unwrapped = stripOuterQuotes(cleaned)
        val out = mutableListOf<ParsedCookieItem>()
        val fallbackUid = StringBuilder()
        for (rawLine in unwrapped.lines()) {
            var line = rawLine.trim()
            if (line.isEmpty()) continue
            if ('\t' in line) {
                if (line.lowercase(Locale.ROOT).startsWith("#httponly_")) {
                    line = line.drop("#httponly_".length)
                } else if (line.startsWith("#")) {
                    continue
                }
                val cols = line.split('\t').map { it.trim() }
                if (cols.size >= 7 &&
                    cols[1].lowercase(Locale.ROOT) in setOf("true", "false") &&
                    cols[3].lowercase(Locale.ROOT) in setOf("true", "false")) {
                    appendItem(cols[5], cols[6], cols[0], allowedDomains, out)
                    continue
                }
                if (cols.size >= 2) {
                    if (cols[0].equals("name", true) && cols[1].equals("value", true)) continue
                    val dom = if (cols.size >= 3 && '.' in cols[2]) cols[2] else null
                    appendItem(cols[0], cols[1], dom, allowedDomains, out)
                    continue
                }
            }
            if (line.startsWith("#") || line.startsWith("//")) continue
            parseHeaderOrCookieLine(line, allowedDomains, out, fallbackUid)
        }
        if (fallbackUid.isNotEmpty() && out.none { it.name.lowercase(Locale.ROOT) in setOf("pdd_user_id", "pdduid") }) {
            out.add(ParsedCookieItem("pdd_user_id", fallbackUid.toString(), null))
        }
        return deduplicate(out)
    }

    private fun isLikelyBareToken(text: String): Boolean {
        if (text.length !in 20..256) return false
        var hasLetter = false
        var hasDigit = false
        for (c in text) {
            val v = c.code
            when {
                v in 0x41..0x5A || v in 0x61..0x7A -> hasLetter = true
                v in 0x30..0x39 -> hasDigit = true
                v == 0x5F || v == 0x2D || v == 0x2E -> Unit
                else -> return false
            }
        }
        return (hasLetter && hasDigit) || text.length >= 32
    }

    private fun percentDecode(raw: String): String? =
        runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrNull()

    fun parsePDD(rawText: String): List<ParsedCookieItem> {
        val pddDomains = listOf("yangkeduo.com", "pinduoduo.com")
        fun canonicalize(raw: List<ParsedCookieItem>): List<ParsedCookieItem> {
            val ordered = mutableListOf<ParsedCookieItem>()
            var explicitToken = false
            for (item in raw) {
                val lower = item.name.lowercase(Locale.ROOT)
                val canonical = knownColonCookieKeys[lower] ?: item.name
                val normalized = ParsedCookieItem(canonical, item.value, ".yangkeduo.com")
                if (canonical == "PDDAccessToken") {
                    val isExplicit = lower == "pddaccesstoken"
                    val idx = ordered.indexOfFirst { it.name == "PDDAccessToken" }
                    if (idx >= 0) {
                        if (isExplicit || !explicitToken) {
                            ordered[idx] = normalized
                            if (isExplicit) explicitToken = true
                        }
                    } else {
                        ordered.add(normalized)
                        explicitToken = isExplicit
                    }
                } else {
                    val idx = ordered.indexOfFirst { it.name.equals(canonical, true) }
                    if (idx >= 0) ordered[idx] = normalized else ordered.add(normalized)
                }
            }
            return ordered
        }

        val cleaned = sanitize(rawText)
        if (cleaned.isEmpty()) return emptyList()
        var items = canonicalize(parse(cleaned, pddDomains)).toMutableList()
        if (items.none { it.name == "PDDAccessToken" } && cleaned.contains("%3D", ignoreCase = true)) {
            val decoded = percentDecode(cleaned)
            if (decoded != null && decoded != cleaned) {
                val decodedItems = canonicalize(parse(decoded, pddDomains))
                if (decodedItems.any { it.name == "PDDAccessToken" }) items = decodedItems.toMutableList()
            }
        }
        if (items.none { it.name == "PDDAccessToken" }) {
            val targets = buildList {
                add(cleaned)
                val decoded = percentDecode(cleaned)
                if (decoded != null && decoded != cleaned) add(decoded)
            }
            for (target in targets) {
                val match = fallbackToken.find(target) ?: continue
                val token = cleanValue(match.groupValues[1])
                if (token.isNotEmpty()) {
                    items.add(ParsedCookieItem("PDDAccessToken", token, ".yangkeduo.com"))
                    if (items.none { it.name == "pdd_user_id" }) {
                        val uidMatch = fallbackUid.find(target)
                        val uid = uidMatch?.let { cleanValue(it.groupValues[1]) }.orEmpty()
                        if (uid.isNotEmpty()) items.add(ParsedCookieItem("pdd_user_id", uid, ".yangkeduo.com"))
                    }
                    break
                }
            }
        }
        if (items.isEmpty()) {
            val bare = trimQuotes(stripOuterQuotes(cleaned))
            if (isLikelyBareToken(bare)) return listOf(ParsedCookieItem("PDDAccessToken", bare, ".yangkeduo.com"))
        }
        return items
    }

    fun validatePddImport(rawText: String): List<StoredCookie> {
        val parsed = parsePDD(rawText)
        if (parsed.none { it.name == "PDDAccessToken" && it.value.isNotEmpty() }) {
            val foundNames = parsed.map { it.name }.take(6)
            if (foundNames.isNotEmpty()) {
                throw ApiFailure(
                    "未检测到 PDDAccessToken（已识别字段：${foundNames.joinToString("、")}）。注意：PDDAccessToken 为 HttpOnly Cookie，浏览器控制台 document.cookie 不包含它，请从抓包请求头（Cookie / AccessToken）或浏览器开发者工具 Network/Application 中复制。"
                )
            }
            throw ApiFailure(
                "未能识别有效的拼多多 Cookie（缺少 PDDAccessToken）。支持粘贴请求头 Cookie、AccessToken、Set-Cookie、cURL、JSON（Cookie-Editor 等）、Netscape 或单独的 PDDAccessToken 值。"
            )
        }
        return CookieJarUtil.normalizePddCookies(
            parsed.map { StoredCookie(it.name, it.value, ".yangkeduo.com", "/", secure = true, httpOnly = true) }
        )
    }
}
