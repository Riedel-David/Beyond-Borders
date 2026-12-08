package com.riedel.beyondborders.data.backup

import com.riedel.beyondborders.data.place.PlaceStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Visit dates are gone, but files and Auto Backup snapshots written while they existed
 * are still out there. Both are the same JSON, so one reader has to take them.
 */
class LegacyVisitsTest {

    private val now = 1_800_000_000_000L

    /** What a 0.9.x export looked like: places with a tombstone, plus dated, undated and deleted visits. */
    private val oldFile = """{
      "format":"beyondborders.travel","version":1,"exportedAt":1700000000000,"deviceId":"dev",
      "places":[
        {"code":"DK","status":"visited","updatedAt":5},
        {"code":"FR","status":"lived","updatedAt":6,"deletedAt":9}],
      "visits":[
        {"id":"a","code":"DK","year":2019,"month":4,"updatedAt":5},
        {"id":"b","code":"DK","updatedAt":6},
        {"id":"c","code":"FR","year":2020,"updatedAt":9,"deletedAt":9},
        {"code":"FR","year":2019},
        "junk"]}"""

    @Test
    fun `an old backup with a visits array imports its places and ignores the visits`() {
        val payload = TravelBackup.decode(oldFile, now)
        // A cloud snapshot is this same JSON staged verbatim, so this is its restore path too.
        assertEquals(1, payload.version)
        assertEquals(PlaceStatus.VISITED, payload.entries.first { it.code == "DK" }.status)
        assertEquals(listOf("DK", "FR"), payload.entries.map { it.code })
        assertEquals(9L, payload.entries.first { it.code == "FR" }.deletedAt)
        val plan = BackupMerge.plan(payload.entries, emptyMap(), setOf("DK", "FR"))
        assertEquals(1, plan.added)
    }

    @Test
    fun `malformed rows in an old visits array are not counted as unreadable`() {
        assertEquals(0, TravelBackup.decode(oldFile, now).unreadableRows)
    }

    @Test
    fun `an old backup whose visits are not an array still imports`() {
        val json = """{"format":"beyondborders.travel","version":1,"visits":"nope","places":[
            {"code":"DK","status":"visited","updatedAt":5}]}"""
        assertEquals(1, TravelBackup.decode(json, now).entries.size)
    }

    @Test
    fun `a new export carries no visits key`() {
        val json = TravelBackup.encode(
            entries = listOf(TravelBackup.Entry("DK", PlaceStatus.VISITED, updatedAt = 5)),
            exportedAt = 1,
            deviceId = "dev",
        )
        val root = JSONObject(json)
        assertFalse(root.has("visits"))
        assertTrue(root.has("places"))
    }

    @Test
    fun `a file newer than the current version is still refused`() {
        val json = """{"format":"beyondborders.travel","version":2,"places":[]}"""
        val error = runCatching { TravelBackup.decode(json, now) }.exceptionOrNull()
        assertEquals(BackupFormatReason.NEWER_VERSION, (error as BackupFormatException).reason)
    }
}
