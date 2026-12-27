package com.longzhousz.ami.desktop

import com.longzhousz.ami.core.scenes.SceneMode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class ButtonCommandsTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun withCatalog(action: suspend DesktopModel.() -> Unit) =
        runBlocking {
            val home = temporary.newFolder()
            val root = temporary.newFolder()
            listOf("River", "Light", "Side").forEach { root.silence(it) }
            Library(home).use { store ->
                store.scan(root)
                val songs = store.snapshot().songs
                store.savePlaylist("Walk", songs.map { it.id })
                store.setFavorite(songs.single { it.title == "River" }.id, true)
            }
            withContext(Dispatchers.Main) {
                val model = DesktopModel(home)
                try {
                    withTimeout(15000) {
                        while (model.busy) delay(10)
                        model.show(Panel.Assistant)
                        model.buttons.state.first { it.ready }
                        model.action()
                    }
                } finally {
                    model.shutdown()
                }
            }
        }

    private suspend fun Assistant.ask(input: String): String {
        send(input)
        while (busy) delay(5)
        return reply
    }

    private suspend fun Assistant.accept(): String {
        assertNotNull(confirmation)
        confirm()
        while (busy) delay(5)
        return reply
    }

    @Test
    fun aNamedSongEnqueuesOnlyAfterConfirmationAndWillNotReplaceAnEditedQueue() =
        withCatalog {
            assertEquals(desktopText("queue.match"), assistant.ask("把「Missing」排到下一首"))
            assistant.ask("把“river”加入队尾")
            assertNotNull(assistant.confirmation)
            assertTrue(player.snapshot.tracks.isEmpty())
            assertEquals(desktopText("queue.first"), assistant.accept())
            assertFalse(player.state.value.playing)
            assistant.ask("把「Light」加入队尾")
            assertEquals(desktopText("queue.endDone"), assistant.accept())
            assistant.ask("把「Side」排到下一首")
            assertEquals(desktopText("queue.nextDone"), assistant.accept())
            assertEquals(listOf("River", "Side", "Light"), player.snapshot.tracks.map { it.title })
            assertEquals(desktopText("queue.alreadyNext"), assistant.ask("「Side」下一首播放"))
            assistant.ask("「River」加入队尾")
            val expected = player.state.value
            player.edit(1, false, expected)
            player.state.first { it.queueRevision != expected.queueRevision }
            assertContains(assistant.accept(), "已经变化")
            assertEquals(listOf("River", "Light"), player.snapshot.tracks.map { it.title })
        }

    @Test
    fun emptyFavoritesCanRecoverAfterLikingASongWithoutLosingTheDraft() =
        withCatalog {
            favorite(data.songs.single { it.title == "River" }, false)
            while (!sourcesReady) delay(5)
            val hint = desktopText("buttons.noLikes")
            assertEquals(hint, assistant.ask("从我喜欢安排半小时"))
            assertEquals(hint, assistant.ask("从我喜欢安排半小时，叫「夜读」"))
            val original = assertNotNull(buttons.state.value.draft)
            assertTrue(original.tracks.isEmpty())
            for (input in listOf("播放这版", "保存听歌按钮", "固定保存听歌按钮", "每次重选保存听歌按钮")) {
                assertEquals(hint, assistant.ask(input))
                assertNull(assistant.confirmation)
            }
            assistant.ask("修改选歌条件")
            assertEquals(original.spec, buttons.form?.spec())
            buttons.closeForm()
            assistant.ask("打开音乐库")
            assertEquals(Page.Library, page)
            favorite(data.songs.single { it.title == "Side" }, true)
            while (!sourcesReady) delay(5)
            assistant.ask("重新选曲")
            assertEquals(Page.Buttons, page)
            val restored = assertNotNull(buttons.state.value.draft)
            assertEquals(original.id, restored.id)
            assertEquals(original.spec, restored.spec)
            assertEquals("Side", restored.tracks.single().title)
            assistant.ask("保存听歌按钮")
            assertNotNull(assistant.confirmation)
            assistant.cancel()
            assertTrue(
                buttons.state.value.saved
                    .isEmpty(),
            )
            assertTrue(player.snapshot.tracks.isEmpty())
        }

    @Test
    fun manualEditsUpdateTheLastPreviewAndRetireItsOldPrompt() =
        withCatalog {
            fun current() = assertNotNull(buttons.state.value.draft)
            assistant.ask("从我喜欢安排半小时，叫「夜读」")
            val first = current()
            val ref = first.tracks.single().ref
            assertTrue(buttons.controller.exclude(first.revision, ref))
            assertEquals(desktopText("buttons.filteredOut"), assistant.replyFor(current()))
            assertTrue(buttons.controller.include(current().revision, ref))
            assertTrue(buttons.controller.reroll(current().revision))
            assertContains(assistant.replyFor(current()), "1 首")
            assistant.ask("保存听歌按钮")
            assertNotNull(assistant.confirmation)
            assertFalse(assistant.draftPromptExpired(current()))
            assertTrue(buttons.controller.exclude(current().revision, ref))
            assertTrue(assistant.draftPromptExpired(current()))
            assertEquals(desktopText("buttons.noChange"), assistant.replyFor(current()))
            assertEquals(desktopText("buttons.noChange"), assistant.accept())
            assertTrue(
                buttons.state.value.saved
                    .isEmpty(),
            )
            val answer = assistant.ask("当前音量")
            assertEquals(answer, assistant.replyFor(current()))
        }

    @Test
    fun noMatchesOfferExclusionRecoveryInsteadOfAnImpossibleConfirmation() =
        withCatalog {
            assistant.ask("从我喜欢安排半小时，叫「夜读」")
            assertEquals(desktopText("buttons.filteredOut"), assistant.ask("排除「River」"))
            assertEquals(desktopText("buttons.filteredOut"), assistant.ask("播放这版"))
            assertNull(assistant.confirmation)
            assertEquals(desktopText("buttons.empty"), assistant.ask("取消排除「River」"))
            assistant.ask("重新选曲")
            assertEquals("River", assertNotNull(buttons.state.value.draft).tracks.single().title)
        }

    @Test
    fun spokenDurationsAndOrdinalsUpdateOnlyThePreview() =
        withCatalog {
            val initial = player.state.value
            assistant.ask("从歌单「Walk」安排半小时，必选「River」，叫「第一百二天２０２６」")
            val draft = assertNotNull(buttons.state.value.draft)
            assertEquals("第一百二天２０２６", draft.spec.name)
            assertEquals(30, draft.spec.targetMinutes)
            assistant.ask("改成一小时十五分钟")
            assertEquals(
                75,
                buttons.state.value.draft
                    ?.spec
                    ?.targetMinutes,
            )
            assistant.ask("改为一个半小时")
            assertEquals(
                90,
                buttons.state.value.draft
                    ?.spec
                    ?.targetMinutes,
            )
            assistant.ask("改为２４０分钟")
            assertEquals(
                240,
                buttons.state.value.draft
                    ?.spec
                    ?.targetMinutes,
            )
            assistant.ask("把「River」移到第二首")
            val revised = assertNotNull(buttons.state.value.draft)
            assertEquals("River", revised.tracks[1].title)
            assertEquals(desktopText("buttons.draftNumber"), assistant.ask("把「River」移到第一百首"))
            for (duration in listOf("四小时半", "零小时", "零分钟", "两小时六十分钟", "一百二分钟", "一个半小时五分钟", "１小时后暂停")) {
                assistant.ask("改成$duration")
                assertSame(revised, buttons.state.value.draft, duration)
                assertNull(assistant.confirmation)
            }
            assertEquals(initial, player.state.value)
            assertTrue(
                buttons.state.value.saved
                    .isEmpty(),
            )
        }

    @Test
    fun instantPlansUseTheSameClockAndStillRequireConfirmation() =
        withCatalog {
            for (duration in listOf("一刻钟", "半个小时", "1 小时 １０ 分钟", "一小时半", "二十分钟", "四小时")) {
                assistant.ask("从我喜欢安排$duration")
                assertContains(assertNotNull(assistant.confirmation, duration), "River")
                assistant.cancel()
            }
            assertEquals(desktopText("buttons.timeRange"), assistant.ask("从我喜欢安排五小时"))
            assertNull(assistant.confirmation)
            assertTrue(player.snapshot.tracks.isEmpty())
        }

    @Test
    fun namedPreviewUsesTheRealLibraryAndRequiresConsentForSavePlaybackAndDeletion() =
        withCatalog {
            val before = player.state.value
            val answer = assistant.ask("从我喜欢和歌单「Walk」安排 20 分钟，必选「River」，排除「Light」，叫「Morning」")
            assertContains(answer, "Morning")
            val first = assertNotNull(buttons.state.value.draft)
            assertEquals(Page.Buttons, page)
            assertEquals(listOf("River", "Side"), first.tracks.map { it.title })
            assertEquals(1, first.excluded.size)
            assertEquals(1, first.pinned.size)
            assertEquals(before, player.state.value)
            assistant.ask("取消排除「Light」")
            assistant.ask("必听「Light」")
            assistant.ask("重新选曲")
            val draft = assertNotNull(buttons.state.value.draft)
            assertEquals(3, draft.tracks.size)
            assertEquals(2, draft.pinned.size)
            assistant.ask("固定保存听歌按钮")
            assertTrue(
                buttons.state.value.saved
                    .isEmpty(),
            )
            assertEquals(desktopText("buttons.savedNotice"), assistant.accept())
            val saved =
                buttons.state.value.saved
                    .single()
            assertEquals(SceneMode.FIXED, saved.spec.mode)
            assertEquals(draft.tracks, saved.tracks)
            assistant.ask("播放按钮「Morning」")
            assertNotNull(assistant.confirmation)
            assistant.cancel()
            assertEquals(before, player.state.value)
            assistant.ask("删除听歌按钮「Morning」")
            show(null)
            assistant.confirm()
            assertEquals(listOf(saved), buttons.state.value.saved)
            show(Panel.Assistant)
            assistant.ask("删除听歌按钮「Morning」")
            assertEquals(desktopText("buttons.removed"), assistant.accept())
            assertTrue(
                buttons.state.value.saved
                    .isEmpty(),
            )
        }

    @Test
    fun aRevisedDraftCannotBeSavedFromAnOldPromptAndUserInputIsPreserved() =
        withCatalog {
            assistant.ask("从我喜欢安排 20 分钟，叫“通勤”")
            val draft = assertNotNull(buttons.state.value.draft)
            assertEquals(desktopText("buttons.exists"), assistant.ask("新建听歌按钮"))
            assistant.ask("保存听歌按钮")
            assertTrue(buttons.controller.pin(draft.revision, draft.tracks.single().ref))
            assertEquals(desktopText("buttons.noChange"), assistant.accept())
            assertTrue(
                buttons.state.value.saved
                    .isEmpty(),
            )
            assistant.ask("放弃听歌草稿")
            assistant.accept()
            assistant.ask("新建听歌按钮")
            val form = assertNotNull(buttons.form)
            assertEquals(desktopText("buttons.exists"), assistant.ask("从我喜欢安排 40 分钟，叫「Work」"))
            assertSame(form, buttons.form)
        }

    @Test
    fun renameDurationAndMoveOnlyChangeTheDraft() =
        withCatalog {
            assistant.ask("用歌单「Walk」排 10 分钟，叫「Morning」")
            val original = assertNotNull(buttons.state.value.draft)
            assistant.ask("改名为「Lunch」")
            assistant.ask("改成 12 分钟")
            assistant.ask("把「Light」移到第 1 首")
            val changed = assertNotNull(buttons.state.value.draft)
            assertEquals(original.id, changed.id)
            assertEquals("Lunch", changed.spec.name)
            assertEquals(12, changed.spec.targetMinutes)
            assertEquals("Light", changed.tracks.first().title)
            assertTrue(
                buttons.state.value.saved
                    .isEmpty(),
            )
            assertTrue(
                player.state.value.queue
                    .isEmpty(),
            )
        }

    @Test
    fun unknownSourcesOrChoicesNeverFallBackToTheEntireLibrary() =
        withCatalog {
            assertEquals(desktopText("buttons.sourceMissing"), assistant.ask("从歌单「Missing」安排 30 分钟，叫「Quiet」"))
            assertEquals(desktopText("buttons.choiceMissing"), assistant.ask("从我喜欢安排 30 分钟，必选「Side」，叫「Quiet」"))
            assertEquals(desktopText("buttons.choiceMissing"), assistant.ask("用歌单「Walk」排 10 分钟，必听「Side」，排除「Side」，叫「Quiet」"))
            assertNull(buttons.state.value.draft)
            assertNull(assistant.confirmation)
            assertTrue(
                player.state.value.queue
                    .isEmpty(),
            )
        }

    @Test
    fun recreatingAPlaylistWithTheSameNameDoesNotRetargetAnExistingButton() =
        withCatalog {
            val original = data.playlistIds.getValue("Walk")
            assistant.ask("从歌单「Walk」安排 30 分钟，叫「Carry」")
            assistant.ask("保存听歌按钮")
            assistant.accept()
            val saved =
                buttons.state.value.saved
                    .single()
            deleteList("Walk")
            assertNotNull(dialog).confirm()
            dialog = null
            while (busy) delay(10)
            saveList("Walk", listOf(data.songs.single { it.title == "Light" }.id))
            while (busy) delay(10)
            assertNotEquals(original, data.playlistIds.getValue("Walk"))
            assertEquals(
                original,
                saved.spec.sources
                    .single()
                    .id,
            )
            assistant.ask("播放听歌按钮「Carry」")
            assertContains(assistant.accept(), "读不到")
            assertTrue(
                player.state.value.queue
                    .isEmpty(),
            )
        }
}
