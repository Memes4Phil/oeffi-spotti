package io.github.memes4phil.oeffispotti.core.text

import io.github.memes4phil.oeffispotti.core.Rules
import java.security.MessageDigest
import java.text.Normalizer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Text and hash helpers that a second implementation in another language must reproduce exactly:
 * the text hash is part of display keys.
 */
object Normalize {
    private val LINE_BREAK = Regex("\r\n?")
    private val BLANK_RUN = Regex("[ \t ]+")
    private val NOT_SLUG = Regex("[^a-z0-9]+")
    private val HEX = "0123456789abcdef".toCharArray()

    /**
     * N1, for comparing and hashing (the stored text stays the original): Unicode NFC; CR LF and CR become
     * LF; in every line runs of space, tab and no-break space become one space and the line is trimmed;
     * empty lines are dropped; lines are joined with LF. No case folding.
     */
    fun n1(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        return Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace(LINE_BREAK, "\n")
            .split('\n')
            .map { trim(it.replace(BLANK_RUN, " ")) }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    /** Lower case, ä ö ü ß written ae oe ue ss, every other run of non-alphanumerics becomes "-". */
    fun slug(text: String): String =
        text.lowercase()
            .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
            .replace(NOT_SLUG, "-")
            .trim('-')

    /** SHA-256 over the UTF-8 bytes, lower-case hex. */
    fun sha256Hex(text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val b = bytes[i].toInt() and 0xff
            out[i * 2] = HEX[b ushr 4]
            out[i * 2 + 1] = HEX[b and 0x0f]
        }
        return String(out)
    }

    /** First 12 hex characters of SHA-256 over N1 of a display text: the last segment of a display key. */
    fun textHash(text: String?): String = sha256Hex(n1(text)).take(Rules.TEXT_HASH_HEX)

    /** Hash of a head text for the TEXT facet: SHA-256 of N1(title) + LF + N1(body), 16 hex characters. */
    fun headHash(title: String?, body: String?): String = sha256Hex(n1(title) + "\n" + n1(body)).take(16)

    /** Object keys sorted (by UTF-16 code unit), arrays in source order, no whitespace. */
    fun canonicalJson(element: JsonElement): String = StringBuilder().also { canonical(element, it) }.toString()

    /** Local change detector of a raw item. It only has to be stable inside one implementation. */
    fun contentHash(item: JsonObject): String = sha256Hex(canonicalJson(item)).take(Rules.CONTENT_HASH_HEX)

    private fun canonical(element: JsonElement, out: StringBuilder) {
        when (element) {
            is JsonNull -> out.append("null")
            is JsonPrimitive -> if (element.isString) quote(element.content, out) else out.append(element.content)
            is JsonArray -> {
                out.append('[')
                element.forEachIndexed { i, e ->
                    if (i > 0) out.append(',')
                    canonical(e, out)
                }
                out.append(']')
            }
            is JsonObject -> {
                out.append('{')
                var first = true
                for (key in element.keys.sorted()) {
                    if (!first) out.append(',')
                    first = false
                    quote(key, out)
                    out.append(':')
                    canonical(element.getValue(key), out)
                }
                out.append('}')
            }
        }
    }

    /** A JSON string literal with the escapes of ECMAScript's JSON.stringify. */
    fun quote(text: String): String = StringBuilder(text.length + 2).also { quote(text, it) }.toString()

    fun quote(text: String, out: StringBuilder) {
        out.append('"')
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\b' -> out.append("\\b")
                c == '\u000C' -> out.append("\\f")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> unicodeEscape(c, out)
                c.isHighSurrogate() -> {
                    if (i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                        out.append(c).append(text[i + 1])
                        i++
                    } else {
                        unicodeEscape(c, out)
                    }
                }
                c.isLowSurrogate() -> unicodeEscape(c, out)
                else -> out.append(c)
            }
            i++
        }
        out.append('"')
    }

    private fun unicodeEscape(c: Char, out: StringBuilder) {
        val code = c.code
        out.append("\\u")
            .append(HEX[(code ushr 12) and 0xf]).append(HEX[(code ushr 8) and 0xf])
            .append(HEX[(code ushr 4) and 0xf]).append(HEX[code and 0xf])
    }

    /** Trim with the white space and line terminator set of ECMAScript's String.prototype.trim. */
    fun trim(text: String): String {
        var start = 0
        var end = text.length
        while (start < end && isSpace(text[start])) start++
        while (end > start && isSpace(text[end - 1])) end--
        return text.substring(start, end)
    }

    internal fun isSpace(c: Char): Boolean = when (c) {
        '\t', '\n', '\u000B', '\u000C', '\r', ' ', ' ', ' ', ' ', ' ', ' ', ' ', '　', '﻿' -> true
        else -> c in ' '..' '
    }
}

/**
 * Pattern fragments with one meaning on every regex engine. The shorthand classes differ between the
 * JVM, Android and ECMAScript (word boundary and digits are Unicode-aware on some and ASCII on others),
 * so the rules spell them out.
 */
internal object Rx {
    /** An ASCII digit. */
    const val D = "[0-9]"

    private const val W = "[A-Za-z0-9_]"

    /** Word boundary between an ASCII word character and anything else. */
    const val B = "(?:(?<=$W)(?!$W)|(?<!$W)(?=$W))"

    /** White space as ECMAScript defines it. */
    const val S = "[ \\t\\n\\u000B\\f\\r\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]"

    /** Anything but white space. */
    const val NS = "[^ \\t\\n\\u000B\\f\\r\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]"

    fun of(pattern: String): Regex = Regex(pattern)

    /** Case-insensitive beyond ASCII (ä and Ä): the option is given as a flag, which every engine accepts. */
    fun ofIgnoreCase(pattern: String): Regex = Regex(pattern, RegexOption.IGNORE_CASE)
}
