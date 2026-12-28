package com.wiccansanctuary.viewer

import com.wiccansanctuary.viewer.core.Inventory
import com.wiccansanctuary.viewer.core.InventoryStore
import com.wiccansanctuary.viewer.core.ViewerState
import com.wiccansanctuary.viewer.net.Circuit
import com.wiccansanctuary.viewer.net.GridClient

/**
 * Hands the embedded Flutter panel its read-only inventory
 * (0.5.0; fetch fallbacks 0.5.1) without anything
 * sensitive crossing the bridge.
 *
 * The panel activity runs in the same process as the shell,
 * so it reaches the live [ViewerState] through here instead
 * of through intent extras: the seed capability, folder IDs
 * and item IDs never leave Kotlin. The panel asks by opaque
 * handle ("root", "folder-3", ...) and gets back names,
 * plain-words types and counts only. Logout clears the
 * store, so a panel opened afterwards -- or a fetch that
 * lands after logout -- reads as not logged in, never as
 * the previous session's inventory.
 */
object InventoryPanelBridge {
    @Volatile
    private var viewerState: ViewerState? = null

    @Volatile
    private var circuit: Circuit? = null

    fun attach(state: ViewerState) {
        viewerState = state
    }

    /** The live circuit, for the UDP inventory fallback. */
    fun attachCircuit(active: Circuit?) {
        circuit = active
    }

    /**
     * One folder view for the panel. Blocking (network);
     * call off the main thread. Never throws: every failure
     * is the plain error map the panel shows with Retry.
     */
    fun fetchPanelMap(
        handle: String?,
        forceRefresh: Boolean,
    ): Map<String, Any?> {
        val state = viewerState
            ?: return InventoryStore.errorPanelMap(
                Inventory.NOT_LOGGED_IN_MESSAGE,
            )
        val session = state.session
            ?: return InventoryStore.errorPanelMap(
                Inventory.NOT_LOGGED_IN_MESSAGE,
            )
        if (!state.inventory.hasRoot) {
            return InventoryStore.errorPanelMap(
                Inventory.NO_ROOT_MESSAGE,
            )
        }
        val folderId = state.inventory.folderIdForHandle(handle)
            ?: return InventoryStore.errorPanelMap(
                Inventory.BAD_FOLDER_MESSAGE,
            )
        val stamp = state.generation
        val result = try {
            GridClient.fetchInventoryFolder(
                session,
                state.inventory,
                folderId,
                forceRefresh,
            )
        } catch (_: Exception) {
            GridClient.InventoryFetch.Failed(
                Inventory.FETCH_FAILED_MESSAGE,
            )
        }
        // Logout (or a fresh login) while fetching: the
        // answer belongs to a session that is gone.
        if (state.generation != stamp || state.session !== session) {
            return InventoryStore.errorPanelMap(
                Inventory.NOT_LOGGED_IN_MESSAGE,
            )
        }
        if (result is GridClient.InventoryFetch.Ok) {
            return state.inventory.contentsToPanelMap(result.contents)
        }
        val stageMessage =
            (result as GridClient.InventoryFetch.Failed).message

        // Fallback 1 (0.5.1): the older UDP inventory route
        // OpenSim still answers. It needs no capability
        // URL, so it also covers a capability host the
        // network security config blocks.
        val udpContents = try {
            circuit?.fetchInventoryFolderUdp(folderId)
        } catch (_: Exception) {
            null
        }
        if (state.generation != stamp || state.session !== session) {
            return InventoryStore.errorPanelMap(
                Inventory.NOT_LOGGED_IN_MESSAGE,
            )
        }
        if (udpContents != null) {
            state.inventory.put(udpContents)
            return state.inventory.contentsToPanelMap(udpContents)
        }

        // Fallback 2: folder names from the login skeleton,
        // plainly labelled with the stage that failed.
        // Real names, no invented items or counts.
        val skeleton = state.inventory.skeletonContents(
            folderId,
            stageMessage,
        )
        if (skeleton != null) {
            return state.inventory.contentsToPanelMap(skeleton)
        }
        return InventoryStore.errorPanelMap(stageMessage)
    }
}
