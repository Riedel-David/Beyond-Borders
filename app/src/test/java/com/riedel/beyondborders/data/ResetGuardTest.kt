package com.riedel.beyondborders.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResetGuardTest {
    @Test
    fun `a fresh guard lets a run write and a run started later also writes`() {
        val g = ResetGuard()
        var wrote = 0
        assertTrue(g.ifCurrent(g.current()) { wrote++ })
        assertTrue(g.ifCurrent(g.current()) { wrote++ })
        assertEquals(2, wrote)
    }

    @Test
    fun `a run that started before a reset cannot write after it`() {
        val g = ResetGuard()
        val startedAt = g.current()
        g.bump()
        var wrote = false
        assertFalse(g.ifCurrent(startedAt) { wrote = true })
        assertFalse(wrote)
    }

    @Test
    fun `a run that starts after the reset writes normally`() {
        val g = ResetGuard()
        g.bump()
        var wrote = false
        assertTrue(g.ifCurrent(g.current()) { wrote = true })
        assertTrue(wrote)
    }

    @Test
    fun `the guarded visa store throws for a stale run and passes a current one through`() {
        val inner = object : com.riedel.beyondborders.data.visa.update.VisaStore {
            val files = HashMap<String, ByteArray>()
            override fun codes() = files.keys.toSet()
            override fun read(code: String) = files[code]
            override fun write(code: String, bytes: ByteArray) { files[code] = bytes }
            override fun delete(code: String) { files.remove(code) }
        }
        val g = ResetGuard()
        val stale = com.riedel.beyondborders.data.visa.update.GuardedVisaStore(inner, g, g.current())
        stale.write("DE", byteArrayOf(1))
        assertEquals(setOf("DE"), inner.codes())
        g.bump()
        val threw = runCatching { stale.write("FR", byteArrayOf(2)) }.exceptionOrNull() is StaleRunException
        assertTrue(threw)
        assertEquals(setOf("DE"), inner.codes())
    }

    @Test
    fun `a stale visa delete throws and leaves the file`() {
        val inner = object : com.riedel.beyondborders.data.visa.update.VisaStore {
            val files = hashMapOf("DE" to byteArrayOf(1))
            override fun codes() = files.keys.toSet()
            override fun read(code: String) = files[code]
            override fun write(code: String, bytes: ByteArray) { files[code] = bytes }
            override fun delete(code: String) { files.remove(code) }
        }
        val g = ResetGuard()
        val stale = com.riedel.beyondborders.data.visa.update.GuardedVisaStore(inner, g, g.current())
        g.bump()
        assertTrue(runCatching { stale.delete("DE") }.exceptionOrNull() is StaleRunException)
        assertEquals(setOf("DE"), inner.codes())
    }

    @Test
    fun `a run that starts between beginReset and the wipe is discarded by the second bump`() {
        val g = ResetGuard()
        g.bump() // beginReset
        val startedAt = g.current() // a run begins mid-reset
        g.bump() // the wipe
        assertFalse(g.ifCurrent(startedAt) { })
    }

    @Test
    fun `a stale run's recordHighest is dropped and a current one is kept`() {
        val g = ResetGuard()
        var mark: String? = null
        val staleStart = g.current()
        g.bump()
        g.ifCurrent(staleStart) { mark = "2026-12-01T00:00:00Z" }
        assertEquals(null, mark)
        g.ifCurrent(g.current()) { mark = "2026-12-02T00:00:00Z" }
        assertEquals("2026-12-02T00:00:00Z", mark)
    }

    @Test
    fun `runCatchingUnlessStale lets a stale abort through but still catches other errors`() {
        assertTrue(runCatchingUnlessStale { error("disk") }.isFailure)
        assertTrue(runCatching { runCatchingUnlessStale { throw StaleRunException() } }.exceptionOrNull() is StaleRunException)
    }

    @Test
    fun `the guarded advisory store drops a stale write and clears through`() {
        val inner = object : com.riedel.beyondborders.data.advisory.AdvisoryStore {
            var bytes: ByteArray? = null
            override fun read() = bytes
            override fun write(bytes: ByteArray) { this.bytes = bytes }
            override fun clear() { bytes = null }
        }
        val g = ResetGuard()
        val store = com.riedel.beyondborders.data.advisory.GuardedAdvisoryStore(inner, g, g.current())
        store.write(byteArrayOf(1))
        assertEquals(1, inner.bytes?.size)
        g.bump()
        assertTrue(runCatching { store.write(byteArrayOf(2, 2)) }.exceptionOrNull() is StaleRunException)
        assertEquals(1, inner.bytes?.size)
        store.clear()
        assertEquals(null, inner.bytes)
    }

    @Test
    fun `the guarded dataset store drops a stale write and markAccepted`() {
        val inner = object : com.riedel.beyondborders.data.info.update.DatasetStore {
            var writes = 0
            var accepted = 0
            override fun entry(id: String) = null
            override fun markAccepted(at: java.time.Instant) { accepted++ }
            override fun write(id: String, bytes: ByteArray, entry: com.riedel.beyondborders.data.info.update.StoredEntry, acceptedAt: java.time.Instant) { writes++ }
            override fun clear() {}
        }
        val g = ResetGuard()
        val store = com.riedel.beyondborders.data.info.update.GuardedDatasetStore(inner, g, g.current())
        val e = com.riedel.beyondborders.data.info.update.StoredEntry("x", java.time.Instant.EPOCH, 1, 0)
        store.markAccepted(java.time.Instant.EPOCH)
        store.write("a", byteArrayOf(), e, java.time.Instant.EPOCH)
        g.bump()
        assertTrue(runCatching { store.markAccepted(java.time.Instant.EPOCH) }.exceptionOrNull() is StaleRunException)
        assertTrue(runCatching { store.write("a", byteArrayOf(), e, java.time.Instant.EPOCH) }.exceptionOrNull() is StaleRunException)
        assertEquals(1, inner.writes)
        assertEquals(1, inner.accepted)
    }

    @Test
    fun `the three periodic work names Delete everything cancels are the real ones`() {
        assertEquals(
            listOf("visa-update-periodic", "dataset-update-periodic", "advisory-update-periodic"),
            com.riedel.beyondborders.UPDATE_WORK_NAMES,
        )
    }
}
