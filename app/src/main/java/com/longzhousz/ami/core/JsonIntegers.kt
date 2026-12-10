package com.longzhousz.ami.core

internal fun jsonLong(value: Any?): Long? =
    when (value) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }

internal fun jsonInt(
    value: Any?,
    range: IntRange,
): Int? = jsonLong(value)?.takeIf { it in range }?.toInt()
