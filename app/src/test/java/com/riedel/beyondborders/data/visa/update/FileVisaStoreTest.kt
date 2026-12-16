package com.riedel.beyondborders.data.visa.update

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class FileVisaStoreTest {
    private fun tempDir() = Files.createTempDirectory("visa").toFile().apply { deleteOnExit() }

    @Test
    fun `clear removes every downloaded file and the directory`() {
        val dir = File(tempDir(), "visa")
        val store = FileVisaStore(dir)
        store.write("DE", "{}".toByteArray())
        store.write("FR", "{}".toByteArray())
        store.clear()
        assertEquals(emptySet<String>(), store.codes())
        assertFalse(dir.exists())
    }

    @Test
    fun `clear on a store that never downloaded anything does not throw`() {
        FileVisaStore(File(tempDir(), "visa")).clear()
    }

    @Test
    fun `a store can be written again after it was cleared`() {
        val store = FileVisaStore(File(tempDir(), "visa"))
        store.write("DE", "{}".toByteArray())
        store.clear()
        store.write("US", "{}".toByteArray())
        assertEquals(setOf("US"), store.codes())
    }

    @Test
    fun `a redirect is a final rejection, not something to retry`() {
        assertTrue(failureForStatus(302) is VisaFetchRejected)
        assertTrue(failureForStatus(301) is VisaFetchRejected)
    }
}
