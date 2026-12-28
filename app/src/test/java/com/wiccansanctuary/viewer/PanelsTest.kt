package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.Login
import com.wiccansanctuary.viewer.core.PanelProfile
import com.wiccansanctuary.viewer.core.PanelWebPolicy
import com.wiccansanctuary.viewer.core.ViewerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stage 3 panel tests. The React panel gets names and counts
 * only through one escaped JSON object; hostile names must
 * stay inert data, logout must return the profile to
 * "Not logged in", and the WebView may only ever show the
 * bundled page.
 */
class PanelsTest {
    private fun loggedInState(
        first: String = "Lucifer",
        last: String = "Okeke",
    ): ViewerState {
        val state = ViewerState()
        val stamp = state.beginLogin()
        val session = Login.Session(
            agentId = "11111111-2222-3333-4444-555555555555",
            sessionId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            simHost = "grid.invalid",
            simPort = 8002,
            circuitCode = 12345,
            seedCapability = "http://grid.invalid/cap/secret",
            firstName = first,
            lastName = last,
            message = "",
            buddyList = listOf(
                Login.BuddyEntry("uuid-one", "Ace Wolfe", true),
                Login.BuddyEntry("uuid-two", "Cammy Brody", false),
            ),
        )
        assertTrue(state.completeLogin(stamp, session))
        return state
    }

    @Test
    fun loggedOutProfileSaysNotLoggedInWithZeroCounts() {
        val profile = PanelProfile.fromViewer(ViewerState())
        assertNull(profile.avatarName)
        assertEquals(0, profile.friendsCount)
        assertEquals(0, profile.onlineCount)
        assertEquals("0.5.1", profile.version)
        assertEquals("Elysium Isles", profile.gridName)
        assertEquals("Not logged in.", profile.summaryLine())
        assertTrue(profile.toBridgeJson().contains("\"avatarName\":null"))
    }

    @Test
    fun loggedInProfileCarriesNameGridAndCountsOnly() {
        val profile = PanelProfile.fromViewer(loggedInState())
        assertEquals("Example Avatar", profile.avatarName)
        assertEquals(2, profile.friendsCount)
        assertEquals(1, profile.onlineCount)
        val json = profile.toBridgeJson()
        assertTrue(json.contains("\"avatarName\":\"Example Avatar\""))
        assertTrue(json.contains("\"friendsCount\":2"))
        assertTrue(json.contains("\"onlineCount\":1"))
        // No UUIDs, addresses, capability URLs or session data.
        assertFalse(json.contains("11111111"))
        assertFalse(json.contains("uuid-one"))
        assertFalse(json.contains("grid.invalid"))
        assertFalse(json.contains("cap/secret"))
        assertFalse(json.contains("://"))
    }

    @Test
    fun logoutReturnsProfileToNotLoggedIn() {
        val state = loggedInState()
        assertEquals(
            "Example Avatar",
            PanelProfile.fromViewer(state).avatarName,
        )
        state.logout()
        val profile = PanelProfile.fromViewer(state)
        assertNull(profile.avatarName)
        assertEquals(0, profile.friendsCount)
        assertEquals(0, profile.onlineCount)
        assertEquals("Not logged in.", profile.summaryLine())
    }

    @Test
    fun hostileNamesAreEscapedInBridgeJsonAndScript() {
        val hostile = "\"><script>alert('x')</script>\\\"\n\u2028&"
        val profile = PanelProfile(
            version = "0.5.1",
            gridName = "Elysium Isles",
            avatarName = hostile,
            friendsCount = 1,
            onlineCount = 0,
        )
        val json = profile.toBridgeJson()
        assertFalse(json.contains("</script>"))
        assertFalse(json.contains("<script>"))
        assertTrue(json.contains("\\u003c/script\\u003e"))
        assertTrue(json.contains("\\\""))
        assertTrue(json.contains("\\\\"))
        assertTrue(json.contains("\\n"))
        assertTrue(json.contains("\\u2028"))
        assertTrue(json.contains("\\u0026"))
        // The evaluated script is a fixed shape: one assignment
        // of the escaped JSON plus the change event.
        val script = profile.bridgeScript()
        assertTrue(
            script.startsWith("window.__wiccanPanelState = {"),
        )
        assertTrue(
            script.endsWith(
                "window.dispatchEvent(new Event('wiccan-panel-state'));",
            ),
        )
        assertFalse(script.contains("</script>"))
    }

    @Test
    fun controlCharactersAreUnicodeEscaped() {
        val profile = PanelProfile(
            version = "0.5.1",
            gridName = "Elysium Isles",
            avatarName = "A\u0001B\u001FC",
            friendsCount = 0,
            onlineCount = 0,
        )
        val json = profile.toBridgeJson()
        assertTrue(json.contains("\\u0001"))
        assertTrue(json.contains("\\u001f"))
        assertFalse(json.contains("\u0001"))
    }

    @Test
    fun hypergridAddressIsStrippedFromPanelName() {
        val state = loggedInState(first = "Lucifer@grid.invalid:8002", last = "")
        val profile = PanelProfile.fromViewer(state)
        assertEquals("Lucifer", profile.avatarName)
        assertFalse(profile.toBridgeJson().contains("grid.invalid"))
    }

    @Test
    fun webViewOnlyAllowsTheBundledPanelPage() {
        assertTrue(
            PanelWebPolicy.isAllowedNavigation(PanelWebPolicy.PANEL_URL),
        )
        assertTrue(
            PanelWebPolicy.isAllowedNavigation(
                PanelWebPolicy.PANEL_URL + "#help",
            ),
        )
        assertTrue(PanelWebPolicy.isAllowedNavigation("about:blank"))
    }

    @Test
    fun webViewBlocksExternalAndTrickUrls() {
        val blocked = listOf(
            null,
            "",
            "https://example.com/",
            "http://grid.invalid/cap/secret",
            "file:///android_asset/web/bundle.js",
            "file:///android_asset/../secret.txt",
            "file:///data/data/com.wiccansanctuary.viewer/files/x",
            "file:///android_asset/web/index.html.evil",
            "javascript:alert(1)",
            "data:text/html,<script>alert(1)</script>",
            "content://com.example/1",
            "FILE:///android_asset/web/index.html",
        )
        for (url in blocked) {
            assertFalse(
                "should block: $url",
                PanelWebPolicy.isAllowedNavigation(url),
            )
        }
    }

    @Test
    fun flutterMapCarriesNamesAndCountsOnly() {
        val map = PanelProfile.fromViewer(loggedInState()).toFlutterMap()
        assertEquals("0.5.1", map["version"])
        assertEquals("Elysium Isles", map["gridName"])
        assertEquals("Example Avatar", map["avatarName"])
        assertEquals(2, map["friendsCount"])
        assertEquals(1, map["onlineCount"])
        // Exactly these keys cross into the Flutter panel:
        // no UUIDs, addresses, capability URLs or password.
        assertEquals(
            setOf(
                "version",
                "gridName",
                "avatarName",
                "friendsCount",
                "onlineCount",
            ),
            map.keys,
        )
        val rendered = map.values.joinToString(" ")
        assertFalse(rendered.contains("11111111"))
        assertFalse(rendered.contains("grid.invalid"))
        assertFalse(rendered.contains("://"))
    }

    @Test
    fun flutterMapLoggedOutAndAfterLogoutSaysNotLoggedIn() {
        val state = loggedInState()
        state.logout()
        for (profile in listOf(
            PanelProfile.fromViewer(ViewerState()),
            PanelProfile.fromViewer(state),
        )) {
            val map = profile.toFlutterMap()
            assertNull(map["avatarName"])
            assertEquals(0, map["friendsCount"])
            assertEquals(0, map["onlineCount"])
            assertEquals("Not logged in.", profile.summaryLine())
        }
    }
}
