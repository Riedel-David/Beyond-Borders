package com.riedel.beyondborders.data.info.update

import com.riedel.beyondborders.data.visa.update.sha256Hex
import java.io.File
import java.nio.file.Files
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileDatasetStoreTest {
    private val at = Instant.parse("2026-12-14T08:00:00Z")
    private fun dir() = File(Files.createTempDirectory("ds").toFile(), "datasets")
    private fun entry(b: ByteArray) = StoredEntry(sha256Hex(b), Instant.parse("2026-12-10T00:00:00Z"), 1, 35)

    @Test
    fun `a written file reads back with its state and the newer write replaces the old file`() {
        val d = dir()
        val s = FileDatasetStore(d)
        val a = "a".toByteArray(); val b = "b".toByteArray()
        s.write("entry", a, entry(a), at)
        assertEquals("a", s.read("entry")!!.text)
        assertEquals(at, s.read("entry")!!.acceptedAt)
        s.write("entry", b, entry(b), at)
        assertEquals("b", s.read("entry")!!.text)
        assertFalse(File(d, "entry-${sha256Hex(a)}.json").exists())
    }

    @Test
    fun `a crash after the data file but before state json leaves the old pair valid`() {
        val d = dir()
        val s = FileDatasetStore(d)
        val a = "a".toByteArray(); val b = "b".toByteArray()
        s.write("entry", a, entry(a), at)
        File(d, "entry-${sha256Hex(b)}.json").writeBytes(b)
        assertEquals("a", FileDatasetStore(d).read("entry")!!.text)
    }

    @Test
    fun `a missing or corrupt state reads as nothing downloaded and deletes nothing`() {
        val d = dir()
        val s = FileDatasetStore(d)
        assertNull(s.read("entry"))
        val a = "a".toByteArray()
        s.write("entry", a, entry(a), at)
        File(d, "state.json").writeText("{ not json")
        assertNull(s.read("entry"))
        assertTrue(File(d, "entry-${sha256Hex(a)}.json").exists())
    }

    @Test
    fun `clear removes the whole folder and a fresh read is empty`() {
        val d = dir()
        val s = FileDatasetStore(d)
        val a = "a".toByteArray()
        s.write("entry", a, entry(a), at)
        s.clear()
        assertFalse(d.exists())
        assertNull(s.read("entry"))
    }

    @Test
    fun `marking a manifest accepted keeps the per-file entries`() {
        val s = FileDatasetStore(dir())
        val a = "a".toByteArray()
        s.write("entry", a, entry(a), at)
        s.markAccepted(at.plusSeconds(60))
        assertEquals(at.plusSeconds(60), s.read("entry")!!.acceptedAt)
        assertEquals(sha256Hex(a), s.entry("entry")!!.sha256)
    }
}
