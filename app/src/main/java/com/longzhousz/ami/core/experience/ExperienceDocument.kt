package com.longzhousz.ami.core.experience

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Versioned on-disk layout data. Runtime media and accounts are never part of this document. */
internal data class ExperienceDocument(
    val saved: List<NamedExperience> = emptyList(),
    val activeId: String? = null,
) {
    fun encode(): String =
        JSONObject()
            .put("version", VERSION)
            .put("activeId", activeId ?: JSONObject.NULL)
            .put("saved", JSONArray(saved.map(::encodeExperience)))
            .toString()

    companion object {
        private const val VERSION = 1

        fun decode(value: String): ExperienceDocument {
            val input = JSONTokener(value)
            val root = input.nextValue() as? JSONObject ?: throw IllegalArgumentException()
            require(input.nextClean() == '\u0000' && '\u0000' !in value)
            require(root.opt("version") == VERSION && root.hasOnlyExperienceFields("version", "activeId", "saved"))
            val saved = root.getJSONArray("saved")
            require(saved.length() <= ExperienceLimits.SAVED)
            val experiences = List(saved.length()) { decodeExperience(saved.getJSONObject(it)) }
            require(experiences.distinctBy(NamedExperience::id).size == experiences.size)
            require(experiences.distinctBy { it.name.lowercase() }.size == experiences.size)
            val activeId = root.optionalString("activeId")
            require(activeId == null || experiences.any { it.id == activeId })
            return ExperienceDocument(experiences, activeId)
        }

        private fun encodeExperience(experience: NamedExperience): JSONObject {
            val pages = JSONObject()
            experience.layout.pages.forEach { (page, components) ->
                pages.put(page.id, JSONArray(components.map(ExperienceComponent::toJson)))
            }
            return JSONObject().put("id", experience.id).put("name", experience.name).put("pages", pages)
        }

        private fun decodeExperience(value: JSONObject): NamedExperience {
            require(value.hasOnlyExperienceFields("id", "name", "pages"))
            val id = value.requiredId("id")
            val name = value.opt("name") as? String ?: throw IllegalArgumentException()
            require(ExperienceLimits.acceptsText(name) && name.trim() == name)
            return NamedExperience(id, name, decodeLayout(value.getJSONObject("pages")))
        }

        private fun decodeLayout(value: JSONObject): ExperienceLayout {
            val assignedIds = mutableSetOf<String>()
            val pages =
                buildMap {
                    for (key in value.keys()) {
                        val page = ExperiencePage.entries.firstOrNull { it.id == key && it.editable } ?: throw IllegalArgumentException()
                        val components = value.getJSONArray(key)
                        require(components.length() <= ExperienceLimits.COMPONENTS_PER_PAGE)
                        put(
                            page,
                            List(components.length()) { index ->
                                decodeComponent(components.getJSONObject(index)).also { require(assignedIds.add(it.id)) }
                            },
                        )
                    }
                }
            return ExperienceLayout(pages)
        }

        private fun decodeComponent(value: JSONObject): ExperienceComponent {
            require(value.hasOnlyExperienceFields("id", "type", "properties", "binding"))
            val binding = value.optionalString("binding")
            require(binding == null || ExperienceLimits.acceptsId(binding))
            val properties = value.getJSONObject("properties").readExperienceProperties() ?: throw IllegalArgumentException()
            // Validate the envelope independently of the current component registry.
            return ExperienceComponent(value.requiredId("id"), value.requiredId("type"), properties, binding)
        }

        private fun JSONObject.requiredId(key: String): String {
            val value = opt(key) as? String ?: throw IllegalArgumentException()
            require(ExperienceLimits.acceptsId(value))
            return value
        }

        private fun JSONObject.optionalString(key: String): String? = if (isNull(key)) null else opt(key) as? String ?: throw IllegalArgumentException()
    }
}
