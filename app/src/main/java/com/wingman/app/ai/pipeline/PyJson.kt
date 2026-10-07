package com.wingman.app.ai.pipeline

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.BigInteger

/** A JSON syntax error, with Python's `json` message and position (so retry prompts read the same). */
internal class JsonDecodeException(val msg: String, val pos: Int) : Exception("$msg at $pos")

/**
 * A port of Python's `json.JSONDecoder().raw_decode`: reads the first JSON value at the start of [s] and
 * ignores whatever follows. Strict like Python's default decoder (no control characters inside strings,
 * no trailing commas), and like Python it also accepts `NaN`, `Infinity` and `-Infinity`.
 * Integers become Long (or BigInteger) primitives and other numbers Double primitives, so int vs float
 * survives (see [isIntegerLiteral]).
 */
internal object PyJson {
    fun rawDecode(s: String): Pair<JsonElement, Int> = Scanner(s).scanOnce(0)

    private class Scanner(private val s: String) {
        private val end = s.length

        fun scanOnce(idx: Int): Pair<JsonElement, Int> {
            if (idx >= end) throw JsonDecodeException("Expecting value", idx)
            return when (val c = s[idx]) {
                '"' -> scanString(idx + 1).let { (str, next) -> JsonPrimitive(str) to next }
                '{' -> parseObject(idx + 1)
                '[' -> parseArray(idx + 1)
                'n' -> literal(idx, "null", JsonNull)
                't' -> literal(idx, "true", JsonPrimitive(true))
                'f' -> literal(idx, "false", JsonPrimitive(false))
                'N' -> literal(idx, "NaN", JsonPrimitive(Double.NaN))
                'I' -> literal(idx, "Infinity", JsonPrimitive(Double.POSITIVE_INFINITY))
                else -> {
                    if (c == '-' && s.startsWith("-Infinity", idx)) {
                        JsonPrimitive(Double.NEGATIVE_INFINITY) to idx + 9
                    } else {
                        number(idx) ?: throw JsonDecodeException("Expecting value", idx)
                    }
                }
            }
        }

        private fun literal(idx: Int, word: String, value: JsonElement): Pair<JsonElement, Int> {
            if (!s.startsWith(word, idx)) throw JsonDecodeException("Expecting value", idx)
            return value to idx + word.length
        }

        /** Python's NUMBER_RE: `(-?(?:0|[1-9]\d*))(\.\d+)?([eE][-+]?\d+)?`, ASCII digits only. */
        private fun number(start: Int): Pair<JsonElement, Int>? {
            var i = start
            if (i < end && s[i] == '-') i++
            if (i < end && s[i] == '0') {
                i++
            } else if (i < end && s[i] in '1'..'9') {
                while (i < end && s[i].isAsciiDigit()) i++
            } else {
                return null
            }
            var isFloat = false
            if (i + 1 < end && s[i] == '.' && s[i + 1].isAsciiDigit()) {
                i += 2
                while (i < end && s[i].isAsciiDigit()) i++
                isFloat = true
            }
            if (i < end && (s[i] == 'e' || s[i] == 'E')) {
                var j = i + 1
                if (j < end && (s[j] == '+' || s[j] == '-')) j++
                val digitsStart = j
                while (j < end && s[j].isAsciiDigit()) j++
                if (j > digitsStart) {
                    i = j
                    isFloat = true
                }
            }
            val text = s.substring(start, i)
            val value = if (isFloat) {
                JsonPrimitive(text.toDouble())
            } else {
                val big = BigInteger(text)
                if (big.bitLength() < 64) JsonPrimitive(big.toLong()) else JsonPrimitive(big)
            }
            return value to i
        }

        private fun skipWs(from: Int): Int {
            var i = from
            while (i < end && s[i].let { it == ' ' || it == '\t' || it == '\n' || it == '\r' }) i++
            return i
        }

        /** [begin] is just after the opening quote. */
        private fun scanString(begin: Int): Pair<String, Int> {
            val sb = StringBuilder()
            var i = begin
            while (true) {
                if (i >= end) throw JsonDecodeException("Unterminated string starting at", begin - 1)
                val c = s[i]
                when {
                    c == '"' -> return sb.toString() to i + 1
                    c.code < 0x20 -> throw JsonDecodeException("Invalid control character at", i)
                    c != '\\' -> {
                        sb.append(c)
                        i++
                    }
                    else -> {
                        i++
                        if (i >= end) throw JsonDecodeException("Unterminated string starting at", begin - 1)
                        when (val e = s[i]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = if (i + 5 <= end) s.substring(i + 1, i + 5) else ""
                                if (hex.length != 4 || hex.any { Character.digit(it, 16) < 0 || it.code > 0x7f }) {
                                    throw JsonDecodeException("Invalid \\uXXXX escape", i - 1)
                                }
                                sb.append(hex.toInt(16).toChar())
                                i += 4
                            }
                            else -> throw JsonDecodeException("Invalid \\escape", i - 1)
                        }
                        i++
                    }
                }
            }
        }

        /** [start] is just after `{`. */
        private fun parseObject(start: Int): Pair<JsonElement, Int> {
            val map = LinkedHashMap<String, JsonElement>()
            var i = skipWs(start)
            if (i >= end || s[i] != '}') {
                while (i < end) {
                    if (s[i] != '"') throw JsonDecodeException("Expecting property name enclosed in double quotes", i)
                    val (key, afterKey) = scanString(i + 1)
                    i = skipWs(afterKey)
                    if (i >= end || s[i] != ':') throw JsonDecodeException("Expecting ':' delimiter", i)
                    i = skipWs(i + 1)
                    val (value, afterValue) = scanOnce(i)
                    map[key] = value
                    i = skipWs(afterValue)
                    if (i < end && s[i] == '}') break
                    if (i >= end || s[i] != ',') throw JsonDecodeException("Expecting ',' delimiter", i)
                    val comma = i
                    i = skipWs(i + 1)
                    if (i < end && s[i] == '}') {
                        throw JsonDecodeException("Illegal trailing comma before end of object", comma)
                    }
                }
                if (i >= end || s[i] != '}') {
                    throw JsonDecodeException("Expecting property name enclosed in double quotes", i)
                }
            }
            return JsonObject(map) to i + 1
        }

        /** [start] is just after `[`. */
        private fun parseArray(start: Int): Pair<JsonElement, Int> {
            val list = ArrayList<JsonElement>()
            var i = skipWs(start)
            if (i >= end || s[i] != ']') {
                while (i < end) {
                    val (value, afterValue) = scanOnce(i)
                    list.add(value)
                    i = skipWs(afterValue)
                    if (i < end && s[i] == ']') break
                    if (i >= end || s[i] != ',') throw JsonDecodeException("Expecting ',' delimiter", i)
                    val comma = i
                    i = skipWs(i + 1)
                    if (i < end && s[i] == ']') {
                        throw JsonDecodeException("Illegal trailing comma before end of array", comma)
                    }
                }
                if (i >= end || s[i] != ']') throw JsonDecodeException("Expecting value", i)
            }
            return JsonArray(list) to i + 1
        }
    }
}

private fun Char.isAsciiDigit() = this in '0'..'9'

// ---------------------------------------------------------------- Python-flavoured helpers on JsonElement

/** True for a JSON number primitive (not a string, boolean or null). */
internal fun JsonElement?.isNumber(): Boolean =
    this is JsonPrimitive && this !is JsonNull && !isString && content != "true" && content != "false"

internal fun JsonElement?.isBoolean(): Boolean =
    this is JsonPrimitive && this !is JsonNull && !isString && (content == "true" || content == "false")

/** A number written without a fraction or exponent (Python `int`). */
internal fun JsonElement?.isIntegerLiteral(): Boolean =
    isNumber() && (this as JsonPrimitive).content.none { it == '.' || it == 'E' || it == 'e' || it == 'N' || it == 'I' }

/** The numeric value, or null for non-numbers and NaN/Infinity. */
internal fun JsonElement?.decimalValue(): BigDecimal? {
    if (!isNumber()) return null
    val c = (this as JsonPrimitive).content
    return if (c.contains('N') || c.contains('I')) null else BigDecimal(c)
}

/** jsonschema's "integer": an int, or a float with no fractional part (never a boolean). */
internal fun JsonElement?.isSchemaInteger(): Boolean {
    val d = decimalValue() ?: return false
    return d.signum() == 0 || d.stripTrailingZeros().scale() <= 0
}

/** The integer value of a [isSchemaInteger] element when it fits in a Long. */
internal fun JsonElement?.longValueOrNull(): Long? {
    if (!isSchemaInteger()) return null
    return try {
        decimalValue()!!.toBigIntegerExact().longValueExact()
    } catch (_: ArithmeticException) {
        null
    }
}

internal fun JsonElement?.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Python's `repr()` of the value Python's json module would have produced. */
internal fun pyRepr(e: JsonElement?): String = when {
    e == null || e is JsonNull -> "None"
    e is JsonObject -> e.entries.joinToString(", ", "{", "}") { (k, v) -> pyReprString(k) + ": " + pyRepr(v) }
    e is JsonArray -> e.joinToString(", ", "[", "]") { pyRepr(it) }
    e is JsonPrimitive && e.isString -> pyReprString(e.content)
    e.isBoolean() -> if ((e as JsonPrimitive).content == "true") "True" else "False"
    e.isIntegerLiteral() -> (e as JsonPrimitive).content
    else -> pyFloatRepr((e as JsonPrimitive).content.toDouble())
}

/** Python's `str()`: strings as-is, everything else as [pyRepr]. */
internal fun pyStr(e: JsonElement?): String = e.stringOrNull() ?: pyRepr(e)

internal fun pyReprString(s: String): String {
    val quote = if (s.contains('\'') && !s.contains('"')) '"' else '\''
    val sb = StringBuilder().append(quote)
    for (c in s) {
        when {
            c == quote || c == '\\' -> sb.append('\\').append(c)
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c.code < 0x20 || c.code in 0x7f..0xa0 -> sb.append("\\x%02x".format(java.util.Locale.ROOT, c.code))
            else -> sb.append(c)
        }
    }
    return sb.append(quote).toString()
}

/** Python's float repr: shortest round-trip digits, exponent form below 1e-4 and from 1e16. */
internal fun pyFloatRepr(d: Double): String {
    if (d.isNaN()) return "nan"
    if (d.isInfinite()) return if (d > 0) "inf" else "-inf"
    if (d == 0.0) return if (1.0 / d < 0) "-0.0" else "0.0"
    val bd = BigDecimal(d.toString()).stripTrailingZeros()
    val digits = bd.unscaledValue().abs().toString()
    val exp = digits.length - 1 - bd.scale() // decimal exponent of the first digit
    val sign = if (d < 0) "-" else ""
    return if (exp < -4 || exp >= 16) {
        val mantissa = if (digits.length == 1) digits else digits[0] + "." + digits.substring(1)
        sign + mantissa + "e" + (if (exp < 0) "-" else "+") + "%02d".format(java.util.Locale.ROOT, kotlin.math.abs(exp))
    } else {
        val plain = bd.abs().toPlainString()
        sign + if (plain.contains('.')) plain else "$plain.0"
    }
}

/** Python `==` between two JSON values (1 == 1.0, True == 1; a missing value is None). */
internal fun pyEquals(a: JsonElement?, b: JsonElement?): Boolean {
    val x = a ?: JsonNull
    val y = b ?: JsonNull
    if (x is JsonNull || y is JsonNull) return x is JsonNull && y is JsonNull
    if (x is JsonObject || y is JsonObject) {
        if (x !is JsonObject || y !is JsonObject || x.keys != y.keys) return false
        return x.keys.all { pyEquals(x[it], y[it]) }
    }
    if (x is JsonArray || y is JsonArray) {
        if (x !is JsonArray || y !is JsonArray || x.size != y.size) return false
        return x.indices.all { pyEquals(x[it], y[it]) }
    }
    x as JsonPrimitive
    y as JsonPrimitive
    if (x.isString || y.isString) return x.isString && y.isString && x.content == y.content
    val nx = numericForEquality(x)
    val ny = numericForEquality(y)
    if (nx == null || ny == null) {
        // NaN != anything; infinities equal themselves.
        val dx = x.content.toDoubleOrNull()
        val dy = y.content.toDoubleOrNull()
        return dx != null && dy != null && !dx.isNaN() && dx == dy
    }
    return nx.compareTo(ny) == 0
}

private fun numericForEquality(p: JsonPrimitive): BigDecimal? = when (p.content) {
    "true" -> BigDecimal.ONE
    "false" -> BigDecimal.ZERO
    else -> p.decimalValue()
}
