package com.riedel.beyondborders.data

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdPartyNoticesTest {
    // The in-app copy is a hand-maintained duplicate of the repo-root file; this keeps them from drifting.
    @Test
    fun `the bundled notices asset is byte-identical to the repo-root THIRD_PARTY_NOTICES`() {
        val root = File("../THIRD_PARTY_NOTICES.md")
        val asset = File("src/main/assets/licenses/THIRD_PARTY_NOTICES.txt")
        assertTrue("missing ${root.absolutePath}", root.isFile)
        assertTrue("missing ${asset.absolutePath}", asset.isFile)
        assertTrue(
            "THIRD_PARTY_NOTICES.txt differs from THIRD_PARTY_NOTICES.md: copy " +
                "THIRD_PARTY_NOTICES.md (repo root) over app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt",
            root.readBytes().contentEquals(asset.readBytes()),
        )
    }
}
