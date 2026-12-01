package com.longzhousz.ami.core.harness

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HarnessKernelTest {
    @Test fun discoveryAndDispatchUseTheSameLivePermissions() =
        runBlocking {
            val action =
                HarnessKey(
                    name = "fixture.describe",
                    effect = HarnessEffect.Read,
                    modelTool = HarnessModelTool("describe", "fixture", JSONObject()),
                    modelBinding =
                        HarnessModelBinding(
                            decode = { args: JSONObject -> args.opt("number") as? Int },
                            encode = { result: String -> JSONObject().put("text", result) },
                        ),
                )
            var available = true
            var permitted = true
            var executions = 0
            val operation =
                HarnessOperation(action, available = { available && it.caller == HarnessCaller.Assistant }) { _, number ->
                    executions++
                    HarnessResult.Complete("track-$number")
                }
            val kernel = HarnessKernel(listOf(HarnessProvider("fixture", "Fixture", listOf(operation))))
            val caller = context().copy(allows = { _, _ -> permitted })

            assertEquals(listOf(action), kernel.catalog(caller).map { it.key })
            assertTrue(kernel.catalog(caller.copy(caller = HarnessCaller.Bridge)).isEmpty())
            assertEquals("track-2", (kernel.executeModel("fixture", "describe", caller, JSONObject().put("number", 2)) as HarnessResult.Complete).value.getString("text"))
            assertEquals(HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS), kernel.executeModel("fixture", "describe", caller, JSONObject()))

            permitted = false
            assertTrue(kernel.catalog(caller).isEmpty())
            assertEquals(HarnessResult.Failed(HarnessFailure.FORBIDDEN), kernel.execute("fixture", action, caller, 2))
            permitted = true
            available = false
            assertTrue(kernel.catalog(caller).isEmpty())
            assertEquals(HarnessResult.Failed(HarnessFailure.UNAVAILABLE), kernel.execute("fixture", action, caller, 2))
            assertEquals(1, executions)
        }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateActionsWithinAProvider() {
        val action = HarnessKey<Unit, Unit>("duplicate", HarnessEffect.Read)
        val operation = HarnessOperation(action) { _, _ -> HarnessResult.Complete(Unit) }
        HarnessKernel(listOf(HarnessProvider("fixture", "Fixture", listOf(operation, operation))))
    }

    @Test fun lookupKeepsKeyIdentityAndScopesModelAliasesToTheirProvider() =
        runBlocking<Unit> {
            fun action(name: String) =
                HarnessKey(
                    name,
                    HarnessEffect.Read,
                    HarnessModelTool("shared", "fixture", JSONObject()),
                    HarnessModelBinding({ Unit }, { label: String -> JSONObject().put("label", label) }),
                )

            val first = action("lookup")
            val second = action("lookup")
            val alpha = HarnessOperation(first) { _, _ -> HarnessResult.Complete("alpha") }
            val beta = HarnessOperation(second) { _, _ -> HarnessResult.Complete("beta") }
            val kernel = HarnessKernel(listOf(HarnessProvider("alpha", "Alpha", listOf(alpha)), HarnessProvider("beta", "Beta", listOf(beta))))
            val caller = context()
            assertEquals(listOf("alpha", "beta"), kernel.catalog(caller).map(HarnessCapability::providerId))
            assertEquals(HarnessResult.Failed(HarnessFailure.UNKNOWN_CAPABILITY), kernel.execute("alpha", second, caller, Unit))
            assertEquals(HarnessResult.Complete("beta"), kernel.execute("beta", second, caller, Unit))
            for (providerId in listOf("alpha", "beta")) {
                val result = kernel.executeModel(providerId, "shared", caller, JSONObject()) as HarnessResult.Complete
                assertEquals(providerId, result.value.getString("label"))
            }
            val duplicateAlias = HarnessOperation(action("other-key")) { _, _ -> HarnessResult.Complete("other") }
            assertThrows(IllegalArgumentException::class.java) {
                HarnessKernel(listOf(HarnessProvider("alpha", "Alpha", listOf(alpha, duplicateAlias))))
            }
        }

    @Test fun accountChangeInFlightDropsResultAndCommitRechecksPermission() =
        runBlocking {
            var current = true
            var permitted = true
            var submissions = 0
            val start = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val provider =
                HarnessProvider(
                    "fixture",
                    "Fixture",
                    listOf(
                        HarnessOperation(MusicOperations.Search) { _, _ ->
                            start.complete(Unit)
                            release.await()
                            HarnessResult.Complete(MusicSearchPage(emptyList()))
                        },
                        HarnessOperation(MusicOperations.PreparePlay) { _, _ ->
                            HarnessResult.Complete(
                                MusicCommit {
                                    submissions++
                                    HarnessResult.Submitted(Unit)
                                },
                            )
                        },
                    ),
                )
            val anotherProvider = provider.copy(id = "another")
            val kernel = HarnessKernel(listOf(provider, anotherProvider))
            val caller = context().copy(isCurrent = { current }, allows = { _, _ -> permitted })
            val pending = async { kernel.execute(provider.id, MusicOperations.Search, caller, MusicSearch("same name")) }
            start.await()
            current = false
            release.complete(Unit)
            assertEquals(HarnessResult.Failed(HarnessFailure.STALE_CONTEXT), pending.await())

            current = true
            val selected = MusicCandidate(track("one"), "Same name", "Fixture", "Studio", true)
            val prepared =
                kernel.prepareMusic(provider.id, caller, MusicSelection(listOf(selected), 0)) as HarnessResult.Complete
            assertEquals(
                HarnessResult.Failed(HarnessFailure.STALE_CONTEXT),
                kernel.commitMusic(provider.id, caller.copy(caller = HarnessCaller.Bridge), prepared.value),
            )
            assertEquals(
                HarnessResult.Failed(HarnessFailure.STALE_CONTEXT),
                kernel.commitMusic(anotherProvider.id, caller, prepared.value),
            )
            permitted = false
            assertEquals(HarnessResult.Failed(HarnessFailure.FORBIDDEN), kernel.commitMusic(provider.id, caller, prepared.value))
            assertEquals(0, submissions)
            permitted = true
            assertEquals(HarnessResult.Submitted(Unit), kernel.commitMusic(provider.id, caller, prepared.value))
            assertEquals(HarnessResult.Failed(HarnessFailure.ALREADY_COMMITTED), kernel.commitMusic(provider.id, caller, prepared.value))
            assertEquals(1, submissions)
        }

    @Test fun candidatesPreserveOrderAndExpireWithinCallerScope() {
        var now = 0L
        val references = HarnessReferences<HarnessObject>(identity = { it }, maxItems = 2, ttlMs = 100, nowMillis = { now })
        val context = context()
        val first = checkNotNull(references.begin(context))
        val batch =
            (references.publish(context, first, listOf(track("studio"), track("live"), track("extra"))) as HarnessResult.Complete).value!!
        val next = checkNotNull(references.begin(context))
        assertEquals(batch, references.current(context))
        assertEquals(HarnessResult.Complete(HarnessSelection(batch, 1)), references.resolve(context, batch.id, 2))
        assertEquals(track("live"), batch.items[1])
        assertEquals(HarnessResult.Failed(HarnessFailure.INVALID_NUMBER), references.resolve(context, batch.id, 3))
        assertNull(references.current(context.copy(caller = HarnessCaller.Bridge)))
        assertNull(references.current(context.copy(sessionId = "another-conversation")))
        assertNull(references.current(context.copy(account = 2)))
        assertNull(references.begin(context.copy(caller = HarnessCaller.Bridge)))
        assertEquals(HarnessResult.Failed(HarnessFailure.STALE_REFERENCE), references.publish(context, first, listOf(track("obsolete"))))
        assertEquals(HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS), references.publish(context, next, listOf(track("wrong-account").copy(account = 2))))

        now = 100
        assertEquals(HarnessResult.Failed(HarnessFailure.STALE_REFERENCE), references.resolve(context, batch.id, 2))
        references.clear()
        assertEquals(HarnessResult.Failed(HarnessFailure.STALE_REFERENCE), references.publish(context, next, listOf(track("cleared"))))
    }

    @Test fun providerCannotPublishAnotherProvidersIdentity() =
        runBlocking {
            val candidate = MusicCandidate(track("one").copy(providerId = "other"), "Same name", "Fixture", "Studio", true)
            val operation =
                HarnessOperation(MusicOperations.Search) { _, _ ->
                    HarnessResult.Complete(MusicSearchPage(listOf(candidate)))
                }
            val kernel = HarnessKernel(listOf(HarnessProvider("fixture", "Fixture", listOf(operation))))
            assertEquals(
                HarnessResult.Failed(HarnessFailure.INVALID_ARGUMENTS),
                kernel.execute("fixture", MusicOperations.Search, context(), MusicSearch("same name")),
            )
        }

    private fun context() = HarnessContext(HarnessCaller.Assistant, "conversation", 1, isCurrent = { true })

    private fun track(id: String) = HarnessObject("fixture", MusicOperations.TRACK_TYPE, id, 1)
}
