package com.longzhousz.ami.core

import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** Bound nesting before Android's recursive JSONTokener runs. Consume exactly one object. */
fun modelJson(
    text: String,
    maxChars: Int,
    maxDepth: Int = 24,
): JSONObject? {
    if (text.length !in 2..maxChars || !text.validDepth(maxDepth)) return null
    return try {
        val input = JSONTokener(text)
        val value = input.nextValue() as? JSONObject ?: return null
        value.takeIf { input.nextClean() == '\u0000' }
    } catch (_: JSONException) {
        null
    }
}

private fun String.validDepth(limit: Int): Boolean {
    var depth = 0
    var quoted = false
    var escape = false
    for (char in this) {
        when {
            char == '\u0000' -> return false

            escape -> escape = false

            quoted && char == '\\' -> escape = true

            char == '"' -> quoted = !quoted

            quoted -> continue

            char == '{' || char == '[' -> if (++depth > limit) return false

            char == '}' || char == ']' -> if (--depth < 0) return false

            // Reject permissive parser extensions which can hide brackets from the depth check.
            char == '\'' || char == '/' || char == '#' -> return false
        }
    }
    return depth == 0 && !quoted
}
