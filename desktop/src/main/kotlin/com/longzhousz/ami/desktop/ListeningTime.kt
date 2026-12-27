package com.longzhousz.ami.desktop

import com.longzhousz.ami.COMMAND_NUMBER
import com.longzhousz.ami.commandNumber

// No capturing groups here. Both instant and saved listening commands embed this field.
internal const val LISTENING_TIME = """(?:半个?小时|一刻钟|$COMMAND_NUMBER\s*(?:分钟|个?半小时|个?小时(?:半|\s*$COMMAND_NUMBER\s*分钟)?))"""

private val hoursAndMinutes = Regex("""($COMMAND_NUMBER)\s*个?(半?)小时(半|\s*$COMMAND_NUMBER\s*分钟)?""")

internal fun listeningMinutes(input: String): Int? {
    if (input == "一刻钟") return 15
    if (input == "半小时" || input == "半个小时") return 30
    if ("小时" !in input) {
        if (!input.endsWith("分钟")) return null
        return commandNumber(input.removeSuffix("分钟").trimEnd())?.takeIf { it in 1..240 }
    }
    val (whole, half, tail) = hoursAndMinutes.matchEntire(input)?.destructured ?: return null
    val hours = commandNumber(whole)?.takeIf { it in 1..4 } ?: return null
    val minutes =
        when {
            half.isNotEmpty() && tail.isNotEmpty() -> return null
            half.isNotEmpty() || tail == "半" -> 30
            tail.isEmpty() -> 0
            else -> commandNumber(tail.removeSuffix("分钟").trim())?.takeIf { it in 1..59 } ?: return null
        }
    return (hours * 60 + minutes).takeIf { it <= 240 }
}
