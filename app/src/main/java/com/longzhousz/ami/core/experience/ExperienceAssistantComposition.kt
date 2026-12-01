package com.longzhousz.ami.core.experience

private val assistantSlots =
    mapOf(
        "assistant_title" to "对话标题",
        "assistant_edit" to "编辑当前页面",
        "assistant_undo" to "撤销最近调整",
    )

internal val assistantLayoutTypes =
    assistantSlots.map { (type, label) ->
        ExperienceCatalog.ComponentType(type, label, setOf(ExperiencePage.ASSISTANT))
    }

internal val assistantLayoutDefaults = listOf(ExperienceComponent("assistantTitle", "assistant_title"))
