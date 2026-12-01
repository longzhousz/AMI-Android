package com.longzhousz.ami.data

import android.util.AtomicFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NeteasePlaylistCreateJournalTest {
    @get:Rule val temp = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

    @Test fun atomicFileReopensLegacyReceiptsAndCanUpdateAKnownTicketAtCapacity() {
        val file = temp.newFile("netease-playlist-creates.json")
        val row =
            JSONObject()
                .put("account", "fixture-account")
                .put("name", "dc52117c159e4ff67ee505027b2d759f26c3a9706b223c2f421cf9037ec7b4c8")
                .put("marker", "AMI-12345678-1234-1234-1234-123456789012")
                .put("id", "41")
                .put("finalized", false)
        val legacy = JSONObject()
        repeat(1023) { number -> legacy.put(number.toString(16).padStart(64, '0'), row) }
        file.writeText(legacy.toString())

        val journal = NeteasePlaylistCreateJournal(AtomicFile(file))
        val first = "0".repeat(64)
        val pending = checkNotNull(journal.find(first))
        assertTrue(pending.accepts("Legacy mix"))
        assertEquals("41", pending.id)
        assertFalse(pending.finalized)
        val last = "a".repeat(64)
        val overflow = "b".repeat(64)
        assertTrue(journal.record(last, pending.copy(id = null)))
        assertFalse(journal.record(overflow, pending))
        assertTrue(journal.record(first, pending.copy(finalized = true)))

        val reopened = NeteasePlaylistCreateJournal(AtomicFile(file))
        assertEquals(pending.copy(finalized = true), reopened.find(first))
        assertEquals(pending.copy(id = null), reopened.find(last))
        assertNull(reopened.find(overflow))
        assertEquals(1024, JSONObject(file.readText()).length())
    }
}
