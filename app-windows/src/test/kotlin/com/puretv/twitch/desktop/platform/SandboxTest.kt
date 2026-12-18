package com.puretv.twitch.desktop.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SandboxTest {
    @Test fun flatpakSetsItsAppId() {
        assertTrue(Sandbox.isFlatpak(mapOf("FLATPAK_ID" to "io.github.dhawal_ss.PureTV")))
    }

    @Test fun anythingElseIsNotASandbox() {
        assertFalse(Sandbox.isFlatpak(emptyMap()))
        assertFalse(Sandbox.isFlatpak(mapOf("FLATPAK_ID" to "")))
        assertFalse(Sandbox.isFlatpak(mapOf("SNAP" to "/snap/x")))
    }
}
