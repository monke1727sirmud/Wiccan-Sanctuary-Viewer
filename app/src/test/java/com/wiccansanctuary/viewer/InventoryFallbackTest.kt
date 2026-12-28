package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.Inventory
import com.wiccansanctuary.viewer.core.InventoryStore
import com.wiccansanctuary.viewer.core.Lludp
import com.wiccansanctuary.viewer.core.Login
import com.wiccansanctuary.viewer.core.UdpInventoryAccumulator
import com.wiccansanctuary.viewer.net.GridClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.5.1 inventory fetch fallbacks. Live evidence: 0.5.0's
 * capability fetch failed on the Galaxy behind one generic
 * message, while AvatarPickerSearch (same seed mechanism,
 * sim host) worked -- so the failing stage was hidden.
 * These tests pin the fallback order (second capability
 * name, folders-only retry), the stage-specific plain
 * wording, the UDP InventoryDescendents route with split
 * packets, and the skeleton-only degraded view. The live
 * fetch itself can only be proven on the Galaxy.
 */
class InventoryFallbackTest {
    private val rootId = "11111111-2222-3333-4444-555555555555"
    private val objectsId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
    private val agentId = "87654321-4321-4321-4321-cba987654321"
    private val uuidShape = Regex(
        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-" +
            "[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
    )

    private fun session(): Login.Session = Login.Session(
        agentId = agentId,
        sessionId = "99999999-8888-7777-6666-555555555555",
        simHost = "example.invalid",
        simPort = 9000,
        circuitCode = 424242,
        seedCapability = "http://example.invalid/caps",
        firstName = "Ada",
        lastName = "Resident",
        message = "",
        buddyList = emptyList(),
        inventoryRootId = rootId,
        inventorySkeleton = listOf(
            com.wiccansanctuary.viewer.core.InventoryFolder(
                rootId,
                "",
                "My Inventory",
            ),
            com.wiccansanctuary.viewer.core.InventoryFolder(
                objectsId,
                rootId,
                "Objects",
            ),
        ),
    )

    private fun store(): InventoryStore = InventoryStore().also {
        it.setSkeleton(rootId, session().inventorySkeleton)
    }

    private fun seedReply(capName: String, url: String): ByteArray =
        ("<llsd><map><key>$capName</key><uri>$url</uri>" +
            "</map></llsd>").toByteArray(Charsets.UTF_8)

    private fun fetchReply(items: String): ByteArray = (
        "<llsd><map><key>folders</key><array><map>" +
            "<key>descendents</key><integer>2</integer>" +
            "<key>folder_id</key><uuid>$rootId</uuid>" +
            "<key>categories</key><array><map>" +
            "<key>folder_id</key><uuid>$objectsId</uuid>" +
            "<key>parent_id</key><uuid>$rootId</uuid>" +
            "<key>name</key><string>Objects</string>" +
            "<key>type</key><integer>6</integer>" +
            "</map></array>" +
            "<key>items</key><array>$items</array>" +
            "</map></array></map></llsd>"
        ).toByteArray(Charsets.UTF_8)

    private fun itemXml(name: String): String =
        "<map><key>item_id</key>" +
            "<uuid>33333333-4444-5555-6666-777777777777</uuid>" +
            "<key>name</key><string>$name</string>" +
            "<key>type</key><integer>6</integer>" +
            "<key>inv_type</key><integer>6</integer></map>"

    @Test
    fun webCapNameIsTriedWhenV2Refused() {
        val asked = mutableListOf<String>()
        val result = GridClient.fetchInventoryFolder(
            session(),
            store(),
            rootId,
            forceRefresh = false,
            poster = { url, body, _, _ ->
                val text = String(body, Charsets.UTF_8)
                when {
                    url.endsWith("/caps") -> {
                        val cap = if (
                            text.contains("WebFetchInventoryDescendents")
                        ) {
                            "WebFetchInventoryDescendents"
                        } else {
                            "FetchInventoryDescendents2"
                        }
                        asked.add(cap)
                        GridClient.HttpOutcome.Ok(
                            seedReply(cap, "http://example.invalid/$cap"),
                        )
                    }
                    url.contains("FetchInventoryDescendents2") ->
                        GridClient.HttpOutcome.HttpError(404)
                    else -> GridClient.HttpOutcome.Ok(
                        fetchReply(itemXml("Wooden Chair")),
                    )
                }
            },
        )
        assertTrue(result is GridClient.InventoryFetch.Ok)
        val contents = (result as GridClient.InventoryFetch.Ok).contents
        assertEquals(listOf("Objects"), contents.folders.map { it.name })
        assertEquals(listOf("Wooden Chair"), contents.items.map { it.name })
        assertEquals(
            listOf(
                "FetchInventoryDescendents2",
                "WebFetchInventoryDescendents",
            ),
            asked,
        )
    }

    @Test
    fun tooLargeAnswerRetriesFoldersOnly() {
        var fetches = 0
        val result = GridClient.fetchInventoryFolder(
            session(),
            store(),
            rootId,
            forceRefresh = false,
            poster = { url, body, _, _ ->
                if (url.endsWith("/caps")) {
                    GridClient.HttpOutcome.Ok(
                        seedReply(
                            "FetchInventoryDescendents2",
                            "http://example.invalid/inv",
                        ),
                    )
                } else {
                    fetches++
                    val text = String(body, Charsets.UTF_8)
                    if (text.contains(
                            "<key>fetch_items</key><boolean>1</boolean>",
                        )
                    ) {
                        GridClient.HttpOutcome.TooLarge
                    } else {
                        GridClient.HttpOutcome.Ok(fetchReply(""))
                    }
                }
            },
        )
        assertTrue(result is GridClient.InventoryFetch.Ok)
        val contents = (result as GridClient.InventoryFetch.Ok).contents
        assertEquals(2, fetches)
        assertFalse(contents.itemsKnown)
        assertEquals(listOf("Objects"), contents.folders.map { it.name })
        assertFalse(contents.truncated)
    }

    @Test
    fun stageWordingNamesTheFailingStage() {
        fun fetchWith(
            fetchOutcome: GridClient.HttpOutcome,
        ): String {
            val result = GridClient.fetchInventoryFolder(
                session(),
                store(),
                rootId,
                forceRefresh = false,
                poster = { url, _, _, _ ->
                    if (url.endsWith("/caps")) {
                        // Only the v2 cap is offered.
                        GridClient.HttpOutcome.Ok(
                            seedReply(
                                "FetchInventoryDescendents2",
                                "http://example.invalid/inv",
                            ),
                        )
                    } else {
                        fetchOutcome
                    }
                },
            )
            assertTrue(result is GridClient.InventoryFetch.Failed)
            return (result as GridClient.InventoryFetch.Failed).message
        }
        assertEquals(
            Inventory.FETCH_REFUSED_MESSAGE,
            fetchWith(GridClient.HttpOutcome.HttpError(500)),
        )
        assertEquals(
            Inventory.FETCH_NO_ANSWER_MESSAGE,
            fetchWith(GridClient.HttpOutcome.Network),
        )
        assertEquals(
            Inventory.UNREADABLE_MESSAGE,
            fetchWith(
                GridClient.HttpOutcome.Ok(
                    "garbage".toByteArray(Charsets.UTF_8),
                ),
            ),
        )
        assertEquals(
            Inventory.TOO_LARGE_MESSAGE,
            fetchWith(GridClient.HttpOutcome.TooLarge),
        )
        // Every stage wording is plain: no address, no ID.
        for (message in listOf(
            Inventory.NO_CAP_MESSAGE,
            Inventory.SEED_NO_ANSWER_MESSAGE,
            Inventory.FETCH_NO_ANSWER_MESSAGE,
            Inventory.FETCH_REFUSED_MESSAGE,
            Inventory.UNREADABLE_MESSAGE,
            Inventory.TOO_LARGE_MESSAGE,
        )) {
            assertFalse(message.contains("://"))
            assertFalse(uuidShape.containsMatchIn(message))
        }
    }

    // --- UDP InventoryDescendents fixture, template layout ---

    private fun le32(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte(),
        ((value shr 16) and 0xFF).toByte(),
        ((value shr 24) and 0xFF).toByte(),
    )

    private fun var1(text: String): ByteArray {
        val bytes = text.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        return byteArrayOf(bytes.size.toByte()) + bytes
    }

    private fun udpFolder(
        id: String,
        name: String,
    ): ByteArray =
        Lludp.uuidBytes(id) + Lludp.uuidBytes(rootId) +
            byteArrayOf(6) + var1(name)

    private fun udpItem(id: String, name: String): ByteArray {
        var out = Lludp.uuidBytes(id) + Lludp.uuidBytes(rootId) +
            Lludp.uuidBytes(agentId) + Lludp.uuidBytes(agentId) +
            ByteArray(16)
        repeat(5) { out += le32(-1) } // masks
        out += byteArrayOf(0) // GroupOwned
        out += ByteArray(16) // AssetID
        out += byteArrayOf(6, 6) // Type, InvType
        out += le32(0) // Flags
        out += byteArrayOf(0) // SaleType
        out += le32(0) // SalePrice
        out += var1(name)
        out += var1("")
        out += le32(1700000000) // CreationDate
        out += le32(0) // CRC
        return out
    }

    private fun udpPacket(
        descendents: Int,
        folders: List<ByteArray>,
        items: List<ByteArray>,
    ): ByteArray {
        var out = Lludp.uuidBytes(agentId) +
            Lludp.uuidBytes(rootId) + Lludp.uuidBytes(agentId) +
            le32(3) + le32(descendents)
        out += byteArrayOf(folders.size.toByte())
        for (folder in folders) out += folder
        out += byteArrayOf(items.size.toByte())
        for (item in items) out += item
        return out
    }

    @Test
    fun udpDescendentsParseAndMergeSplitPackets() {
        val zero = "00000000-0000-0000-0000-000000000000"
        val foldersPacket = Inventory.parseUdpDescendents(
            udpPacket(
                descendents = 3,
                folders = listOf(
                    udpFolder(objectsId, "Objects"),
                    // Null terminating entry: skipped.
                    udpFolder(zero, ""),
                ),
                items = emptyList(),
            ),
        )
        assertNotNull(foldersPacket)
        assertEquals(
            listOf("Objects"),
            foldersPacket!!.folders.map { it.name },
        )
        val itemsPacket = Inventory.parseUdpDescendents(
            udpPacket(
                descendents = 3,
                folders = emptyList(),
                items = listOf(
                    udpItem(
                        "33333333-4444-5555-6666-777777777777",
                        "Wooden Chair",
                    ),
                    udpItem(
                        "44444444-5555-6666-7777-888888888888",
                        "Blue Shirt",
                    ),
                ),
            ),
        )
        assertNotNull(itemsPacket)

        val accumulator = UdpInventoryAccumulator(rootId)
        assertFalse(accumulator.add(foldersPacket))
        assertTrue(accumulator.add(itemsPacket!!))
        val merged = accumulator.result()
        assertNotNull(merged)
        assertEquals(1, merged!!.totalFolders)
        assertEquals(2, merged.totalItems)
        assertFalse(merged.truncated)
        assertEquals("object", merged.items.first().typeWord)
    }

    @Test
    fun udpMalformedPacketsAreNull() {
        assertNull(Inventory.parseUdpDescendents(ByteArray(0)))
        assertNull(
            Inventory.parseUdpDescendents(
                "garbage".toByteArray(Charsets.UTF_8),
            ),
        )
        val truncated = udpPacket(
            descendents = 1,
            folders = listOf(udpFolder(objectsId, "Objects")),
            items = emptyList(),
        ).copyOf(40)
        assertNull(Inventory.parseUdpDescendents(truncated))
        // Empty folder over UDP is a real answer.
        val empty = Inventory.parseUdpDescendents(
            udpPacket(0, emptyList(), emptyList()),
        )
        assertNotNull(empty)
        assertEquals(0, empty!!.totalCount)
    }

    @Test
    fun udpRequestBodyMatchesTemplate() {
        val ids = Lludp.SessionIds(
            agentId,
            "99999999-8888-7777-6666-555555555555",
            424242,
            "Ada Resident",
        )
        val body = Lludp.fetchInventoryDescendentsBody(
            ids,
            rootId,
            agentId,
        )
        // AgentID, SessionID, FolderID, OwnerID, SortOrder,
        // FetchFolders, FetchItems.
        assertEquals(16 * 4 + 4 + 2, body.size)
        assertEquals(agentId, Lludp.uuidString(body, 0))
        assertEquals(rootId, Lludp.uuidString(body, 32))
        assertEquals(1, body[body.size - 2].toInt())
        assertEquals(1, body[body.size - 1].toInt())
        assertEquals(277, Lludp.MSG_FETCH_INVENTORY_DESCENDENTS)
        assertEquals(278, Lludp.MSG_INVENTORY_DESCENDENTS)
    }

    @Test
    fun skeletonDegradedViewIsLabelledAndNameOnly() {
        val store = store()
        val degraded = store.skeletonContents(
            rootId,
            Inventory.FETCH_NO_ANSWER_MESSAGE,
        )
        assertNotNull(degraded)
        assertFalse(degraded!!.itemsKnown)
        assertEquals(listOf("Objects"), degraded.folders.map { it.name })
        assertTrue(degraded.items.isEmpty())
        val map = store.contentsToPanelMap(degraded)
        assertEquals("ok", map["status"])
        assertEquals(false, map["itemsKnown"])
        val note = map["note"] as String
        assertTrue(note.contains("Folder names only"))
        assertTrue(note.contains("didn't answer"))
        assertFalse(uuidShape.containsMatchIn(map.toString()))
        // Unknown folder: no degraded view invented.
        assertNull(
            store.skeletonContents(
                "55555555-6666-7777-8888-999999999999",
                Inventory.FETCH_NO_ANSWER_MESSAGE,
            ),
        )
    }
}
