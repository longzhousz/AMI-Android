package com.longzhousz.ami.core

fun jsonLong(value: Any?): Long? =
    when (value) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }

fun jsonInt(
    value: Any?,
    range: IntRange,
): Int? = jsonLong(value)?.takeIf { it in range }?.toInt()
