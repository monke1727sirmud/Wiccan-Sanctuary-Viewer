package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.Inventory
import com.wiccansanctuary.viewer.core.InventoryStore
import com.wiccansanctuary.viewer.core.Login
import com.wiccansanctuary.viewer.core.ViewerState
import com.wiccansanctuary.viewer.core.XmlRpc
import com.wiccansanctuary.viewer.net.GridClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.5.0 real inventory, read-only; 0.5.1 fetch fallbacks. Fixtures are built in
 * the shape OpenSim actually sends (login skeleton structs
 * with name/parent_id/type_default/folder_id, and
 * FetchInventoryDescendents2 replies with categories and
 * items carrying folder_id/item_id/name/type/inv_type),
 * including malformed, empty and huge replies. The live
 * fetch itself can only be proven on the Galaxy; these
 * tests pin parsing, the name-only guarantee, the fetch
 * flow and logout clearing.
 */
class InventoryTest {
    private val rootId = "11111111-2222-3333-4444-555555555555"
    private val objectsId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
    private val clothingId = "12345678-1234-1234-1234-123456789abc"
    private val agentId = "87654321-4321-4321-4321-cba987654321"
    private val uuidShape = Regex(
        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-" +
            "[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
    )

    private fun member(name: String, valueXml: String): String =
        "<member><name>$name</name><value>$valueXml</value></member>"

    private fun struct(members: String): String =
        "<value><struct>$members</struct></value>"

    private fun loginResponse(extraMembers: String): ByteArray =
        ("<?xml version=\"1.0\"?><methodResponse><params><param>" +
            "<value><struct>" +
            member("login", "<string>true</string>") +
            member("agent_id", "<string>$agentId</string>") +
            member(
                "session_id",
                "<string>99999999-8888-7777-6666-555555555555</string>",
            ) +
            member("sim_ip", "<string>192.0.2.10</string>") +
            member("sim_port", "<int>9000</int>") +
            member("circuit_code", "<int>424242</int>") +
            member(
                "seed_capability",
                "<string>http://example.invalid/caps</string>",
            ) +
            member("first_name", "<string>Ada</string>") +
            member("last_name", "<string>Resident</string>") +
            extraMembers +
            "</struct></value></param></params></methodResponse>")
            .toByteArray(Charsets.UTF_8)

    private fun skeletonMembers(): String {
        fun folder(
            id: String,
            parent: String,
            name: String,
            type: Int,
        ): String = struct(
            member("name", "<string>$name</string>") +
                member("parent_id", "<string>$parent</string>") +
                member("version", "<int>1</int>") +
                member("type_default", "<int>$type</int>") +
                member("folder_id", "<string>$id</string>"),
        )
        val zero = "00000000-0000-0000-0000-000000000000"
        return member(
            "inventory-root",
            "<array><data>" + struct(
                member("folder_id", "<string>$rootId</string>"),
            ) + "</data></array>",
        ) + member(
            "inventory-skeleton",
            "<array><data>" +
                folder(rootId, zero, "My Inventory", 8) +
                folder(objectsId, rootId, "Objects", 6) +
                folder(clothingId, rootId, "Clothing", 5) +
                // Duplicate and invalid entries are skipped.
                folder(objectsId, rootId, "Objects again", 6) +
                folder("not-a-uuid", rootId, "Broken", 6) +
                "</data></array>",
        )
    }

    @Test
    fun loginParsesInventoryRootAndSkeleton() {
        val result = Login.parseLoginResponse(
            loginResponse(skeletonMembers()),
            "Ada",
            "Resident",
        )
        assertTrue(result is Login.Result.Success)
        val session = (result as Login.Result.Success).session
        assertEquals(rootId, session.inventoryRootId)
        assertEquals(3, session.inventorySkeleton.size)
        assertEquals(
            listOf("My Inventory", "Objects", "Clothing"),
            session.inventorySkeleton.map { it.name },
        )
    }

    @Test
    fun skeletonRootFallsBackToParentlessFolder() {
        val response = XmlRpc.parseResponse(
            loginResponse(
                member(
                    "inventory-skeleton",
                    "<array><data>" + struct(
                        member("name", "<string>My Inventory</string>") +
                            member(
                                "parent_id",
                                "<string>00000000-0000-0000-0000-" +
                                    "000000000000</string>",
                            ) +
                            member(
                                "folder_id",
                                "<string>$rootId</string>",
                            ),
                    ) + "</data></array>",
                ),
            ),
        )!!.structValue!!
        val (root, folders) = Inventory.parseSkeleton(response)
        assertEquals(rootId, root)
        assertEquals(1, folders.size)
    }

    @Test
    fun loginWithoutInventoryStillSucceeds() {
        val result = Login.parseLoginResponse(
            loginResponse(""),
            "Ada",
            "Resident",
        )
        assertTrue(result is Login.Result.Success)
        val session = (result as Login.Result.Success).session
        assertEquals("", session.inventoryRootId)
        assertTrue(session.inventorySkeleton.isEmpty())
    }

    private fun fetchReply(
        categories: String,
        items: String,
        descendents: Int = 0,
    ): ByteArray = (
        "<llsd><map><key>folders</key><array><map>" +
            "<key>agent_id</key><uuid>$agentId</uuid>" +
            "<key>descendents</key><integer>$descendents</integer>" +
            "<key>folder_id</key><uuid>$rootId</uuid>" +
            "<key>categories</key><array>$categories</array>" +
            "<key>items</key><array>$items</array>" +
            "<key>owner_id</key><uuid>$agentId</uuid>" +
            "<key>version</key><integer>3</integer>" +
            "</map></array></map></llsd>"
        ).toByteArray(Charsets.UTF_8)

    private fun category(id: String, name: String, type: Int): String =
        "<map>" +
            "<key>folder_id</key><uuid>$id</uuid>" +
            "<key>parent_id</key><uuid>$rootId</uuid>" +
            "<key>name</key><string>$name</string>" +
            "<key>type</key><integer>$type</integer>" +
            "<key>preferred_type</key><integer>-1</integer>" +
            "<key>version</key><integer>1</integer>" +
            "</map>"

    private fun item(
        name: String,
        invType: Int,
        assetType: Int,
    ): String {
        // Unique item ID per name, as the grid sends.
        val suffix = "%012x".format(name.hashCode().toLong() and 0xFFFFFFFFFFFFL)
        return "<map>" +
            "<key>parent_id</key><uuid>$rootId</uuid>" +
            "<key>asset_id</key>" +
            "<uuid>22222222-3333-4444-5555-666666666666</uuid>" +
            "<key>item_id</key>" +
            "<uuid>33333333-4444-5555-6666-$suffix</uuid>" +
            "<key>permissions</key><map>" +
            "<key>owner_id</key><uuid>$agentId</uuid>" +
            "<key>base_mask</key><integer>2147483647</integer>" +
            "</map>" +
            "<key>type</key><integer>$assetType</integer>" +
            "<key>inv_type</key><integer>$invType</integer>" +
            "<key>flags</key><integer>0</integer>" +
            "<key>name</key><string>$name</string>" +
            "<key>desc</key><string></string>" +
            "<key>created_at</key><integer>1700000000</integer>" +
            "</map>"
    }

    @Test
    fun fetchResponseParsesFoldersItemsAndTypes() {
        val contents = Inventory.parseFetchResponse(
            fetchReply(
                categories = category(objectsId, "Objects", 6) +
                    category(clothingId, "Clothing", 5),
                items = item("Wooden Chair", 6, 6) +
                    item("Blue Shirt", 18, 5) +
                    item("Welcome Note", 7, 7) +
                    item("Dance", 20, 20) +
                    item("Home", 3, 3) +
                    item("Mystery", 999, 999),
                descendents = 8,
            ),
            rootId,
        )
        assertNotNull(contents)
        contents!!
        assertEquals(
            listOf("Clothing", "Objects"),
            contents.folders.map { it.name },
        )
        assertEquals(2, contents.totalFolders)
        assertEquals(6, contents.totalItems)
        assertFalse(contents.truncated)
        val byName = contents.items.associate { it.name to it.typeWord }
        assertEquals("object", byName["Wooden Chair"])
        assertEquals("clothing", byName["Blue Shirt"])
        assertEquals("notecard", byName["Welcome Note"])
        assertEquals("animation", byName["Dance"])
        assertEquals("landmark", byName["Home"])
        assertEquals("item", byName["Mystery"])
    }

    @Test
    fun typeWordsCoverPlainKinds() {
        assertEquals("texture", Inventory.typeWord(0, 0))
        assertEquals("sound", Inventory.typeWord(1, 1))
        assertEquals("calling card", Inventory.typeWord(2, 2))
        assertEquals("script", Inventory.typeWord(10, 10))
        assertEquals("body part", Inventory.typeWord(18, 13))
        assertEquals("wearable", Inventory.typeWord(18, -1))
        assertEquals("gesture", Inventory.typeWord(21, 21))
        assertEquals("mesh", Inventory.typeWord(22, 22))
        assertEquals("link", Inventory.typeWord(24, 24))
        assertEquals("sound", Inventory.typeWord(-1, 17))
        assertEquals("item", Inventory.typeWord(-1, -1))
    }

    @Test
    fun emptyFolderIsARealAnswer() {
        val contents = Inventory.parseFetchResponse(
            fetchReply(categories = "", items = ""),
            rootId,
        )
        assertNotNull(contents)
        assertEquals(0, contents!!.totalCount)
        assertTrue(contents.folders.isEmpty())
        assertTrue(contents.items.isEmpty())
    }

    @Test
    fun malformedAndBadFolderRepliesAreNull() {
        val cases = listOf<ByteArray>(
            ByteArray(0),
            "garbage".toByteArray(Charsets.UTF_8),
            "<llsd><map></map></llsd>".toByteArray(Charsets.UTF_8),
            // OpenSim's empty response for a bad request.
            "<llsd><map><key>folders</key><array /></map></llsd>"
                .toByteArray(Charsets.UTF_8),
            ("<llsd><map><key>folders</key><array><map>" +
                "<key>folder_id</key><uuid>not-a-uuid</uuid>" +
                "</map></array></map></llsd>")
                .toByteArray(Charsets.UTF_8),
            ("<llsd>" + "<map>".repeat(200)).toByteArray(Charsets.UTF_8),
        )
        for (data in cases) {
            assertNull(Inventory.parseFetchResponse(data, rootId))
        }
    }

    @Test
    fun hugeFolderIsCappedWithRealCounts() {
        val items = (1..1500).joinToString("") { index ->
            item("Item %04d".format(index), 6, 6)
        }
        val contents = Inventory.parseFetchResponse(
            fetchReply(categories = "", items = items, descendents = 1500),
            rootId,
        )
        assertNotNull(contents)
        contents!!
        assertEquals(1500, contents.totalItems)
        assertEquals(Inventory.MAX_SHOWN_ENTRIES, contents.items.size)
        assertTrue(contents.truncated)
        assertEquals("Item 0001", contents.items.first().name)
    }

    @Test
    fun namesAreCleanedOfIdsAndAddresses() {
        assertEquals(
            "Unnamed item",
            Inventory.cleanName(rootId, "Unnamed item"),
        )
        assertEquals(
            "Chair",
            Inventory.cleanName(
                "Chair@grid.example.invalid:8002",
                "Unnamed item",
            ),
        )
        assertEquals(
            "Unnamed folder",
            Inventory.cleanName("  ", "Unnamed folder"),
        )
        assertEquals(
            "My Chair",
            Inventory.cleanName("My Chair", "Unnamed item"),
        )
    }

    private fun fakeSession(
        seedCapability: String = "http://example.invalid/caps",
    ): Login.Session {
        val result = Login.parseLoginResponse(
            loginResponse(skeletonMembers()),
            "Ada",
            "Resident",
        )
        val session = (result as Login.Result.Success).session
        return Login.Session(
            agentId = session.agentId,
            sessionId = session.sessionId,
            simHost = session.simHost,
            simPort = session.simPort,
            circuitCode = session.circuitCode,
            seedCapability = seedCapability,
            firstName = session.firstName,
            lastName = session.lastName,
            message = session.message,
            buddyList = session.buddyList,
            inventoryRootId = session.inventoryRootId,
            inventorySkeleton = session.inventorySkeleton,
        )
    }

    @Test
    fun panelMapCarriesNamesCountsAndHandlesOnly() {
        val state = ViewerState()
        val stamp = state.beginLogin()
        assertTrue(state.completeLogin(stamp, fakeSession()))
        val contents = Inventory.parseFetchResponse(
            fetchReply(
                categories = category(objectsId, "Objects", 6),
                items = item("Wooden Chair", 6, 6),
                descendents = 2,
            ),
            rootId,
        )!!
        state.inventory.put(contents)
        val map = state.inventory.contentsToPanelMap(contents)
        assertEquals("ok", map["status"])
        assertEquals("My Inventory", map["folderName"])
        assertEquals(1, map["folderCount"])
        assertEquals(1, map["itemCount"])
        // Nothing UUID-shaped anywhere in the panel payload.
        assertFalse(uuidShape.containsMatchIn(map.toString()))
        assertFalse(map.toString().contains("example.invalid"))
        // The handle resolves back internally.
        @Suppress("UNCHECKED_CAST")
        val folderRows = map["folders"] as List<Map<String, Any?>>
        val handle = folderRows.single()["handle"] as String
        assertEquals(objectsId, state.inventory.folderIdForHandle(handle))
        assertEquals(rootId, state.inventory.folderIdForHandle(null))
        assertEquals(
            rootId,
            state.inventory.folderIdForHandle(Inventory.ROOT_HANDLE),
        )
        assertNull(state.inventory.folderIdForHandle("folder-999"))
    }

    @Test
    fun fetchFlowUsesSeedThenCapabilityAndCaches() {
        val session = fakeSession()
        val store = InventoryStore()
        store.setSkeleton(
            session.inventoryRootId,
            session.inventorySkeleton,
        )
        val calls = mutableListOf<String>()
        val poster: (String, ByteArray, Int, Int) ->
            GridClient.HttpOutcome =
            { url, body, _, _ ->
                calls.add(url)
                when {
                    url.contains("caps") && calls.size == 1 -> {
                        assertTrue(
                            String(body, Charsets.UTF_8)
                                .contains("FetchInventoryDescendents2"),
                        )
                        GridClient.HttpOutcome.Ok(
                            ("<llsd><map>" +
                                "<key>FetchInventoryDescendents2</key>" +
                                "<uri>http://example.invalid/inv</uri>" +
                                "</map></llsd>")
                                .toByteArray(Charsets.UTF_8),
                        )
                    }
                    else -> {
                        val text = String(body, Charsets.UTF_8)
                        assertTrue(text.contains("<key>folders</key>"))
                        assertTrue(text.contains(rootId))
                        assertTrue(text.contains(agentId))
                        GridClient.HttpOutcome.Ok(
                            fetchReply(
                                categories = category(
                                    objectsId,
                                    "Objects",
                                    6,
                                ),
                                items = item("Wooden Chair", 6, 6),
                            ),
                        )
                    }
                }
            }
        val first = GridClient.fetchInventoryFolder(
            session,
            store,
            rootId,
            forceRefresh = false,
            poster = poster,
        )
        assertTrue(first is GridClient.InventoryFetch.Ok)
        assertEquals(2, calls.size)
        // Cached: no more network calls.
        val second = GridClient.fetchInventoryFolder(
            session,
            store,
            rootId,
            forceRefresh = false,
            poster = poster,
        )
        assertTrue(second is GridClient.InventoryFetch.Ok)
        assertEquals(2, calls.size)
        // Retry forces a refetch, reusing the capability URL.
        val third = GridClient.fetchInventoryFolder(
            session,
            store,
            rootId,
            forceRefresh = true,
            poster = poster,
        )
        assertTrue(third is GridClient.InventoryFetch.Ok)
        assertEquals(3, calls.size)
    }

    @Test
    fun fetchFailuresArePlainMessages() {
        val session = fakeSession()
        fun store(): InventoryStore = InventoryStore().also {
            it.setSkeleton(
                session.inventoryRootId,
                session.inventorySkeleton,
            )
        }
        // Capability not offered.
        val noCap = GridClient.fetchInventoryFolder(
            session,
            store(),
            rootId,
            forceRefresh = false,
            poster = { _, _, _, _ ->
                GridClient.HttpOutcome.Ok(
                    "<llsd><map></map></llsd>"
                        .toByteArray(Charsets.UTF_8),
                )
            },
        )
        assertTrue(noCap is GridClient.InventoryFetch.Failed)
        assertEquals(
            Inventory.NO_CAP_MESSAGE,
            (noCap as GridClient.InventoryFetch.Failed).message,
        )
        // Seed network failure names its stage.
        val noNet = GridClient.fetchInventoryFolder(
            session,
            store(),
            rootId,
            forceRefresh = false,
            poster = { _, _, _, _ -> GridClient.HttpOutcome.Network },
        )
        assertEquals(
            Inventory.SEED_NO_ANSWER_MESSAGE,
            (noNet as GridClient.InventoryFetch.Failed).message,
        )
        // No seed capability at all.
        val noSeed = GridClient.fetchInventoryFolder(
            fakeSession(seedCapability = ""),
            store(),
            rootId,
            forceRefresh = false,
            poster = { _, _, _, _ -> GridClient.HttpOutcome.Network },
        )
        assertEquals(
            Inventory.NO_CAP_MESSAGE,
            (noSeed as GridClient.InventoryFetch.Failed).message,
        )
        for (message in listOf(
            Inventory.NO_CAP_MESSAGE,
            Inventory.SEED_NO_ANSWER_MESSAGE,
            Inventory.FETCH_NO_ANSWER_MESSAGE,
            Inventory.FETCH_REFUSED_MESSAGE,
            Inventory.UNREADABLE_MESSAGE,
            Inventory.TOO_LARGE_MESSAGE,
            Inventory.FETCH_FAILED_MESSAGE,
            Inventory.BAD_FOLDER_MESSAGE,
            Inventory.NO_ROOT_MESSAGE,
            Inventory.NOT_LOGGED_IN_MESSAGE,
        )) {
            assertFalse(message.contains("://"))
            assertFalse(uuidShape.containsMatchIn(message))
        }
    }

    @Test
    fun logoutClearsInventory() {
        val state = ViewerState()
        val stamp = state.beginLogin()
        assertTrue(state.completeLogin(stamp, fakeSession()))
        assertTrue(state.inventory.hasRoot)
        val contents = Inventory.parseFetchResponse(
            fetchReply(
                categories = category(objectsId, "Objects", 6),
                items = "",
            ),
            rootId,
        )!!
        state.inventory.put(contents)
        state.inventory.setCapUrl(
            "FetchInventoryDescendents2",
            "http://example.invalid/inv",
        )
        state.logout()
        assertFalse(state.inventory.hasRoot)
        assertNull(state.inventory.cached(rootId))
        assertNull(state.inventory.folderIdForHandle(null))
        assertEquals(
            "",
            state.inventory.capUrl("FetchInventoryDescendents2"),
        )
        assertFalse(state.inventory.hasAnyCapUrl())
        // The bridge reads logged out after logout.
        InventoryPanelBridge.attach(state)
        val map = InventoryPanelBridge.fetchPanelMap(null, false)
        assertEquals("error", map["status"])
        assertEquals(Inventory.NOT_LOGGED_IN_MESSAGE, map["message"])
    }

    @Test
    fun bridgeWithoutRootIsPlainError() {
        val state = ViewerState()
        val stamp = state.beginLogin()
        val session = fakeSession()
        val bare = Login.Session(
            agentId = session.agentId,
            sessionId = session.sessionId,
            simHost = session.simHost,
            simPort = session.simPort,
            circuitCode = session.circuitCode,
            seedCapability = session.seedCapability,
            firstName = session.firstName,
            lastName = session.lastName,
            message = session.message,
            buddyList = session.buddyList,
        )
        assertTrue(state.completeLogin(stamp, bare))
        InventoryPanelBridge.attach(state)
        val map = InventoryPanelBridge.fetchPanelMap(null, false)
        assertEquals("error", map["status"])
        assertEquals(Inventory.NO_ROOT_MESSAGE, map["message"])
        assertFalse(uuidShape.containsMatchIn(map.toString()))
    }
}
