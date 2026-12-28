package com.wiccansanctuary.viewer.core

/**
 * Real inventory, read-only (0.5.0; fetch fallbacks 0.5.1).
 *
 * Route: the login reply already asks for `inventory-root`
 * and `inventory-skeleton` (folder names and parent links,
 * no items); folder contents come lazily, one folder at a
 * time, from the FetchInventoryDescendents2 capability.
 * That request/response shape is the one OpenSim's
 * FetchInvDescHandler implements: POST an LLSD map
 * `{folders: [{folder_id, owner_id, fetch_folders,
 * fetch_items, sort_order}]}` and read back
 * `{folders: [{folder_id, descendents, categories: [...],
 * items: [...]}]}` where a category carries
 * folder_id/parent_id/name/type and an item carries
 * item_id/parent_id/name/type (asset type)/inv_type.
 *
 * Names and counts only ever leave this file towards the
 * panel: folder and item IDs stay internal, and the panel
 * navigates by opaque handles ("root", "folder-3", ...)
 * assigned here, so no UUID, capability URL, network
 * address or asset ID can reach the screen, a log or an
 * error message. Browsing is read-only: nothing here can
 * wear, rez, move, rename, give or delete anything.
 */
class InventoryFolder(
    /** Internal only. Never shown. */
    val id: String,
    /** Internal only. Never shown. */
    val parentId: String,
    val name: String,
)

class InventoryItem(
    val name: String,
    /** Internal only, for de-duplicating split replies. */
    val id: String = "",
    /** Plain-words type: object, clothing, notecard, ... */
    val typeWord: String,
)

class InventoryContents(
    /** Internal only. Never shown. */
    val folderId: String,
    val folders: List<InventoryFolder>,
    val items: List<InventoryItem>,
    /** Real counts before the display cap below. */
    val totalFolders: Int,
    val totalItems: Int,
    /** Grid-reported descendent count, when it sent one. */
    val descendents: Int,
    /** False when only folders were fetched (items unknown,
     * never shown as a real zero). */
    val itemsKnown: Boolean = true,
    /** Plain degraded-view note, when this is one. */
    val degradedNote: String = "",
) {
    val shownCount: Int get() = folders.size + items.size
    val totalCount: Int
        get() = maxOf(totalFolders + totalItems, descendents)
    val truncated: Boolean get() = totalCount > shownCount
}

object Inventory {
    /** Most rows one folder view hands to the panel. */
    const val MAX_SHOWN_ENTRIES: Int = 1000

    /** Skeleton folders kept from the login reply. */
    const val MAX_SKELETON_FOLDERS: Int = 10_000

    const val ROOT_HANDLE: String = "root"

    const val NOT_LOGGED_IN_MESSAGE: String =
        "Not logged in. Log in on the Login tab, then open " +
            "this panel again."
    const val NO_ROOT_MESSAGE: String =
        "The grid did not send your inventory folders at " +
            "login, so there is nothing to fetch. Log out, " +
            "wait a minute or two, log in again and retry."
    // Stage-specific plain errors (0.5.1): the 0.5.0 live
    // failure showed one generic message that hid which
    // stage failed. Each wording below names its stage in
    // plain words, with no address or ID, so a screenshot
    // pinpoints it. The generic wording is kept only for a
    // true local/connection failure in the shell itself.
    const val NO_CAP_MESSAGE: String =
        "The grid didn't offer inventory fetching, so your " +
            "inventory can't be shown here yet. Nothing was " +
            "changed. Tap Retry to ask again."
    const val SEED_NO_ANSWER_MESSAGE: String =
        "The grid didn't answer when asked for inventory " +
            "fetching. Check your connection and tap Retry."
    const val FETCH_NO_ANSWER_MESSAGE: String =
        "The grid didn't answer the inventory fetch. " +
            "Check your connection and tap Retry."
    const val FETCH_REFUSED_MESSAGE: String =
        "The grid refused the inventory fetch. Tap Retry, " +
            "or log out, wait a minute or two, log in again " +
            "and retry."
    const val UNREADABLE_MESSAGE: String =
        "The grid's inventory answer couldn't be read. " +
            "Tap Retry, or log out and back in and try again."
    const val TOO_LARGE_MESSAGE: String =
        "That folder's inventory answer was too large to " +
            "read here. Tap Retry, or try a smaller folder."
    const val FETCH_FAILED_MESSAGE: String =
        "Could not fetch your inventory from the grid. " +
            "Check your connection and tap Retry."
    const val BAD_FOLDER_MESSAGE: String =
        "The grid did not return that folder. Tap Retry, " +
            "or go back and try another folder."
    const val FOLDERS_ONLY_NOTE: String =
        "Folder names only \u2014 this folder's items " +
            "couldn't be fetched yet. Tap Retry to try " +
            "fetching them again."
    const val SKELETON_ONLY_NOTE: String =
        "Folder names only \u2014 items couldn't be " +
            "fetched from the grid yet."
    const val READ_ONLY_WORDING: String =
        "Read-only for now: you can look through your " +
            "inventory, but not wear, rez, move or delete " +
            "anything yet."

    private val uuidPattern = Regex(
        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-" +
            "[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
    )

    /**
     * A name that is safe to show: control characters gone,
     * a hypergrid-style `@host` suffix stripped, any
     * UUID-shaped text replaced (names only, never UUIDs --
     * even when someone named an item after one), and very
     * long names shortened. Blank becomes [fallback].
     */
    fun cleanName(raw: String, fallback: String): String {
        var name = raw.filter { it.code >= 0x20 && it.code != 0x7F }
            .trim()
        val at = name.lastIndexOf('@')
        if (at > 0) {
            val suffix = name.substring(at + 1)
            if (suffix.isNotEmpty() && !suffix.contains(' ') &&
                (suffix.contains('.') || suffix.contains(':'))
            ) {
                name = name.substring(0, at).trim()
            }
        }
        if (name.isEmpty() || uuidPattern.containsMatchIn(name)) {
            return fallback
        }
        if (name.length > 160) {
            name = name.take(159).trimEnd() + "\u2026"
        }
        return name
    }

    /**
     * Plain-words item type. [invType] is the item's
     * inv_type, [assetType] its type (asset type); either
     * may be missing (-1). Numbers follow the viewer's
     * inventory/asset type tables (texture 0, sound 1,
     * calling card 2, landmark 3, clothing asset 5, object
     * 6, notecard 7, script 10, body part asset 13,
     * wearable 18, animation 20, gesture 21, mesh 22,
     * link 24, setting 56, material 57). Unknown is simply
     * "item", never a number on screen.
     */
    fun typeWord(invType: Int, assetType: Int): String {
        if (invType == 18) {
            return when (assetType) {
                13 -> "body part"
                5 -> "clothing"
                else -> "wearable"
            }
        }
        invTypeWord(invType)?.let { return it }
        return assetTypeWord(assetType) ?: "item"
    }

    private fun invTypeWord(invType: Int): String? = when (invType) {
        0 -> "texture"
        1 -> "sound"
        2 -> "calling card"
        3 -> "landmark"
        4, 10 -> "script"
        5 -> "clothing"
        6 -> "object"
        7 -> "notecard"
        8, 9, 25 -> "folder"
        13 -> "body part"
        15 -> "snapshot"
        17 -> "attachment"
        19, 20 -> "animation"
        21 -> "gesture"
        22 -> "mesh"
        24 -> "link"
        56 -> "setting"
        57 -> "material"
        else -> null
    }

    private fun assetTypeWord(assetType: Int): String? =
        when (assetType) {
            0 -> "texture"
            1, 17 -> "sound"
            2 -> "calling card"
            3 -> "landmark"
            4, 10, 11 -> "script"
            5 -> "clothing"
            6 -> "object"
            7 -> "notecard"
            8, 9, 14, 25 -> "folder"
            12, 15 -> "snapshot"
            13 -> "body part"
            19, 20 -> "animation"
            21 -> "gesture"
            22 -> "mesh"
            24 -> "link"
            56 -> "setting"
            57 -> "material"
            else -> null
        }

    /**
     * Inventory root + skeleton from the login reply.
     * OpenSim sends `inventory-root` as an array holding one
     * struct with folder_id, and `inventory-skeleton` as an
     * array of structs with name/parent_id/version/
     * type_default/folder_id. Both are parsed tolerantly:
     * entries without a valid folder ID are skipped, the
     * root falls back to the skeleton folder with no parent,
     * and anything unusable reads as no skeleton rather
     * than throwing. IDs stay internal.
     */
    fun parseSkeleton(
        response: Map<String, XmlRpcValue>,
    ): Pair<String, List<InventoryFolder>> {
        val folders = mutableListOf<InventoryFolder>()
        val seen = mutableSetOf<String>()
        val skeleton = response["inventory-skeleton"]
            ?: response["inventory_skeleton"]
        val entries: List<XmlRpcValue> = when (skeleton) {
            is XmlRpcValue.ArrayVal -> skeleton.values
            is XmlRpcValue.StructVal -> skeleton.members.values.toList()
            else -> emptyList()
        }
        for (entry in entries) {
            if (folders.size >= MAX_SKELETON_FOLDERS) break
            val dict = entry.structValue ?: continue
            val id = (dict["folder_id"]?.stringValue
                ?: dict["category_id"]?.stringValue ?: "")
                .trim().lowercase()
            if (!Lludp.isUuid(id) || !seen.add(id)) continue
            val parentId = (dict["parent_id"]?.stringValue ?: "")
                .trim().lowercase()
            folders.add(
                InventoryFolder(
                    id = id,
                    parentId = if (Lludp.isUuid(parentId)) parentId else "",
                    name = cleanName(
                        dict["name"]?.stringValue ?: "",
                        "Unnamed folder",
                    ),
                ),
            )
        }
        var rootId = parseRootId(
            response["inventory-root"] ?: response["inventory_root"],
        )
        if (rootId.isEmpty() || folders.none { it.id == rootId }) {
            // Fall back to the parentless skeleton folder
            // (OpenSim's root), preferring the usual name.
            val parentless = folders.filter {
                it.parentId.isEmpty() || isZeroUuid(it.parentId)
            }
            rootId = (parentless.firstOrNull {
                it.name.equals("My Inventory", ignoreCase = true)
            } ?: parentless.firstOrNull())?.id ?: rootId
        }
        return rootId to folders
    }

    private fun isZeroUuid(id: String): Boolean =
        id.all { it == '0' || it == '-' }

    private fun parseRootId(value: XmlRpcValue?): String {
        val candidates: List<XmlRpcValue> = when (value) {
            is XmlRpcValue.ArrayVal -> value.values
            is XmlRpcValue.StructVal -> listOf(value)
            is XmlRpcValue.Str -> listOf(value)
            else -> emptyList()
        }
        for (candidate in candidates) {
            val dict = candidate.structValue
            val id = if (dict != null) {
                dict["folder_id"]?.stringValue
                    ?: dict["category_id"]?.stringValue ?: ""
            } else {
                candidate.stringValue ?: ""
            }
            val clean = id.trim().lowercase()
            if (Lludp.isUuid(clean) && !isZeroUuid(clean)) return clean
        }
        return ""
    }

    /**
     * FetchInventoryDescendents2 request body for one
     * folder: fetch its subfolders and its items.
     */
    fun fetchRequestBody(
        folderId: String,
        ownerId: String,
        fetchItems: Boolean = true,
    ): ByteArray =
        ("<llsd><map><key>folders</key><array><map>" +
            "<key>folder_id</key><uuid>$folderId</uuid>" +
            "<key>owner_id</key><uuid>$ownerId</uuid>" +
            "<key>fetch_folders</key><boolean>1</boolean>" +
            "<key>fetch_items</key><boolean>" +
            (if (fetchItems) "1" else "0") + "</boolean>" +
            "<key>sort_order</key><integer>0</integer>" +
            "</map></array></map></llsd>")
            .toByteArray(Charsets.UTF_8)

    /**
     * Parse a FetchInventoryDescendents2 reply for
     * [requestedFolderId]. Returns the folder's contents
     * (possibly empty: an empty folder is a real answer),
     * or null when the reply is malformed or the grid did
     * not return that folder, so the panel can offer Retry
     * instead of showing invented contents. Entries
     * without a valid ID are skipped; duplicate folders
     * collapse. Folders and items sort by name, and the
     * shown rows are capped with the real counts kept.
     * Never throws.
     */
    fun parseFetchResponse(
        data: ByteArray,
        requestedFolderId: String,
        itemsKnown: Boolean = true,
    ): InventoryContents? = try {
        parseFetchResponseChecked(data, requestedFolderId, itemsKnown)
    } catch (_: Exception) {
        null
    }

    private fun parseFetchResponseChecked(
        data: ByteArray,
        requestedFolderId: String,
        itemsKnown: Boolean,
    ): InventoryContents? {
        val root = XmlTree.parse(data) ?: return null
        val foldersArray = arrayForKey(root, "folders")
            ?: return null
        var chosen: XmlNode? = null
        var first: XmlNode? = null
        for (folder in foldersArray.children("map")) {
            if (first == null) first = folder
            val id = scalarPairs(folder)["folder_id"]
                ?.trim()?.lowercase()
            if (id == requestedFolderId.lowercase()) {
                chosen = folder
                break
            }
        }
        val folderNode = chosen ?: first ?: return null
        val folderId = scalarPairs(folderNode)["folder_id"]
            ?.trim()?.lowercase()
        if (folderId.isNullOrEmpty() || !Lludp.isUuid(folderId)) {
            return null
        }
        val descendents = scalarPairs(folderNode)["descendents"]
            ?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0

        val folders = mutableListOf<InventoryFolder>()
        val seenFolders = mutableSetOf<String>()
        val categories = arrayForKey(folderNode, "categories")
        if (categories != null) {
            for (category in categories.children("map")) {
                val pairs = scalarPairs(category)
                val id = (pairs["folder_id"] ?: pairs["category_id"]
                    ?: "").trim().lowercase()
                if (!Lludp.isUuid(id) || !seenFolders.add(id)) {
                    continue
                }
                val parentId = (pairs["parent_id"] ?: "")
                    .trim().lowercase()
                folders.add(
                    InventoryFolder(
                        id = id,
                        parentId = if (Lludp.isUuid(parentId)) {
                            parentId
                        } else {
                            folderId
                        },
                        name = cleanName(
                            pairs["name"] ?: "",
                            "Unnamed folder",
                        ),
                    ),
                )
            }
        }

        val items = mutableListOf<InventoryItem>()
        val itemsArray = arrayForKey(folderNode, "items")
        if (itemsArray != null) {
            for (item in itemsArray.children("map")) {
                val pairs = scalarPairs(item)
                val itemId = (pairs["item_id"] ?: "")
                    .trim().lowercase()
                if (itemId.isNotEmpty() && !Lludp.isUuid(itemId)) {
                    continue
                }
                items.add(
                    InventoryItem(
                        id = itemId,
                        name = cleanName(
                            pairs["name"] ?: "",
                            "Unnamed item",
                        ),
                        typeWord = typeWord(
                            pairs["inv_type"]?.trim()
                                ?.toIntOrNull() ?: -1,
                            pairs["type"]?.trim()
                                ?.toIntOrNull() ?: -1,
                        ),
                    ),
                )
            }
        }

        return contentsFromEntries(
            folderId = folderId,
            folders = folders,
            items = items,
            // A folders-only answer's descendent count can
            // include items we did not fetch; do not let it
            // read as truncation of what is shown.
            descendents = if (itemsKnown) descendents else folders.size,
            itemsKnown = itemsKnown,
        )
    }

    /**
     * One folder view from raw entries, whichever route
     * fetched them (capability, UDP, skeleton): duplicate
     * folders/items collapse, rows sort by name, shown rows
     * are capped with the real counts kept.
     */
    fun contentsFromEntries(
        folderId: String,
        folders: List<InventoryFolder>,
        items: List<InventoryItem>,
        descendents: Int,
        itemsKnown: Boolean = true,
        degradedNote: String = "",
    ): InventoryContents {
        val uniqueFolders = folders.distinctBy { it.id }
        val uniqueItems = items.distinctBy {
            if (it.id.isNotEmpty()) it.id else it.name + "|" + it.typeWord
        }
        val sortedFolders = uniqueFolders.sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER) { it.name },
        )
        val sortedItems = uniqueItems.sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER) { it.name },
        )
        val shownFolders = sortedFolders.take(MAX_SHOWN_ENTRIES)
        val shownItems = sortedItems.take(
            (MAX_SHOWN_ENTRIES - shownFolders.size).coerceAtLeast(0),
        )
        return InventoryContents(
            folderId = folderId,
            folders = shownFolders,
            items = shownItems,
            totalFolders = sortedFolders.size,
            totalItems = sortedItems.size,
            descendents = descendents,
            itemsKnown = itemsKnown,
            degradedNote = degradedNote,
        )
    }

    /**
     * Parse one UDP InventoryDescendents packet body (Low
     * 278, template layout verified against the message
     * template): AgentData AgentID/FolderID/OwnerID/
     * Version S32/Descendents S32, then FolderData and
     * ItemData variable blocks. OpenSim splits a big folder
     * over several packets and may include a null-ID
     * terminating entry; zero IDs are skipped. Returns the
     * entries in this one packet (descendents is the
     * grid's total for the folder), or null when malformed.
     * Never throws. IDs stay internal.
     */
    fun parseUdpDescendents(body: ByteArray): InventoryContents? = try {
        parseUdpDescendentsChecked(body)
    } catch (_: Exception) {
        null
    }

    private fun parseUdpDescendentsChecked(
        body: ByteArray,
    ): InventoryContents? {
        val reader = UdpReader(body)
        reader.uuid() ?: return null // AgentID
        val folderId = reader.uuid() ?: return null
        reader.uuid() ?: return null // OwnerID
        reader.le32() ?: return null // Version
        val descendents = reader.le32() ?: return null
        if (!Lludp.isUuid(folderId) || isZeroUuid(folderId)) return null

        val folderCount = reader.u8() ?: return null
        val folders = mutableListOf<InventoryFolder>()
        repeat(folderCount) {
            val id = reader.uuid() ?: return null
            val parentId = reader.uuid() ?: return null
            reader.u8() ?: return null // Type S8
            val name = reader.var1String() ?: return null
            if (Lludp.isUuid(id) && !isZeroUuid(id)) {
                folders.add(
                    InventoryFolder(
                        id = id,
                        parentId = if (Lludp.isUuid(parentId)) {
                            parentId
                        } else {
                            folderId
                        },
                        name = cleanName(name, "Unnamed folder"),
                    ),
                )
            }
        }

        val itemCount = reader.u8() ?: return null
        val items = mutableListOf<InventoryItem>()
        repeat(itemCount) {
            val itemId = reader.uuid() ?: return null
            reader.uuid() ?: return null // FolderID
            reader.uuid() ?: return null // CreatorID
            reader.uuid() ?: return null // OwnerID
            reader.uuid() ?: return null // GroupID
            repeat(5) { reader.le32() ?: return null } // masks
            reader.u8() ?: return null // GroupOwned
            reader.uuid() ?: return null // AssetID
            val assetType = reader.s8() ?: return null
            val invType = reader.s8() ?: return null
            reader.le32() ?: return null // Flags
            reader.u8() ?: return null // SaleType
            reader.le32() ?: return null // SalePrice
            val name = reader.var1String() ?: return null
            reader.var1String() ?: return null // Description
            reader.le32() ?: return null // CreationDate
            reader.le32() ?: return null // CRC
            if (Lludp.isUuid(itemId) && !isZeroUuid(itemId)) {
                items.add(
                    InventoryItem(
                        id = itemId,
                        name = cleanName(name, "Unnamed item"),
                        typeWord = typeWord(invType, assetType),
                    ),
                )
            }
        }
        return contentsFromEntries(
            folderId = folderId,
            folders = folders,
            items = items,
            descendents = descendents.coerceAtLeast(0),
        )
    }

    /** Bounds-checked little-endian reader; null on overrun. */
    private class UdpReader(private val body: ByteArray) {
        private var offset: Int = 0

        fun uuid(): String? {
            if (offset + 16 > body.size) return null
            val value = Lludp.uuidString(body, offset)
            offset += 16
            return value
        }

        fun le32(): Int? {
            if (offset + 4 > body.size) return null
            val value = (body[offset].toInt() and 0xFF) or
                ((body[offset + 1].toInt() and 0xFF) shl 8) or
                ((body[offset + 2].toInt() and 0xFF) shl 16) or
                ((body[offset + 3].toInt() and 0xFF) shl 24)
            offset += 4
            return value
        }

        fun u8(): Int? {
            if (offset >= body.size) return null
            return body[offset++].toInt() and 0xFF
        }

        fun s8(): Int? = u8()?.let { if (it > 127) it - 256 else it }

        fun var1String(): String? {
            val length = u8() ?: return null
            if (offset + length > body.size) return null
            val raw = body.copyOfRange(offset, offset + length)
            offset += length
            // Null-terminated with the terminator counted,
            // as the sim writes its string fields.
            val text = String(raw, Charsets.UTF_8)
            return text.trimEnd('\u0000')
        }
    }

    /** The `<array>` value of [key] in the first map holding it. */
    private fun arrayForKey(node: XmlNode, key: String): XmlNode? {
        val maps = if (node.name == "map") {
            listOf(node)
        } else {
            node.descendants("map")
        }
        for (map in maps) {
            val children = map.children
            for (index in children.indices) {
                if (children[index].name == "key" &&
                    children[index].text == key &&
                    index + 1 < children.size &&
                    children[index + 1].name == "array"
                ) {
                    return children[index + 1]
                }
            }
            if (node.name == "map") return null
        }
        return null
    }

    /** Key/value pairs of one LLSD `<map>`, scalar values only. */
    private fun scalarPairs(map: XmlNode): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val children = map.children
        for (index in children.indices) {
            if (children[index].name != "key" ||
                index + 1 >= children.size
            ) {
                continue
            }
            val next = children[index + 1]
            if (next.name != "map" && next.name != "array") {
                out[children[index].text] = next.text
            }
        }
        return out
    }
}


/**
 * Merges the split UDP InventoryDescendents packets for
 * one folder (OpenSim sends folders and items in separate
 * packets, capped per packet). Complete when the entries
 * received reach the grid's descendent total, or at once
 * for an empty folder. A timed-out partial merge is still
 * real data: its counts say how much arrived and the
 * descendent total marks it truncated, never invented.
 */
class UdpInventoryAccumulator(private val folderId: String) {
    private val folders = mutableListOf<InventoryFolder>()
    private val items = mutableListOf<InventoryItem>()
    private var descendents: Int = -1

    /** True when this packet finished the folder. */
    fun add(packet: InventoryContents): Boolean {
        if (packet.folderId != folderId) return isComplete
        descendents = maxOf(descendents, packet.descendents)
        folders.addAll(packet.folders)
        items.addAll(packet.items)
        return isComplete
    }

    val receivedAny: Boolean get() = descendents >= 0

    val isComplete: Boolean
        get() = descendents == 0 ||
            (descendents > 0 &&
                folders.distinctBy { it.id }.size +
                items.distinctBy { it.id }.size >= descendents)

    fun result(): InventoryContents? {
        if (!receivedAny) return null
        return Inventory.contentsFromEntries(
            folderId = folderId,
            folders = folders,
            items = items,
            descendents = descendents,
        )
    }
}

/**
 * Inventory state for one login: the skeleton from the
 * login reply, lazily fetched folder contents (cached per
 * folder), the internal capability URL, and the opaque
 * handles the panel navigates by. Cleared on logout, so
 * the panel can never show the previous session's
 * inventory. Thread-safe: the panel fetches off the main
 * thread while logout can happen on it.
 */
class InventoryStore {
    private val lock = Any()
    private var rootId: String = ""
    private var skeleton: List<InventoryFolder> = emptyList()
    private val cache = mutableMapOf<String, InventoryContents>()
    private val handleById = mutableMapOf<String, String>()
    private val idByHandle = mutableMapOf<String, String>()
    private var nextHandle: Int = 1

    // Internal only; capability URLs never leave the app.
    // Keyed by capability name: FetchInventoryDescendents2
    // first, WebFetchInventoryDescendents as fallback
    // (0.5.1). The preferred name is whichever route last
    // worked, so later folders try it first.
    private val capUrls = mutableMapOf<String, String>()
    private var preferredCap: String = ""

    fun capUrl(name: String): String =
        synchronized(lock) { capUrls[name] ?: "" }

    fun setCapUrl(name: String, url: String) {
        synchronized(lock) { capUrls[name] = url }
    }

    fun preferredCapName(): String =
        synchronized(lock) { preferredCap }

    fun setPreferredCap(name: String) {
        synchronized(lock) { preferredCap = name }
    }

    fun hasAnyCapUrl(): Boolean =
        synchronized(lock) { capUrls.isNotEmpty() }

    fun setSkeleton(root: String, folders: List<InventoryFolder>) {
        synchronized(lock) {
            clearLocked()
            rootId = root
            skeleton = folders
            if (root.isNotEmpty()) {
                handleById[root] = Inventory.ROOT_HANDLE
                idByHandle[Inventory.ROOT_HANDLE] = root
            }
            for (folder in folders) registerLocked(folder.id)
        }
    }

    fun clear() {
        synchronized(lock) { clearLocked() }
    }

    private fun clearLocked() {
        rootId = ""
        skeleton = emptyList()
        cache.clear()
        handleById.clear()
        idByHandle.clear()
        nextHandle = 1
        capUrls.clear()
        preferredCap = ""
    }

    val hasRoot: Boolean get() = synchronized(lock) { rootId.isNotEmpty() }

    /** Internal folder ID for a panel handle, or null. */
    fun folderIdForHandle(handle: String?): String? =
        synchronized(lock) {
            if (handle.isNullOrEmpty() || handle == Inventory.ROOT_HANDLE) {
                rootId.ifEmpty { null }
            } else {
                idByHandle[handle]
            }
        }

    /** Display name for a folder, from skeleton or cache. */
    fun folderName(folderId: String): String = synchronized(lock) {
        if (folderId == rootId) {
            return@synchronized skeleton
                .firstOrNull { it.id == folderId }?.name
                ?: "My Inventory"
        }
        skeleton.firstOrNull { it.id == folderId }?.name
            ?: cache.values.firstNotNullOfOrNull { contents ->
                contents.folders.firstOrNull { it.id == folderId }?.name
            }
            ?: "Folder"
    }

    /** Direct subfolders known from the skeleton. */
    fun skeletonChildCount(folderId: String): Int =
        synchronized(lock) {
            skeleton.count { it.parentId == folderId }
        }

    /**
     * Degraded folder view from the login skeleton alone:
     * real folder names, no items, plainly labelled with
     * [stageMessage] saying why fetching failed. Better
     * than total failure, and never fake items or counts:
     * the item count reads as unknown, not zero. Null when
     * the skeleton does not know this folder at all.
     */
    fun skeletonContents(
        folderId: String,
        stageMessage: String,
    ): InventoryContents? = synchronized(lock) {
        if (skeleton.none { it.id == folderId }) {
            return@synchronized null
        }
        Inventory.contentsFromEntries(
            folderId = folderId,
            folders = skeleton.filter { it.parentId == folderId },
            items = emptyList(),
            descendents = skeleton.count { it.parentId == folderId },
            itemsKnown = false,
            degradedNote = Inventory.SKELETON_ONLY_NOTE +
                " " + stageMessage,
        )
    }

    fun cached(folderId: String): InventoryContents? =
        synchronized(lock) { cache[folderId] }

    fun put(contents: InventoryContents) {
        synchronized(lock) {
            cache[contents.folderId] = contents
            for (folder in contents.folders) registerLocked(folder.id)
        }
    }

    private fun registerLocked(folderId: String): String {
        handleById[folderId]?.let { return it }
        val handle = "folder-${nextHandle++}"
        handleById[folderId] = handle
        idByHandle[handle] = folderId
        return handle
    }

    /**
     * The panel view of one folder's contents: names,
     * plain-words types, counts and opaque handles only.
     * No ID, address or capability URL exists in this map.
     */
    fun contentsToPanelMap(
        contents: InventoryContents,
    ): Map<String, Any?> = synchronized(lock) {
        val folderRows = contents.folders.map { folder ->
            mapOf<String, Any?>(
                "handle" to registerLocked(folder.id),
                "name" to folder.name,
                "subfolderCount" to skeletonChildCount(folder.id),
            )
        }
        val itemRows = contents.items.map { item ->
            mapOf<String, Any?>(
                "name" to item.name,
                "type" to item.typeWord,
            )
        }
        mapOf(
            "status" to "ok",
            "folderName" to folderName(contents.folderId),
            "folders" to folderRows,
            "items" to itemRows,
            "folderCount" to contents.totalFolders,
            "itemCount" to contents.totalItems,
            "shownCount" to contents.shownCount,
            "totalCount" to contents.totalCount,
            "truncated" to contents.truncated,
            "itemsKnown" to contents.itemsKnown,
            "note" to contents.degradedNote.ifEmpty {
                if (contents.itemsKnown) {
                    ""
                } else {
                    Inventory.FOLDERS_ONLY_NOTE
                }
            },
            "message" to "",
        )
    }

    companion object {
        /** Plain error view for the panel. No IDs or addresses. */
        fun errorPanelMap(message: String): Map<String, Any?> = mapOf(
            "status" to "error",
            "folderName" to "",
            "folders" to emptyList<Map<String, Any?>>(),
            "items" to emptyList<Map<String, Any?>>(),
            "folderCount" to 0,
            "itemCount" to 0,
            "shownCount" to 0,
            "totalCount" to 0,
            "truncated" to false,
            "itemsKnown" to true,
            "note" to "",
            "message" to message,
        )
    }
}
