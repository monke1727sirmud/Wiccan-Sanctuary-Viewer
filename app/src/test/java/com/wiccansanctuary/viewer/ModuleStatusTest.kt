package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.ModuleStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleStatusTest {
    @Test
    fun titleIsNameAndVersion() {
        assertEquals("Wiccan Sanctuary 0.5.1", ModuleStatus.TITLE)
    }

    @Test
    fun everyStackHasExactlyOneJob() {
        assertEquals(5, ModuleStatus.modules.size)
        val stacks = ModuleStatus.modules.map { it.stack }
        assertEquals(stacks.size, stacks.toSet().size)
        assertTrue(stacks.any { it.contains("Jetpack Compose") })
        assertTrue(stacks.any { it.contains("Unity") })
        assertTrue(stacks.any { it.contains("Flutter") })
        assertTrue(stacks.any { it.contains("React") })
        assertTrue(stacks.any { it.contains("GLSL") })
    }

    @Test
    fun loginProblemChecksEachField() {
        assertEquals("Enter your first name.", ModuleStatus.loginProblem("", "Resident", "x"))
        assertEquals("Enter your last name.", ModuleStatus.loginProblem("Ada", " ", "x"))
        assertEquals("Enter your password.", ModuleStatus.loginProblem("Ada", "Resident", ""))
        assertNull(ModuleStatus.loginProblem("Ada", "Resident", "x"))
    }

    @Test
    fun httpWarningNamesGridButNoNetworkAddress() {
        assertTrue(ModuleStatus.HTTP_LOGIN_WARNING.contains("Elysium Isles"))
        assertTrue(ModuleStatus.HTTP_LOGIN_WARNING.contains("http, not https"))
        assertFalse(ModuleStatus.HTTP_LOGIN_WARNING.contains("://"))
        assertFalse(ModuleStatus.HTTP_LOGIN_WARNING.contains(".com"))
    }

    @Test
    fun flutterWordingSaysLiveAndHonestAboutInventory() {
        assertTrue(ModuleStatus.FLUTTER_PANEL_WORDING.contains("Live in this app"))
        assertTrue(
            ModuleStatus.FLUTTER_PANEL_WORDING
                .contains("real"),
        )
        assertTrue(
            ModuleStatus.FLUTTER_PANEL_WORDING
                .contains("read-only"),
        )
        assertTrue(
            ModuleStatus.FLUTTER_MODULE_STATE
                .contains("wearing and rezzing not yet"),
        )
        assertTrue(ModuleStatus.FLUTTER_MODULE_STATE.contains("Live in this app"))
        assertFalse(ModuleStatus.FLUTTER_PANEL_WORDING.contains("next step"))
    }
}
