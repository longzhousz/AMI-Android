package com.longzhousz.ami.core.experience

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperienceLayoutTest {
    private val catalog = ExperienceCatalog()
    private val baseline = listOf(ExperienceComponent("shelf", "album_shelf", mapOf("source" to "local", "cover" to "large")))

    @Test fun retiredLocalPlaylistControlLeavesOtherSavedControlsInOrder() {
        val oldControls = listOf("library_mode", "library_playlists", "source_switch").map { ExperienceComponent(it, it) }
        val saved = NamedExperience("layout", "自定义曲库", ExperienceLayout(mapOf(ExperiencePage.SHELL to oldControls)))
        val restored = ExperienceDocument.decode(ExperienceDocument(listOf(saved), saved.id).encode())
        assertEquals(saved.id, restored.activeId)
        assertEquals(
            listOf("library_mode", "source_switch"),
            restored.saved
                .single()
                .layout.pages
                .getValue(ExperiencePage.SHELL)
                .map { it.id },
        )
        assertFalse(catalog.editableTypes(ExperiencePage.SHELL).any { it.id == "library_playlists" })
    }

    @Test fun catalogDescribesOptionsBindingsAndOptionalComponents() {
        val library = catalog.describe(ExperiencePage.LIBRARY)
        val components = library.getJSONArray("components").objects().associateBy { it.getString("type") }
        val scope = components.getValue("album_shelf").getJSONObject("properties")
        assertEquals(setOf("local", "netease"), scope.getJSONObject("source").getJSONArray("allowedValues").strings())
        assertEquals(setOf("compact", "large"), scope.getJSONObject("cover").getJSONArray("allowedValues").strings())
        assertFalse(components.getValue("native_library").getBoolean("editable"))
        val click = components.getValue("action_button").getJSONObject("events").getJSONArray("click")
        assertEquals(setOf("replay_current_line", "previous_lyric_line", "next_lyric_line", "shuffle_local_favorites"), click.strings())
        for (binding in click.strings()) {
            assertTrue(catalog.isRenderable(ExperiencePage.PLAYER, ExperienceComponent("step", "action_button", binding = binding)))
        }
        val capabilities = library.getJSONArray("capabilities").objects().map { it.getString("id") }
        assertTrue(capabilities.containsAll(listOf("current_track", "current_lyric_line", "local_favorites", "netease_favorites")))

        val duration = ExperienceComponent("duration", "track_duration")
        val debug = ExperienceCatalog(includeTrackDuration = true)
        assertFalse(catalog.isRenderable(ExperiencePage.PLAYER, duration))
        assertTrue(debug.isRenderable(ExperiencePage.PLAYER, duration))
        assertTrue(
            debug
                .describe(ExperiencePage.PLAYER)
                .getJSONArray("components")
                .objects()
                .any { it.getString("type") == duration.type },
        )
        assertEquals(
            ExperienceEdit.Applied(ExperienceLayout(mapOf(ExperiencePage.PLAYER to listOf(duration)))),
            debug.editLayout(ExperienceLayout(), ExperiencePage.PLAYER, emptyList(), JSONArray("""[{"op":"add","id":"duration","type":"track_duration"}]""")),
        )
    }

    @Test fun sourceChangeAndMoveKeepTheButtonBindingAndOtherProperties() {
        val edits =
            JSONArray(
                """
                [
                  {"op":"add","id":"shuffle","type":"action_button","properties":{"label":"随机播本地收藏"}},
                  {"op":"bind","id":"shuffle","binding":"shuffle_local_favorites"},
                  {"op":"move","id":"shuffle","index":0},
                  {"op":"configure","id":"shelf","properties":{"source":"netease"}}
                ]
                """.trimIndent(),
            )
        val button = ExperienceComponent("shuffle", "action_button", mapOf("label" to "随机播本地收藏"), "shuffle_local_favorites")
        val shelf = baseline.single().copy(properties = mapOf("source" to "netease", "cover" to "large"))
        val expected = ExperienceLayout(mapOf(ExperiencePage.LIBRARY to listOf(button, shelf)))
        assertEquals(ExperienceEdit.Applied(expected), catalog.editLayout(ExperienceLayout(), ExperiencePage.LIBRARY, baseline, edits))

        val unbind = JSONArray("""[{"op":"bind","id":"shuffle","binding":null}]""")
        val unbound = expected.copy(pages = mapOf(ExperiencePage.LIBRARY to listOf(button.copy(binding = null), shelf)))
        assertEquals(ExperienceEdit.Applied(unbound), catalog.editLayout(expected, ExperiencePage.LIBRARY, baseline, unbind))
    }

    @Test fun firstEditAppendsToTheEditableOrderWhenTheNativeLibraryIsVisible() {
        val page = ExperiencePage.LIBRARY
        val layout = ExperienceLayout()
        val nativeLibrary = ExperienceComponent("library", "native_library")
        val stock = listOf(nativeLibrary)
        val initial = ExperiencePageProjection(catalog, page, layout, stock, stockOnly = false)
        val initialInfo = initial.describe()
        assertEquals("native_default", initialInfo.getString("layoutMode"))
        assertTrue(initialInfo.getBoolean("firstEditShowsCustom"))
        assertEquals("library", initialInfo.getJSONArray("instances").getJSONObject(0).getString("id"))
        assertFalse(initialInfo.getJSONArray("instances").getJSONObject(0).getBoolean("editable"))
        assertEquals(0, initialInfo.getJSONArray("editableInstances").length())

        val edit = """{"op":"add","id":"shuffle","type":"action_button","properties":{"label":"随机播放"},"binding":"shuffle_local_favorites"}"""
        val rejected = catalog.editLayout(layout, page, initial.editableInstances, JSONArray().put(JSONObject(edit).put("index", 1)))
        assertEquals(ExperienceEdit.Rejected("invalid_index", 0, "shuffle"), rejected)

        val applied = catalog.editLayout(layout, page, initial.editableInstances, JSONArray().put(JSONObject(edit))) as ExperienceEdit.Applied
        val custom = ExperiencePageProjection(catalog, page, applied.layout, stock, stockOnly = false).describe()
        assertEquals("custom", custom.getString("layoutMode"))
        assertEquals("shuffle", custom.getJSONArray("editableInstances").getJSONObject(0).getString("id"))
        assertEquals("shuffle_local_favorites", custom.getJSONArray("instances").getJSONObject(0).getString("binding"))
        assertTrue("open_native_library" in custom.getJSONArray("fixedControls").strings())

        val browse = ExperiencePageProjection(catalog, page, applied.layout, stock, stockOnly = true).describe()
        assertEquals("native_browse", browse.getString("layoutMode"))
        assertFalse(browse.getBoolean("editable"))
        assertEquals("library", browse.getJSONArray("instances").getJSONObject(0).getString("id"))
        assertEquals(0, browse.getJSONArray("editableInstances").length())
        assertTrue("return_to_custom_library" in browse.getJSONArray("fixedControls").strings())
    }

    @Test fun anchorsUseTheCurrentOrderWithinTheBatchAndKeepTheBinding() {
        val page = ExperiencePage.PLAYER
        val cover = ExperienceComponent("cover", "cover")
        val controls = ExperienceComponent("controls", "play_controls")
        val lyrics = ExperienceComponent("lyrics", "lyrics")
        val replay = ExperienceComponent("replay", "action_button", binding = "replay_current_line")
        val edits =
            JSONArray(
                """
                [
                  {"op":"add","id":"lyrics","type":"lyrics","afterId":"cover"},
                  {"op":"add","id":"replay","type":"action_button","afterId":"lyrics","binding":"replay_current_line"},
                  {"op":"move","id":"controls","beforeId":"cover"},
                  {"op":"move","id":"cover","afterId":"replay"}
                ]
                """.trimIndent(),
            )
        val expected = ExperienceLayout(mapOf(page to listOf(controls, lyrics, replay, cover)))
        assertEquals(ExperienceEdit.Applied(expected), catalog.editLayout(ExperienceLayout(), page, listOf(cover, controls), edits))
    }

    @Test fun invalidAnchorsRejectTheWholeEdit() {
        val page = ExperiencePage.LIBRARY
        val layout = ExperienceLayout(mapOf(page to baseline))
        val invalid =
            listOf(
                """{"op":"move","id":"shelf","afterId":"shelf"}""",
                """{"op":"add","id":"button","type":"action_button","beforeId":"library"}""",
                """{"op":"add","id":"button","type":"action_button","beforeId":null}""",
                """{"op":"move","id":"shelf","beforeId":"added","afterId":"added"}""",
                """{"op":"move","id":"shelf","beforeId":"added","index":1}""",
                """{"op":"move","id":"shelf","afterId":"removed"}""",
            )
        for (operation in invalid) {
            val edits =
                JSONArray(
                    """[{"op":"add","id":"added","type":"action_button"},{"op":"add","id":"removed","type":"action_button"},""" +
                        """{"op":"remove","id":"removed"},$operation]""",
                )
            assertEquals(operation, ExperienceEdit.Rejected("invalid_anchor", 3, JSONObject(operation).getString("id")), catalog.editLayout(layout, page, emptyList(), edits))
            assertEquals(baseline, layout.pages.getValue(page))
        }
    }

    @Test fun aRegisteredComponentUsesTheSameDiscoveryAndEditPaths() {
        val custom =
            ExperienceCatalog.ComponentType(
                id = "favorite_count",
                description = "显示本地收藏数量。",
                pages = setOf(ExperiencePage.LIBRARY),
                properties = mapOf("style" to ExperienceCatalog.Property("显示方式", "number", listOf("number", "summary"))),
                reads = listOf("local_favorites"),
            )
        val extended = ExperienceCatalog(additionalComponents = listOf(custom))
        val components = extended.describe().getJSONArray("components").objects()
        val descriptor = components.single { it.getString("type") == custom.id }
        assertEquals(
            setOf("number", "summary"),
            descriptor
                .getJSONObject("properties")
                .getJSONObject("style")
                .getJSONArray("allowedValues")
                .strings(),
        )
        assertEquals(setOf("local_favorites"), descriptor.getJSONArray("reads").strings())

        val operation = JSONArray("""[{"op":"add","id":"count","type":"favorite_count","properties":{"style":"summary"}}]""")
        val component = ExperienceComponent("count", custom.id, mapOf("style" to "summary"))
        val expected = ExperienceLayout(mapOf(ExperiencePage.LIBRARY to listOf(component)))
        assertEquals(ExperienceEdit.Applied(expected), extended.editLayout(ExperienceLayout(), ExperiencePage.LIBRARY, emptyList(), operation))
        assertFalse(catalog.isRenderable(ExperiencePage.LIBRARY, component))
        assertTrue(extended.isRenderable(ExperiencePage.LIBRARY, component))
    }

    @Test fun replacingAnInstanceKeepsItsIdAndPosition() {
        val player = listOf(ExperienceComponent("cover", "cover", mapOf("size" to "large")), ExperienceComponent("lyrics", "lyrics"))
        val replace = JSONArray("""[{"op":"replace","id":"cover","type":"action_button","binding":"replay_current_line"}]""")
        val button = ExperienceComponent("cover", "action_button", binding = "replay_current_line")
        val expected = ExperienceLayout(mapOf(ExperiencePage.PLAYER to listOf(button, player.last())))
        assertEquals(ExperienceEdit.Applied(expected), catalog.editLayout(ExperienceLayout(), ExperiencePage.PLAYER, player, replace))
    }

    @Test fun invalidOperationsCannotIntroduceForeignDataOrChangeAnUnrelatedInstance() {
        val scenarios =
            listOf(
                """[{"op":"configure","id":"shelf","properties":{"source":"qq"}}]""" to "invalid_properties",
                """[{"op":"configure","id":"shelf","properties":{"source":10}}]""" to "invalid_properties",
                """[{"op":"configure","id":"shelf","properties":{"songId":"1000"}}]""" to "invalid_properties",
                """[{"op":"remove","id":"missing"}]""" to "unknown_instance",
                """[{"op":"move","id":"shelf","index":0.5}]""" to "invalid_index",
                """[{"op":"move","id":"shelf","index":"0"}]""" to "invalid_index",
                """[{"op":"move","id":"shelf","index":4294967296}]""" to "invalid_index",
                """[{"op":"add","id":"other","type":"cover"}]""" to "invalid_placement",
                """[{"op":"add","id":"other","type":"qq_playlist"}]""" to "unknown_component",
                """[{"op":"bind","id":"shelf","binding":"replay_current_line"}]""" to "invalid_binding",
                """[{"op":"add","id":"button","type":"action_button","binding":"read_cookie"}]""" to "invalid_binding",
                """[{"op":"add","id":"button","type":"action_button","properties":{"label":"/music/demo.mp3"}}]""" to "invalid_operation",
                """[{"op":"remove","id":"shelf"},{"op":"add","id":"shelf","type":"album_shelf"}]""" to "duplicate_instance",
            )
        scenarios.forEach { (operations, code) ->
            val edits = JSONArray(operations)
            assertEquals(operations, ExperienceEdit.Rejected(code, edits.length() - 1, edits.getJSONObject(edits.length() - 1).getString("id")), catalog.editLayout(ExperienceLayout(), ExperiencePage.LIBRARY, baseline, edits))
        }
    }

    @Test fun scopeAndLimitsAreCheckedBeforePublishing() {
        val add = JSONArray("""[{"op":"add","id":"shortcut","type":"action_button"}]""")
        assertEquals(ExperienceEdit.Rejected("page_read_only"), catalog.editLayout(ExperienceLayout(), ExperiencePage.OTHER, emptyList(), add))
        val stock = listOf(ExperienceComponent("native", "native_library"))
        assertEquals(ExperienceEdit.Rejected("invalid_placement"), catalog.editLayout(ExperienceLayout(), ExperiencePage.LIBRARY, stock, add))
        val other = ExperienceLayout(mapOf(ExperiencePage.PLAYER to listOf(ExperienceComponent("shortcut", "cover"))))
        assertEquals(ExperienceEdit.Rejected("duplicate_instance", 0, "shortcut"), catalog.editLayout(other, ExperiencePage.LIBRARY, baseline, add))

        val full = List(ExperienceLimits.COMPONENTS_PER_PAGE) { ExperienceComponent("button$it", "action_button") }
        assertEquals(ExperienceEdit.Rejected("layout_limit", 0, "shortcut"), catalog.editLayout(ExperienceLayout(), ExperiencePage.LIBRARY, full, add))
        val tooMany = JSONArray(List(ExperienceLimits.OPERATIONS + 1) { add.getJSONObject(0) })
        assertEquals(ExperienceEdit.Rejected("invalid_operation"), catalog.editLayout(ExperienceLayout(), ExperiencePage.LIBRARY, baseline, tooMany))
        assertFalse(catalog.isRenderable(ExperiencePage.PLAYER, ExperienceComponent("button", "action_button", mapOf("label" to "a".repeat(49)))))
    }

    @Test fun shellUsesStableIdsAndCanClearAndRestoreControlsWithoutChangingPageLayouts() {
        val layout = ExperienceLayout(mapOf(ExperiencePage.LIBRARY to baseline), setOf("local"))
        assertEquals(experienceControlDefaults, layout.shell)
        assertTrue(layout.shell.all { it.id == it.type })
        assertTrue(layout.shell.size > ExperienceLimits.COMPONENTS_PER_PAGE)
        val edits =
            JSONArray(
                """[{"op":"configure","id":"ami_assistant","properties":{"position":"bottom_start","icon":"music","label":"聊聊"}},""" +
                    """{"op":"clear_optional"}]""",
            )
        val cleared = (catalog.shellEdit(layout, edits) as ExperienceEdit.Applied).layout
        val assistant = ExperienceComponent("ami_assistant", "ami_assistant", mapOf("position" to "bottom_start", "icon" to "music", "label" to "聊聊"))
        assertEquals(listOf(assistant), cleared.pages[ExperiencePage.SHELL])
        assertEquals(listOf(assistant), cleared.shell)
        assertEquals(baseline, cleared.pages[ExperiencePage.LIBRARY])
        assertEquals(setOf("local"), cleared.hiddenSources)
        assertFalse(cleared.hasControl("library_search"))

        val restore =
            JSONArray(
                """[{"op":"add","id":"library_search","type":"library_search","properties":{}},""" +
                    """{"op":"move","id":"library_search","beforeId":"ami_assistant"},""" +
                    """{"op":"configure","id":"ami_assistant","properties":{"label":""}}]""",
            )
        val restored = (catalog.shellEdit(cleared, restore) as ExperienceEdit.Applied).layout
        assertTrue(restored.hasControl("library_search"))
        assertFalse(restored.showsPageContent(ExperiencePage.PLAYER))
        assertEquals(listOf("library_search", "ami_assistant"), restored.shell.map { it.id })
        assertEquals(assistant.properties + ("label" to ""), restored.shell.last().properties)
    }

    @Test fun invalidAssistantEditsRejectTheWholeShellBatch() {
        val layout = ExperienceLayout()
        val rejected =
            mapOf(
                """{"op":"remove","id":"ami_assistant"}""" to "assistant_required",
                """{"op":"replace","id":"ami_assistant","type":"ami_assistant"}""" to "assistant_required",
                """{"op":"bind","id":"ami_assistant","binding":null}""" to "assistant_required",
                """{"op":"add","id":"assistant2","type":"ami_assistant"}""" to "duplicate_instance",
                """{"op":"add","id":"ami_assistant","type":"ami_assistant"}""" to "duplicate_instance",
                """{"op":"configure","id":"ami_assistant","properties":{"position":"center"}}""" to "invalid_properties",
                """{"op":"configure","id":"ami_assistant","properties":{"icon":"heart"}}""" to "invalid_properties",
                """{"op":"configure","id":"ami_assistant","properties":{"label":"   "}}""" to "invalid_properties",
                """{"op":"clear_optional","id":"ami_assistant"}""" to "invalid_operation",
                """{"op":"hide_source","id":"qq_fixture"}""" to "unknown_source",
            )
        for ((operation, reason) in rejected) {
            val operations = JSONArray("""[{"op":"hide_source","id":"netease"},{"op":"remove","id":"library_search"},$operation]""")
            assertEquals(operation, ExperienceEdit.Rejected(reason, 2, JSONObject(operation).opt("id") as? String), catalog.shellEdit(layout, operations))
            assertEquals(experienceControlDefaults, layout.shell)
            assertTrue(layout.hiddenSources.isEmpty())
        }
    }

    @Test fun registeredSourcesAreIndependentlyVisibleWithoutChangingTheEditableOrder() {
        val fixtureId = "fixture_source"
        val extended = ExperienceCatalog(additionalSources = mapOf(fixtureId to ExperienceCatalog.Source("夹具来源", "仅用于布局验证。")))
        val neteaseShelf = ExperienceComponent("online-shelf", "album_shelf", mapOf("source" to "netease"))
        val shuffle = ExperienceComponent("shuffle", "action_button", binding = "shuffle_local_favorites")
        val components = baseline + listOf(neteaseShelf, shuffle)
        val layout = ExperienceLayout(mapOf(ExperiencePage.LIBRARY to components))
        val operations = JSONArray("""[{"op":"hide_source","id":"local"},{"op":"hide_source","id":"$fixtureId"}]""")
        val edited = (extended.shellEdit(layout, operations) as ExperienceEdit.Applied).layout
        assertEquals(setOf("local", fixtureId), edited.hiddenSources)
        assertEquals(layout.pages, edited.pages)
        assertEquals(layout.shell, edited.shell)
        val projection = ExperiencePageProjection(extended, ExperiencePage.LIBRARY, edited, emptyList(), stockOnly = false)
        assertEquals(listOf(neteaseShelf), projection.displayedInstances)
        assertEquals(components, projection.editableInstances)
        val info = projection.describe()
        val sources = info.getJSONArray("sources").objects().associateBy { it.getString("id") }
        assertEquals("夹具来源", sources.getValue(fixtureId).getString("name"))
        assertFalse(sources.getValue(fixtureId).getBoolean("visible"))
        assertTrue(sources.getValue("netease").getBoolean("visible"))
        assertEquals(layout.shell.map { it.id }, info.getJSONArray("shell").objects().map { it.getString("id") })

        val show = JSONArray("""[{"op":"show_source","id":"local"}]""")
        val restored = (extended.shellEdit(edited, show) as ExperienceEdit.Applied).layout
        assertEquals(setOf(fixtureId), restored.hiddenSources)
        assertEquals(components, ExperiencePageProjection(extended, ExperiencePage.LIBRARY, restored, emptyList(), stockOnly = false).displayedInstances)
    }

    private fun ExperienceCatalog.shellEdit(
        layout: ExperienceLayout,
        operations: JSONArray,
    ): ExperienceEdit = editLayout(layout, ExperiencePage.SHELL, emptyList(), operations)

    private fun JSONArray.objects(): List<JSONObject> = List(length(), ::getJSONObject)

    private fun JSONArray.strings(): Set<String> = (0 until length()).map(::getString).toSet()
}
