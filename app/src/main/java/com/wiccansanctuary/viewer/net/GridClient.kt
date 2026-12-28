package com.wiccansanctuary.viewer.net

import com.wiccansanctuary.viewer.core.Caps
import com.wiccansanctuary.viewer.core.Inventory
import com.wiccansanctuary.viewer.core.InventoryContents
import com.wiccansanctuary.viewer.core.InventoryStore
import com.wiccansanctuary.viewer.core.Lludp
import com.wiccansanctuary.viewer.core.Login
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * HTTP side of the grid connection: XML-RPC login and CAPS name
 * lookups. The login address lives here, in internal code only;
 * it never appears in any user-visible string, and error
 * messages never contain it. Cleartext http is permitted by the
 * network security config for this grid host only; everything
 * else stays https-only, and https certificates are always
 * verified by the platform.
 *
 * Nothing here throws: every failure becomes a plain in-app
 * message naming the layer (network error vs unexpected
 * response), so a bad connection or a strange grid reply can
 * never crash the app (the 0.2.0 login crash defence).
 */
object GridClient {
    // Internal only. Never shown on screen.
    private const val LOGIN_URI = "http://world.elysiumisles.com:8002/"

    private const val TIMEOUT_MS = 30_000
    private const val CAPS_TIMEOUT_MS = 10_000
    // A first inventory fetch can make the sim ask its
    // inventory service cold; 20s (0.5.0) may have been
    // part of the live failure, so reads get 45s while
    // connects stay bounded separately.
    private const val INVENTORY_TIMEOUT_MS = 45_000
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024

    // One inventory folder can hold thousands of items, so
    // its reply gets a larger but still bounded cap; the
    // panel itself shows at most Inventory.MAX_SHOWN_ENTRIES
    // rows and says so plainly when a folder is bigger.
    private const val MAX_INVENTORY_RESPONSE_BYTES = 16 * 1024 * 1024

    // Capability routes in fallback order (0.5.1).
    // FetchInventoryDescendents2 is the current route;
    // WebFetchInventoryDescendents is the older name
    // OpenSim's module also registers. Whichever last
    // worked is tried first for later folders.
    private val INVENTORY_CAP_NAMES = listOf(
        "FetchInventoryDescendents2",
        "WebFetchInventoryDescendents",
    )

    /**
     * Blocking login call; run it off the main thread. The
     * password is used to build the request and never stored
     * or logged. Never throws.
     */
    fun login(first: String, last: String, password: String): Login.Result =
        loginAttempt(first, last, password) { body ->
            post(LOGIN_URI, body, "text/xml", TIMEOUT_MS)
        }

    /**
     * The confirm-tap login attempt with the HTTP poster
     * injected, so tests can prove every failure kind becomes
     * a plain message. Request construction, MD5, posting and
     * parsing are all contained: nothing here throws, on any
     * thread. (0.2.0 crashed right after the http warning was
     * confirmed, before any logged-in message, so this whole
     * immediate path is treated as suspect and contained.)
     */
    internal fun loginAttempt(
        first: String,
        last: String,
        password: String,
        poster: (ByteArray) -> ByteArray?,
    ): Login.Result {
        val data = try {
            poster(Login.loginRequestBody(first, last, password))
        } catch (_: IOException) {
            return Login.Result.Failure(
                "Login failed: network error. " +
                    "Check your connection and try again.",
            )
        } catch (_: Exception) {
            return Login.Result.Failure(
                "Login failed: unexpected error. Try again.",
            )
        } ?: return Login.Result.Failure(
            "Login failed: unexpected response from the grid. Try again.",
        )
        return try {
            Login.parseLoginResponse(data, first, last)
        } catch (_: Exception) {
            Login.Result.Failure(
                "Login failed: unexpected response from the grid. Try again.",
            )
        }
    }

    /**
     * Resolve friend names through CAPS GetDisplayNames when the
     * seed capability offers it. Any failure returns an empty
     * map silently; UDP name requests are the fallback.
     * Never throws.
     */
    fun resolveNamesViaCaps(seedCapability: String, uuids: List<String>): Map<String, String> {
        if (seedCapability.isEmpty() || uuids.isEmpty()) return emptyMap()
        return try {
            val seedReply = post(
                seedCapability,
                Caps.seedRequestBody(listOf("GetDisplayNames")),
                "application/llsd+xml",
                CAPS_TIMEOUT_MS,
            ) ?: return emptyMap()
            val capUrl = Caps.parseCapMap(seedReply)["GetDisplayNames"]
                ?: return emptyMap()
            val namesReply = post(
                capUrl,
                Caps.displayNamesRequestBody(uuids),
                "application/llsd+xml",
                CAPS_TIMEOUT_MS,
            ) ?: return emptyMap()
            Caps.parseDisplayNames(namesReply)
        } catch (_: Exception) {
            emptyMap()
        }
    }

    /**
     * Search people by name through the AvatarPickerSearch
     * capability: POST the seed capability for its URL, then
     * GET that URL with the name query. Returns the matching
     * people (an empty list means the grid answered and
     * nobody matched), or null when the capability is not
     * offered or anything fails, so the caller can fall back
     * to the UDP avatar picker. Blocking; run off the main
     * thread. Never throws, and no capability URL (a network
     * address) ever reaches a user-visible string.
     */
    fun searchAvatarsViaCaps(
        seedCapability: String,
        query: String,
    ): List<Lludp.PickerResult>? = searchAvatarsViaCaps(
        seedCapability,
        query,
        poster = { url, body ->
            post(url, body, "application/llsd+xml", CAPS_TIMEOUT_MS)
        },
        getter = { url -> get(url, CAPS_TIMEOUT_MS) },
    )

    /** Injected-transport half, so tests can prove the flow. */
    internal fun searchAvatarsViaCaps(
        seedCapability: String,
        query: String,
        poster: (String, ByteArray) -> ByteArray?,
        getter: (String) -> ByteArray?,
    ): List<Lludp.PickerResult>? {
        if (seedCapability.isEmpty() || query.isBlank()) return null
        return try {
            val seedReply = poster(
                seedCapability,
                Caps.seedRequestBody(listOf("AvatarPickerSearch")),
            ) ?: return null
            val capUrl = Caps.parseCapMap(seedReply)["AvatarPickerSearch"]
                ?: return null
            val reply = getter(
                Caps.avatarPickerSearchUrl(capUrl, query),
            ) ?: return null
            Caps.parseAvatarPickerSearch(reply)
        } catch (_: Exception) {
            null
        }
    }

    /** Outcome of one inventory folder fetch. */
    sealed class InventoryFetch {
        class Ok(val contents: InventoryContents) : InventoryFetch()
        class Failed(val message: String) : InventoryFetch()
    }

    /**
     * One bounded HTTP outcome, kept distinct so the
     * inventory fetch can name its failing stage in plain
     * words instead of one generic message (the 0.5.0
     * live failure hid seed vs fetch vs size vs parse).
     */
    internal sealed class HttpOutcome {
        class Ok(val data: ByteArray) : HttpOutcome()
        class HttpError(val code: Int) : HttpOutcome()
        object TooLarge : HttpOutcome()
        object Network : HttpOutcome()
    }

    /**
     * Fetch one inventory folder's contents, read-only.
     * Route order (0.5.1): cached contents, then the
     * FetchInventoryDescendents2 capability, then the
     * older WebFetchInventoryDescendents capability name
     * OpenSim also registers, each with a folders-only
     * retry when the full answer is too large to read.
     * The bridge adds the UDP route and the skeleton-only
     * degraded view after this. Every failure is a plain
     * stage-specific message with no address or ID in it;
     * nothing throws. Blocking; run off the main thread.
     */
    fun fetchInventoryFolder(
        session: Login.Session,
        store: InventoryStore,
        folderId: String,
        forceRefresh: Boolean,
    ): InventoryFetch = fetchInventoryFolder(
        session,
        store,
        folderId,
        forceRefresh,
        poster = { url, body, maxBytes, timeoutMs ->
            requestOutcome(
                "POST",
                url,
                body,
                "application/llsd+xml",
                timeoutMs,
                maxBytes,
            )
        },
    )

    /** Injected-transport half, so tests can prove the flow. */
    internal fun fetchInventoryFolder(
        session: Login.Session,
        store: InventoryStore,
        folderId: String,
        forceRefresh: Boolean,
        poster: (String, ByteArray, Int, Int) -> HttpOutcome,
    ): InventoryFetch {
        if (!forceRefresh) {
            store.cached(folderId)?.let { return InventoryFetch.Ok(it) }
        }
        return try {
            fetchInventoryFolderChecked(
                session,
                store,
                folderId,
                poster,
            )
        } catch (_: Exception) {
            InventoryFetch.Failed(Inventory.FETCH_FAILED_MESSAGE)
        }
    }

    private fun fetchInventoryFolderChecked(
        session: Login.Session,
        store: InventoryStore,
        folderId: String,
        poster: (String, ByteArray, Int, Int) -> HttpOutcome,
    ): InventoryFetch {
        // Most specific failure seen, for the final wording.
        var failure: String? = null
        fun note(message: String, replace: Boolean = false) {
            if (failure == null || replace) failure = message
        }

        val capNames = INVENTORY_CAP_NAMES.sortedByDescending {
            it == store.preferredCapName()
        }
        var seedAnswered = store.hasAnyCapUrl()
        for (capName in capNames) {
            var capUrl = store.capUrl(capName)
            if (capUrl.isEmpty()) {
                if (session.seedCapability.isEmpty()) {
                    note(Inventory.NO_CAP_MESSAGE)
                    continue
                }
                when (val seed = poster(
                    session.seedCapability,
                    Caps.seedRequestBody(listOf(capName)),
                    MAX_RESPONSE_BYTES,
                    CAPS_TIMEOUT_MS,
                )) {
                    is HttpOutcome.Ok -> {
                        seedAnswered = true
                        capUrl = Caps.parseCapMap(seed.data)[capName]
                            ?: ""
                        if (capUrl.isEmpty()) {
                            // Grid answered the seed but does
                            // not offer this capability name.
                            note(Inventory.NO_CAP_MESSAGE)
                            continue
                        }
                        store.setCapUrl(capName, capUrl)
                    }
                    is HttpOutcome.HttpError -> {
                        seedAnswered = true
                        note(Inventory.FETCH_REFUSED_MESSAGE)
                        continue
                    }
                    HttpOutcome.TooLarge -> {
                        seedAnswered = true
                        note(Inventory.UNREADABLE_MESSAGE)
                        continue
                    }
                    HttpOutcome.Network -> {
                        // Seed host unreachable (or its
                        // cleartext blocked): the other cap
                        // name asks the same seed, so stop
                        // here and let UDP/skeleton follow.
                        note(
                            Inventory.SEED_NO_ANSWER_MESSAGE,
                            replace = true,
                        )
                        break
                    }
                }
            }

            // Full fetch, then folders-only if too large.
            for (fetchItems in listOf(true, false)) {
                val outcome = poster(
                    capUrl,
                    Inventory.fetchRequestBody(
                        folderId,
                        session.agentId,
                        fetchItems = fetchItems,
                    ),
                    MAX_INVENTORY_RESPONSE_BYTES,
                    INVENTORY_TIMEOUT_MS,
                )
                when (outcome) {
                    is HttpOutcome.Ok -> {
                        val contents = Inventory.parseFetchResponse(
                            outcome.data,
                            folderId,
                            itemsKnown = fetchItems,
                        )
                        if (contents != null) {
                            store.setPreferredCap(capName)
                            store.put(contents)
                            return InventoryFetch.Ok(contents)
                        }
                        // Answered, but not in a shape we can
                        // read (or not this folder). The
                        // other capability route may differ.
                        note(
                            Inventory.UNREADABLE_MESSAGE,
                            replace = true,
                        )
                        break
                    }
                    HttpOutcome.TooLarge -> {
                        note(
                            Inventory.TOO_LARGE_MESSAGE,
                            replace = true,
                        )
                        // Loop retries folders-only; after
                        // that, the other capability route.
                        continue
                    }
                    is HttpOutcome.HttpError -> {
                        note(
                            Inventory.FETCH_REFUSED_MESSAGE,
                            replace = true,
                        )
                        break
                    }
                    HttpOutcome.Network -> {
                        // Cap host unreachable, timed out, or
                        // cleartext to that host blocked by
                        // the network security config (an
                        // external inventory handler on a
                        // different host would fail exactly
                        // like this while AvatarPickerSearch
                        // on the sim host works). The other
                        // cap name may live on the sim host,
                        // so still try it.
                        note(
                            Inventory.FETCH_NO_ANSWER_MESSAGE,
                            replace = true,
                        )
                        break
                    }
                }
            }
        }
        if (!seedAnswered && failure == null) {
            failure = Inventory.SEED_NO_ANSWER_MESSAGE
        }
        return InventoryFetch.Failed(
            failure ?: Inventory.FETCH_FAILED_MESSAGE,
        )
    }

    private fun get(urlText: String, timeoutMs: Int): ByteArray? =
        request("GET", urlText, null, null, timeoutMs)

    private fun post(
        urlText: String,
        body: ByteArray,
        contentType: String,
        timeoutMs: Int,
    ): ByteArray? = request("POST", urlText, body, contentType, timeoutMs)

    /**
     * One bounded HTTP request. Only http/https; https
     * certificates are always verified by the platform (no
     * custom trust manager, ever). Cleartext stays limited
     * to the grid host by the network security config.
     * Redirects are followed manually (bounded) keeping
     * the POST body, because HttpURLConnection will not
     * re-POST on its own and a capability URL that
     * redirects (for example an external inventory
     * handler) would otherwise read as a plain failure.
     */
    private fun requestOutcome(
        method: String,
        urlText: String,
        body: ByteArray?,
        contentType: String?,
        timeoutMs: Int,
        maxResponseBytes: Int = MAX_RESPONSE_BYTES,
    ): HttpOutcome {
        var currentMethod = method
        var currentBody = body
        var currentUrl = urlText
        repeat(4) {
            val url = try {
                URL(currentUrl)
            } catch (_: IOException) {
                return HttpOutcome.Network
            }
            if (url.protocol != "http" && url.protocol != "https") {
                return HttpOutcome.Network
            }
            val connection = url.openConnection() as? HttpURLConnection
                ?: return HttpOutcome.Network
            try {
                connection.requestMethod = currentMethod
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = timeoutMs
                connection.instanceFollowRedirects = false
                if (currentBody != null) {
                    connection.doOutput = true
                    if (contentType != null) {
                        connection.setRequestProperty(
                            "Content-Type",
                            contentType,
                        )
                    }
                    connection.outputStream.use { it.write(currentBody) }
                }
                val code = connection.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location")
                        ?: return HttpOutcome.HttpError(code)
                    currentUrl = try {
                        URL(url, location).toString()
                    } catch (_: IOException) {
                        return HttpOutcome.HttpError(code)
                    }
                    if (code == 303) {
                        currentMethod = "GET"
                        currentBody = null
                    }
                    return@repeat
                }
                if (code !in 200..299) return HttpOutcome.HttpError(code)
                return connection.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    val out = java.io.ByteArrayOutputStream()
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (out.size() + read > maxResponseBytes) {
                            return HttpOutcome.TooLarge
                        }
                        out.write(buffer, 0, read)
                    }
                    HttpOutcome.Ok(out.toByteArray())
                }
            } catch (_: IOException) {
                // Includes timeouts and cleartext-blocked
                // hosts: a network-stage failure either way.
                return HttpOutcome.Network
            } finally {
                connection.disconnect()
            }
        }
        return HttpOutcome.HttpError(310)
    }

    private fun request(
        method: String,
        urlText: String,
        body: ByteArray?,
        contentType: String?,
        timeoutMs: Int,
        maxResponseBytes: Int = MAX_RESPONSE_BYTES,
    ): ByteArray? = when (
        val outcome = requestOutcome(
            method,
            urlText,
            body,
            contentType,
            timeoutMs,
            maxResponseBytes,
        )
    ) {
        is HttpOutcome.Ok -> outcome.data
        else -> null
    }
}
