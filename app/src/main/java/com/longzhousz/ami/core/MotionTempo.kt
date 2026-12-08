package com.longzhousz.ami.core

enum class MotionTempo(
    val id: String,
) {
    Default("default"),
    Quick("quick"),
    ;

    companion object {
        const val PREFERENCE_KEY = "motionTempo"

        fun fromId(id: String?): MotionTempo? = entries.firstOrNull { it.id == id }
    }
}
