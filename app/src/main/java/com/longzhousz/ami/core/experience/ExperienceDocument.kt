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
        private const val VERSION = 3

        fun decode(value: String): ExperienceDocument {
            val input = JSONTokener(value)
            val root = input.nextValue() as? JSONObject ?: throw IllegalArgumentException()
            require(input.nextClean() == '\u0000' && '\u0000' !in value)
            val version = root.opt("version") as? Int ?: throw IllegalArgumentException()
            require(version in 1..VERSION && root.hasOnlyExperienceFields("version", "activeId", "saved"))
            val saved = root.getJSONArray("saved")
            require(saved.length() <= ExperienceLimits.SAVED)
            val experiences = List(saved.length()) { decodeExperience(saved.getJSONObject(it), version) }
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
            return JSONObject()
                .put("id", experience.id)
                .put("name", experience.name)
                .put("pages", pages)
                .put("hiddenSources", JSONArray(experience.layout.hiddenSources.sorted()))
        }

        private fun decodeExperience(
            value: JSONObject,
            version: Int,
        ): NamedExperience {
            require(value.hasOnlyExperienceFields("id", "name", "pages", "hiddenSources"))
            require(version >= 2 || !value.has("hiddenSources"))
            val id = value.requiredId("id")
            val name = value.opt("name") as? String ?: throw IllegalArgumentException()
            require(ExperienceLimits.acceptsText(name) && name.trim() == name)
            val pages = decodePages(value.getJSONObject("pages"), version)
            val hiddenSources = if (value.has("hiddenSources")) decodeHiddenSources(value.getJSONArray("hiddenSources")) else emptySet()
            return NamedExperience(id, name, ExperienceLayout(pages, hiddenSources))
        }

        private fun decodePages(
            value: JSONObject,
            version: Int,
        ): Map<ExperiencePage, List<ExperienceComponent>> {
            val assignedIds = mutableSetOf<String>()
            return buildMap {
                for (key in value.keys()) {
                    val page = ExperiencePage.entries.firstOrNull { it.id == key && it.editable } ?: throw IllegalArgumentException()
                    require(version >= 3 || page == ExperiencePage.LIBRARY || page == ExperiencePage.PLAYER || (version == 2 && page == ExperiencePage.SHELL))
                    val ids = if (page == ExperiencePage.SHELL) mutableSetOf() else assignedIds
                    val components = value.getJSONArray(key)
                    require(components.length() <= page.componentLimit)
                    val items = List(components.length()) { decodeComponent(components.getJSONObject(it), page, ids, version) }
                    if (page in nativeSlotPages) require(items.distinctBy(ExperienceComponent::type).size == items.size)
                    val ordered = requireNotNull(items.inTreeOrder())
                    put(page, if (page == ExperiencePage.SHELL) ordered.filterNot { it.type == "library_playlists" } else ordered)
                }
            }
        }

        private fun decodeHiddenSources(value: JSONArray): Set<String> =
            buildSet {
                repeat(value.length()) { index ->
                    val id = value.opt(index) as? String ?: throw IllegalArgumentException()
                    require(ExperienceLimits.acceptsId(id) && add(id))
                }
            }

        private fun decodeComponent(
            value: JSONObject,
            page: ExperiencePage,
            assignedIds: MutableSet<String>,
            version: Int,
        ): ExperienceComponent {
            require(value.hasOnlyExperienceFields("id", "type", "properties", "binding", "parentId"))
            require(version >= 3 || !value.has("parentId"))
            val parentId = if (value.isNull("parentId")) null else value.requiredId("parentId")
            require(parentId == null || page in groupPages)
            val binding = value.optionalString("binding")
            require(binding == null || ExperienceLimits.acceptsId(binding))
            val properties = value.getJSONObject("properties").readExperienceProperties() ?: throw IllegalArgumentException()
            val id = value.requiredId("id")
            val type = value.requiredId("type")
            require(assignedIds.add(id))
            require(page != ExperiencePage.SHELL || (id == type && binding == null))
            // Validate the envelope independently of the current component registry.
            return ExperienceComponent(id, type, properties, binding, parentId)
        }

        private fun JSONObject.requiredId(key: String): String {
            val value = opt(key) as? String ?: throw IllegalArgumentException()
            require(ExperienceLimits.acceptsId(value))
            return value
        }

        private fun JSONObject.optionalString(key: String): String? = if (isNull(key)) null else opt(key) as? String ?: throw IllegalArgumentException()
    }
}
