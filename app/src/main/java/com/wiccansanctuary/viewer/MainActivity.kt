package com.wiccansanctuary.viewer

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.wiccansanctuary.viewer.core.AvatarSearch
import com.wiccansanctuary.viewer.core.AvatarSearchState
import com.wiccansanctuary.viewer.core.Emoji
import com.wiccansanctuary.viewer.core.Lludp
import com.wiccansanctuary.viewer.core.Login
import com.wiccansanctuary.viewer.core.ModuleStatus
import com.wiccansanctuary.viewer.core.NativeCore
import com.wiccansanctuary.viewer.core.PanelProfile
import com.wiccansanctuary.viewer.core.PanelWebPolicy
import com.wiccansanctuary.viewer.core.stripGridAddress
import com.wiccansanctuary.viewer.core.ViewerState
import com.wiccansanctuary.viewer.net.Circuit
import com.wiccansanctuary.viewer.net.GridClient
import java.util.concurrent.Executors
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFB39DDB),
                    background = Color(0xFF14101E),
                    surface = Color(0xFF1E1830),
                ),
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SanctuaryApp()
                }
            }
        }
    }
}

private enum class Tab(val label: String, val glyph: String) {
    LOGIN("Login", "L"),
    CHAT("Chat", "C"),
    FRIENDS("Friends", "F"),
    PANELS("Panels", "P"),
    WORLD("World", "W"),
    STATUS("Status", "S"),
}

@Composable
private fun SanctuaryApp() {
    var tab by remember { mutableStateOf(Tab.LOGIN) }
    val state = remember {
        ViewerState().also { InventoryPanelBridge.attach(it) }
    }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    var circuit by remember { mutableStateOf<Circuit?>(null) }
    // Bumped whenever session/chat/friends data changes, so the
    // plain lists below re-render with every row.
    var tick by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showHttpWarning by remember { mutableStateOf(false) }
    var selectedFriendUuid by remember { mutableStateOf<String?>(null) }
    // Stage 3: React profile & help panel open inside the
    // Panels tab. Closed on logout so no profile stays up.
    var reactPanelOpen by remember { mutableStateOf(false) }

    // Add-a-friend search state lives here, not in the Friends
    // tab, so results survive tab switches and the circuit
    // callback can deliver the reply. Names only on screen.
    val avatarSearchState = remember { AvatarSearchState() }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember {
        mutableStateOf<List<Lludp.PickerResult>>(emptyList())
    }
    var selectedResultUuid by remember { mutableStateOf<String?>(null) }
    var searchMessage by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }

    fun clearAvatarSearch() {
        avatarSearchState.clear()
        searchQuery = ""
        searchResults = emptyList()
        selectedResultUuid = null
        searchMessage = ""
        searching = false
    }

    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    // Secure text field state: starts empty, never stored,
    // cleared after a successful login and on logout.
    val passwordState = rememberTextFieldState()
    var showPassword by remember { mutableStateOf(false) }

    fun refresh() {
        tick++
    }

    fun showTopMessage(text: String) {
        message = text
    }

    // Every hop back to the main thread is contained: a bad
    // packet or callback must never crash the app.
    fun postToMain(block: () -> Unit) {
        mainHandler.post {
            try {
                block()
            } catch (_: Exception) {
                // Dropped safely; the app stays open.
            }
        }
    }

    fun resolveFriendNames() {
        val activeCircuit = circuit ?: return
        val session = state.session ?: return
        val unresolved = state.friends.unresolvedUuids()
        if (unresolved.isEmpty()) return
        // Queued onto the circuit send thread; safe here.
        activeCircuit.requestNames(unresolved)
        executor.execute {
            try {
                val names = GridClient.resolveNamesViaCaps(
                    session.seedCapability,
                    unresolved,
                )
                if (names.isNotEmpty()) {
                    postToMain {
                        if (state.friends.applyNames(names)) refresh()
                    }
                }
            } catch (_: Exception) {
                // Name lookup failure is silent; UDP fallback
                // and Loading… placeholders cover it.
            }
        }
    }

    fun startCircuit(session: Login.Session) {
        val newCircuit = Circuit(
            session,
            object : Circuit.Listener {
                override fun onChat(message: Lludp.ChatMessage) {
                    postToMain {
                        state.addChatLine(
                            "${stripGridAddress(message.fromName)}: ${message.text}",
                        )
                        refresh()
                    }
                }

                override fun onIm(message: Lludp.InstantMessage) {
                    postToMain {
                        val dialogMessage = state.friends.handleDialog(
                            message.dialog,
                            message.fromId.lowercase(),
                            message.fromName,
                        )
                        when {
                            dialogMessage != null -> {
                                // Friendship offer/accept/decline:
                                // surface it at the top of every
                                // tab as well as in Private
                                // messages, so it cannot be missed.
                                // Accept/Decline work on the
                                // Friends tab.
                                state.addImLine(dialogMessage)
                                showTopMessage(dialogMessage)
                            }
                            message.dialog == Lludp.DIALOG_IM ->
                                state.addImLine(
                                    "${stripGridAddress(message.fromName)}: " +
                                        message.text,
                                )
                            else -> Unit // typing notices etc: ignore
                        }
                        refresh()
                    }
                }

                override fun onAvatarPickerReply(
                    queryId: String,
                    results: List<Lludp.PickerResult>,
                ) {
                    postToMain {
                        // Stale replies (earlier search, or after
                        // logout) are ignored.
                        if (avatarSearchState.onReply(queryId)) {
                            searching = false
                            searchResults = results
                            selectedResultUuid = null
                            searchMessage =
                                AvatarSearch.resultsHeader(results.size)
                        }
                        refresh()
                    }
                }

                override fun onNames(names: List<Pair<String, String>>) {
                    postToMain {
                        if (state.friends.applyNames(names.toMap())) refresh()
                    }
                }

                override fun onPresence(uuid: String, online: Boolean) {
                    postToMain {
                        if (state.friends.setPresence(uuid.lowercase(), online)) {
                            refresh()
                        }
                    }
                }

                override fun onStatus(text: String) {
                    postToMain {
                        message = text
                        refresh()
                    }
                }
            },
        )
        circuit = newCircuit
        InventoryPanelBridge.attachCircuit(newCircuit)
        executor.execute {
            try {
                newCircuit.connect()
                postToMain { resolveFriendNames() }
            } catch (_: Exception) {
                postToMain {
                    message = "Logged in, but the circuit could not connect. " +
                        "Chat and friends may not work."
                    refresh()
                }
            }
        }
    }

    fun doLogin() {
        // Confirm-tap path: NO network, native or parsing work
        // on the main thread here — only queue the attempt.
        // (0.2.0 crashed right after the http warning confirm.)
        val first = firstName.trim()
        val last = lastName.trim()
        val secret = passwordState.text.toString()
        val stamp = state.beginLogin()
        busy = true
        message = "Logging in…"
        executor.execute {
            val result = try {
                GridClient.login(first, last, secret)
            } catch (_: Exception) {
                Login.Result.Failure(
                    "Login failed: unexpected error. Try again.",
                )
            }
            postToMain {
                busy = false
                when (result) {
                    is Login.Result.Failure -> {
                        // Password left in place for retry; it is
                        // never stored or logged.
                        message = result.message
                    }
                    is Login.Result.Success -> {
                        if (state.completeLogin(stamp, result.session)) {
                            passwordState.clearText()
                            showPassword = false
                            selectedFriendUuid = null
                            clearAvatarSearch()
                            message = "Logged in as ${result.session.avatarName}."
                            try {
                                startCircuit(result.session)
                            } catch (_: Exception) {
                                message = "Logged in, but the circuit could not " +
                                    "connect: network error. " +
                                    "Chat and friends may not work."
                            }
                        } else {
                            message = "Login cancelled."
                        }
                    }
                }
                refresh()
            }
        }
    }

    fun doLogout() {
        val wasLoggedIn = state.loggedIn || circuit != null
        try {
            circuit?.close()
        } catch (_: Exception) {
            // Logout must always finish clearing state.
        }
        circuit = null
        InventoryPanelBridge.attachCircuit(null)
        state.logout()
        passwordState.clearText()
        showPassword = false
        selectedFriendUuid = null
        clearAvatarSearch()
        reactPanelOpen = false
        busy = false
        message = if (wasLoggedIn) {
            ViewerState.LOGGED_OUT_MESSAGE
        } else {
            "Not logged in."
        }
        tab = Tab.LOGIN
        refresh()
    }

    /** UDP AvatarPickerRequest fallback (queued send thread). */
    fun startUdpAvatarSearch(token: String, query: String) {
        val queryId = try {
            circuit?.searchAvatars(query)
        } catch (_: Exception) {
            null
        }
        if (queryId == null) {
            if (avatarSearchState.onTimeout(token)) {
                searching = false
                searchMessage = AvatarSearch.NO_ANSWER_MESSAGE
            }
            return
        }
        avatarSearchState.begin(queryId)
        mainHandler.postDelayed(
            {
                try {
                    if (avatarSearchState.onTimeout(queryId)) {
                        searching = false
                        searchMessage = AvatarSearch.NO_ANSWER_MESSAGE
                        refresh()
                    }
                } catch (_: Exception) {
                    // Timeout handling must never crash the app.
                }
            },
            AvatarSearch.TIMEOUT_MS,
        )
    }

    fun doAvatarSearch() {
        val problem = AvatarSearch.searchProblem(searchQuery, state.loggedIn)
        if (problem != null) {
            searchMessage = problem
            refresh()
            return
        }
        val session = state.session
        if (session == null) {
            searchMessage = "Log in first"
            refresh()
            return
        }
        val query = searchQuery.trim()
        // One token guards the whole search: a late answer
        // (earlier search, or after logout cleared the state)
        // is ignored. Searching sends no friend request.
        val token = java.util.UUID.randomUUID().toString()
        avatarSearchState.begin(token)
        searching = true
        searchResults = emptyList()
        selectedResultUuid = null
        searchMessage = AvatarSearch.SEARCHING_MESSAGE
        refresh()
        // Route the grid actually answers with a definite
        // result (including "nobody matched"): the
        // AvatarPickerSearch capability, off the main thread.
        // The UDP avatar picker is the fallback when the
        // capability is not offered; on OpenSim its silence
        // cannot tell no-match from no-answer, which is what
        // the user hit in 0.2.3.
        executor.execute {
            val capsResults = try {
                GridClient.searchAvatarsViaCaps(
                    session.seedCapability,
                    query,
                )
            } catch (_: Exception) {
                null
            }
            postToMain {
                if (capsResults != null) {
                    if (avatarSearchState.onReply(token)) {
                        searching = false
                        searchResults = capsResults
                        selectedResultUuid = null
                        searchMessage = AvatarSearch.resultsHeader(
                            capsResults.size,
                        )
                    }
                } else if (avatarSearchState.isPending(token)) {
                    startUdpAvatarSearch(token, query)
                }
                refresh()
            }
        }
    }

    fun doSendFriendRequest(marked: AvatarSearch.MarkedResult) {
        val reason = marked.cannotAddReason()
        when {
            !state.loggedIn -> message = "Log in first"
            reason != null -> message = reason
            circuit == null -> message = "Log in first"
            circuit?.sendFriendRequest(marked.uuid) == true -> {
                state.friends.addPendingOutgoing(marked.uuid, marked.name)
                message = "Friend request sent to ${marked.shownName}. " +
                    "They still have to accept it."
                searchMessage = message
            }
            else -> message = "Circuit is not connected yet. " +
                "Wait a moment and try again."
        }
        refresh()
    }

    if (showHttpWarning) {
        AlertDialog(
            onDismissRequest = { showHttpWarning = false },
            title = { Text("Http login warning") },
            text = { Text(ModuleStatus.HTTP_LOGIN_WARNING) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showHttpWarning = false
                        doLogin()
                    },
                ) { Text("Log in anyway") }
            },
            dismissButton = {
                TextButton(onClick = { showHttpWarning = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    BackHandler(enabled = reactPanelOpen && tab == Tab.PANELS) {
        reactPanelOpen = false
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        icon = { Text(entry.glyph) },
                        label = { Text(entry.label, maxLines = 1, softWrap = false) },
                    )
                }
            }
        },
    ) { padding ->
        val panelFullScreen = tab == Tab.PANELS && reactPanelOpen
        val scrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
                .then(
                    if (panelFullScreen) {
                        Modifier
                    } else {
                        Modifier.verticalScroll(scrollState)
                    },
                ),
        ) {
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    ModuleStatus.TITLE,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                // Always-visible Logout, on every tab. One line,
                // never squeezed into a vertical pill: the title
                // takes the flexible width, the button its own.
                OutlinedButton(onClick = { doLogout() }) {
                    Text("Logout", maxLines = 1, softWrap = false)
                }
            }
            Text(
                if (state.loggedIn) {
                    "OpenSimulator viewer — Stage 3 · ${state.avatarName}"
                } else {
                    "OpenSimulator viewer — Stage 3"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (message.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(message, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(16.dp))
            // Reading tick subscribes this column to data changes.
            val currentTick = tick
            if (currentTick < 0) Text("")
            when (tab) {
                Tab.LOGIN -> LoginTab(
                    firstName = firstName,
                    onFirstName = { firstName = it },
                    lastName = lastName,
                    onLastName = { lastName = it },
                    passwordState = passwordState,
                    showPassword = showPassword,
                    onShowPassword = { showPassword = it },
                    busy = busy,
                    loggedIn = state.loggedIn,
                    onLogin = {
                        val problem = ModuleStatus.loginProblem(
                            firstName,
                            lastName,
                            passwordState.text.toString(),
                        )
                        if (problem != null) {
                            message = problem
                        } else {
                            showHttpWarning = true
                        }
                    },
                )
                Tab.CHAT -> ChatTab(
                    state = state,
                    pageScrollState = scrollState,
                    circuit = circuit,
                    selectedFriendUuid = selectedFriendUuid,
                    onMessage = { message = it },
                    onChanged = { refresh() },
                )
                Tab.FRIENDS -> FriendsTab(
                    state = state,
                    circuit = circuit,
                    selectedFriendUuid = selectedFriendUuid,
                    onSelect = { selectedFriendUuid = it },
                    onMessage = { message = it },
                    onChanged = { refresh() },
                    onImSelected = { tab = Tab.CHAT },
                    searchQuery = searchQuery,
                    onSearchQuery = { searchQuery = it },
                    searchResults = searchResults,
                    selectedResultUuid = selectedResultUuid,
                    onSelectResult = { selectedResultUuid = it },
                    searchMessage = searchMessage,
                    searching = searching,
                    onSearch = { doAvatarSearch() },
                    onSendFriendRequest = { doSendFriendRequest(it) },
                )
                Tab.PANELS -> PanelsTab(
                    profile = PanelProfile.fromViewer(state),
                    reactPanelOpen = reactPanelOpen,
                    onOpenReactPanel = { reactPanelOpen = true },
                    onCloseReactPanel = { reactPanelOpen = false },
                    onPanelMessage = { message = it },
                    modifier = if (panelFullScreen) {
                        Modifier.weight(1f)
                    } else {
                        Modifier
                    },
                )
                Tab.WORLD -> PlaceholderTab(
                    title = "World",
                    body = "Placeholder. The 3D world (C# + Unity, with " +
                        "C/C++ + GLSL effects) arrives in a later stage. " +
                        "Login, chat, friends and panels are live now.",
                )
                Tab.STATUS -> StatusTab()
            }
            Spacer(Modifier.height(if (panelFullScreen) 8.dp else 24.dp))
        }
    }
}

@Composable
private fun LoginTab(
    firstName: String,
    onFirstName: (String) -> Unit,
    lastName: String,
    onLastName: (String) -> Unit,
    passwordState: TextFieldState,
    showPassword: Boolean,
    onShowPassword: (Boolean) -> Unit,
    busy: Boolean,
    loggedIn: Boolean,
    onLogin: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Grid: ${ModuleStatus.GRID_NAME}", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = firstName,
            onValueChange = onFirstName,
            label = { Text("First name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = lastName,
            onValueChange = onLastName,
            label = { Text("Last name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        // Secure field: hidden unless Show password is
        // ticked (it starts unticked). Compose 2026
        // deprecates the old VisualTransformation flavour.
        OutlinedSecureTextField(
            state = passwordState,
            label = { Text("Password") },
            textObfuscationMode = if (showPassword) {
                TextObfuscationMode.Visible
            } else {
                TextObfuscationMode.Hidden
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = showPassword, onCheckedChange = onShowPassword)
            Text("Show password")
        }
        Button(
            onClick = onLogin,
            enabled = !busy && !loggedIn,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (busy) "Logging in…" else "Log in")
        }
        Text(
            "Your password is never stored by this app. " +
                "Untick Show password before taking any screenshot.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ChatTab(
    state: ViewerState,
    pageScrollState: ScrollState,
    circuit: Circuit?,
    selectedFriendUuid: String?,
    onMessage: (String) -> Unit,
    onChanged: () -> Unit,
) {
    var sayText by remember { mutableStateOf("") }
    var imText by remember { mutableStateOf("") }
    // When a new private line arrives while this tab is
    // open (sent or delivered), scroll the page to the
    // bottom so it is visible without hunting. Opening the
    // tab does not scroll: the inputs stay at the top.
    val imLineCount = state.imLines().size
    var lastImLineCount by remember { mutableIntStateOf(-1) }
    LaunchedEffect(imLineCount) {
        if (lastImLineCount >= 0 && imLineCount > lastImLineCount) {
            pageScrollState.animateScrollTo(pageScrollState.maxValue)
        }
        lastImLineCount = imLineCount
    }
    val selectedFriend = selectedFriendUuid?.let { state.friends.friend(it) }
    val imTargetName = selectedFriend?.shownName() ?: "Myself"

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Chat", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = sayText,
            onValueChange = { sayText = it },
            label = { Text("Say (local chat)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                val problem = state.sayProblem()
                when {
                    problem != null -> onMessage(problem)
                    sayText.isBlank() -> onMessage("Type something to say first.")
                    circuit == null -> onMessage("Log in first")
                    else -> {
                        val converted = Emoji.convert(sayText.trim())
                        if (circuit.sendChat(converted)) {
                            // Honest local record that it was sent;
                            // the grid's own echo appears separately
                            // as "Name: text" when it comes back.
                            state.addChatLine("You (sent): $converted")
                            sayText = ""
                        } else {
                            onMessage(
                                "Circuit is not connected yet. " +
                                    "Wait a moment and try again.",
                            )
                        }
                    }
                }
                onChanged()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Say") }

        // Each log sits directly under its own input and
        // shows only the newest lines (0.4.1): Private
        // messages used to sit under the whole Local chat
        // list, so the delivered private line was below
        // the fold and looked missing on the Galaxy.
        HorizontalDivider()
        Text("Local chat", style = MaterialTheme.typography.titleMedium)
        if (state.visibleChatLines().isEmpty()) {
            Text("Nothing yet.", style = MaterialTheme.typography.bodyMedium)
        }
        state.visibleChatLines().forEach { line ->
            Text(line, style = MaterialTheme.typography.bodyMedium)
        }
        if (state.hiddenChatLineCount() > 0) {
            Text(
                "Showing the newest lines so the latest stay visible.",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        HorizontalDivider()
        Text(
            "Private message to: $imTargetName" +
                if (selectedFriend == null) {
                    " (select a friend on the Friends tab to message them)"
                } else {
                    ""
                },
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            value = imText,
            onValueChange = { imText = it },
            label = { Text("Private message") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                val problem = state.sayProblem()
                val session = state.session
                when {
                    problem != null -> onMessage(problem)
                    imText.isBlank() -> onMessage("Type a message first.")
                    circuit == null || session == null -> onMessage("Log in first")
                    else -> {
                        val converted = Emoji.convert(imText.trim())
                        val toId = selectedFriend?.uuid ?: session.agentId
                        if (circuit.sendIm(toId, converted)) {
                            state.addImLine("You → $imTargetName: $converted")
                            imText = ""
                        } else {
                            onMessage(
                                "Circuit is not connected yet. " +
                                    "Wait a moment and try again.",
                            )
                        }
                    }
                }
                onChanged()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Send private message") }

        HorizontalDivider()
        Text("Private messages", style = MaterialTheme.typography.titleMedium)
        if (state.visibleImLines().isEmpty()) {
            Text("Nothing yet.", style = MaterialTheme.typography.bodyMedium)
        }
        state.visibleImLines().forEach { line ->
            Text(line, style = MaterialTheme.typography.bodyMedium)
        }
        // Honest waiting wording: after 30 seconds it says
        // plainly the grid still has not delivered it back
        // and gives a next step (0.4.2). The tick below
        // re-renders once a second while waiting so the
        // wording can change without any new line arriving.
        var waitTick by remember { mutableIntStateOf(0) }
        val awaiting = state.awaitingSelfDelivery()
        LaunchedEffect(awaiting) {
            while (awaiting) {
                delay(1000)
                waitTick++
            }
        }
        val waitMessage = remember(awaiting, waitTick) {
            if (awaiting) {
                state.deliveryWaitMessage(
                    System.currentTimeMillis(),
                )
            } else {
                null
            }
        }
        if (waitMessage != null) {
            Text(
                waitMessage,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (state.hiddenImLineCount() > 0) {
            Text(
                "Showing the newest lines so the latest stay visible.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun FriendsTab(
    state: ViewerState,
    circuit: Circuit?,
    selectedFriendUuid: String?,
    onSelect: (String?) -> Unit,
    onMessage: (String) -> Unit,
    onChanged: () -> Unit,
    onImSelected: () -> Unit,
    searchQuery: String,
    onSearchQuery: (String) -> Unit,
    searchResults: List<Lludp.PickerResult>,
    selectedResultUuid: String?,
    onSelectResult: (String?) -> Unit,
    searchMessage: String,
    searching: Boolean,
    onSearch: () -> Unit,
    onSendFriendRequest: (AvatarSearch.MarkedResult) -> Unit,
) {
    var confirmRemove by remember { mutableStateOf(false) }
    var confirmSend by remember { mutableStateOf(false) }
    // One snapshot: rows and lines always agree in count.
    val snapshot = state.friends.snapshot()
    val sorted = snapshot.map { it.first }
    val selected = selectedFriendUuid?.let { state.friends.friend(it) }
    // Search results marked against yourself and your friends
    // every time this renders, so a friend added or accepted
    // since the search is marked correctly. Names only.
    val markedResults = AvatarSearch.markResults(
        searchResults,
        state.session?.agentId ?: "",
        state.friends,
    )
    val selectedResult = markedResults.firstOrNull {
        it.uuid == selectedResultUuid
    }

    if (confirmSend && selectedResult != null) {
        AlertDialog(
            onDismissRequest = { confirmSend = false },
            title = { Text("Send friend request?") },
            text = {
                Text(
                    "Send a friend request to " +
                        "${selectedResult.shownName}?",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmSend = false
                        onSendFriendRequest(selectedResult)
                    },
                ) { Text("Send request") }
            },
            dismissButton = {
                TextButton(onClick = { confirmSend = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (confirmRemove && selected != null) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove friend?") },
            text = { Text("Remove ${selected.shownName()} from your friends?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemove = false
                        circuit?.terminateFriendship(selected.uuid)
                        state.friends.remove(selected.uuid)
                        onSelect(null)
                        onMessage("Removed ${selected.shownName()}.")
                        onChanged()
                    },
                ) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text("Cancel") }
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Friends", style = MaterialTheme.typography.titleLarge)
        // Header count always matches the rows below it.
        Text(state.friends.headerText(), style = MaterialTheme.typography.bodyMedium)
        if (!state.loggedIn) {
            Text("Log in first", style = MaterialTheme.typography.bodyMedium)
        } else if (sorted.isEmpty()) {
            Text("No friends found.", style = MaterialTheme.typography.bodyMedium)
        }
        // Two rows of two: four buttons in one row squeezed
        // Remove into a blank vertical pill on the Galaxy.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    if (selected == null) {
                        onMessage("Tap a friend first.")
                    } else {
                        onImSelected()
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text("Message", maxLines = 1, softWrap = false) }
            OutlinedButton(
                onClick = {
                    when {
                        selected == null -> onMessage("Tap a friend first.")
                        !selected.pendingIncoming ->
                            onMessage("No offer waiting from ${selected.shownName()}.")
                        circuit == null -> onMessage("Log in first")
                        circuit.sendIm(
                            selected.uuid,
                            "",
                            Lludp.DIALOG_FRIEND_ACCEPT,
                        ) -> {
                            state.friends.clearPendingIncoming(selected.uuid)
                            onMessage("Accepted ${selected.shownName()}.")
                        }
                        else -> onMessage(
                            "Circuit is not connected yet. " +
                                "Wait a moment and try again.",
                        )
                    }
                    onChanged()
                },
                modifier = Modifier.weight(1f),
            ) { Text("Accept", maxLines = 1, softWrap = false) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    when {
                        selected == null -> onMessage("Tap a friend first.")
                        !selected.pendingIncoming ->
                            onMessage("No offer waiting from ${selected.shownName()}.")
                        circuit == null -> onMessage("Log in first")
                        circuit.sendIm(
                            selected.uuid,
                            "",
                            Lludp.DIALOG_FRIEND_DECLINE,
                        ) -> {
                            state.friends.remove(selected.uuid)
                            onSelect(null)
                            onMessage("Declined ${selected.shownName()}.")
                        }
                        else -> onMessage(
                            "Circuit is not connected yet. " +
                                "Wait a moment and try again.",
                        )
                    }
                    onChanged()
                },
                modifier = Modifier.weight(1f),
            ) { Text("Decline", maxLines = 1, softWrap = false) }
            OutlinedButton(
                onClick = {
                    if (selected == null) {
                        onMessage("Tap a friend first.")
                    } else {
                        confirmRemove = true
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text("Remove", maxLines = 1, softWrap = false) }
        }
        // Simple scrollable column of text lines: every friend
        // is one line, first row at the top, all rows reachable
        // by scrolling. Names only, never UUIDs.
        snapshot.forEach { (friend, line) ->
            val isSelected = friend.uuid == selectedFriendUuid
            Text(
                line,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (isSelected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                        } else {
                            Color.Transparent
                        },
                    )
                    .clickable { onSelect(friend.uuid) }
                    .padding(vertical = 6.dp, horizontal = 4.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        Text("Add a friend", style = MaterialTheme.typography.titleLarge)
        Text(
            AvatarSearch.STEPS,
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQuery,
            label = { Text("Name to search for") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = onSearch,
            enabled = !searching,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (searching) "Searching…" else "Search") }
        if (searchMessage.isNotEmpty()) {
            Text(searchMessage, style = MaterialTheme.typography.bodyMedium)
        }
        // Every result is one line in the same scrollable
        // column, so all of them are reachable by scrolling.
        // Names only, never UUIDs.
        markedResults.forEach { marked ->
            val isSelected = marked.uuid == selectedResultUuid
            Text(
                marked.displayLine(isSelected),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (isSelected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                        } else {
                            Color.Transparent
                        },
                    )
                    .clickable { onSelectResult(marked.uuid) }
                    .padding(vertical = 6.dp, horizontal = 4.dp),
            )
        }
        // Clearly disabled until a result is selected and
        // can be added; the reason is shown in plain words.
        val cannotAdd = selectedResult?.cannotAddReason()
        if (selectedResult == null && markedResults.isNotEmpty()) {
            Text(
                "Tap a name above to select them.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (cannotAdd != null) {
            Text(cannotAdd, style = MaterialTheme.typography.bodyMedium)
        }
        Button(
            onClick = {
                if (AvatarSearch.sendEnabled(selectedResult)) {
                    confirmSend = true
                }
                onChanged()
            },
            enabled = AvatarSearch.sendEnabled(selectedResult),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Send friend request") }
    }
}

@Composable
private fun PanelsTab(
    profile: PanelProfile,
    reactPanelOpen: Boolean,
    onOpenReactPanel: () -> Unit,
    onCloseReactPanel: () -> Unit,
    onPanelMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    if (reactPanelOpen) {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Profile & help (React)",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = onCloseReactPanel) {
                    Text("Close", maxLines = 1, softWrap = false)
                }
            }
            ReactPanelWebView(
                profile = profile,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        }
        return
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Panels", style = MaterialTheme.typography.titleLarge)
        Text(
            "Extra panels for your profile, help, inventory and settings.",
            style = MaterialTheme.typography.bodyMedium,
        )
        HorizontalDivider()
        Text(
            "Profile & help (React)",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            "Your profile and plain help, shown by the React panel " +
                "inside this app. Names and counts only.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(profile.summaryLine(), style = MaterialTheme.typography.bodyMedium)
        Button(
            onClick = onOpenReactPanel,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Open profile & help") }
        HorizontalDivider()
        Text(
            "Inventory & settings (Flutter)",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            ModuleStatus.FLUTTER_PANEL_WORDING,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(profile.summaryLine(), style = MaterialTheme.typography.bodyMedium)
        Button(
            onClick = {
                // Names and counts only cross into the Flutter
                // panel. A failure to open shows a plain
                // message here; the app stays open.
                try {
                    context.startActivity(
                        FlutterPanelActivity.intent(context, profile),
                    )
                } catch (_: Exception) {
                    onPanelMessage(FlutterPanelActivity.FAILURE_MESSAGE)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Open inventory & settings") }
    }
}

/**
 * The bundled React panel in a locked-down WebView: assets
 * only, no external network loads, no file or content access,
 * navigation restricted to the bundled page. JavaScript is
 * on only so our own bundled page can run; the profile state
 * is handed over as one escaped JSON object (PanelProfile).
 * A load failure shows a plain message; the app stays open.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ReactPanelWebView(
    profile: PanelProfile,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var loadError by remember { mutableStateOf<String?>(null) }
    var pageLoaded by remember { mutableStateOf(false) }
    val currentProfile = rememberUpdatedState(profile)
    val webView = remember(context) {
        try {
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                settings.mediaPlaybackRequiresUserGesture = true
                settings.mixedContentMode =
                    WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.safeBrowsingEnabled = true
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean =
                        !PanelWebPolicy.isAllowedNavigation(
                            request?.url?.toString(),
                        )

                    override fun onPageFinished(view: WebView?, url: String?) {
                        pageLoaded = true
                        try {
                            view?.evaluateJavascript(
                                currentProfile.value.bridgeScript(),
                                null,
                            )
                        } catch (_: Exception) {
                            // Panel still shows its logged-out
                            // default and the help text.
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        if (request?.isForMainFrame == true) {
                            loadError = "The profile & help panel could " +
                                "not load. Tap Close and try again."
                        }
                    }
                }
                loadUrl(PanelWebPolicy.PANEL_URL)
            }
        } catch (_: Exception) {
            null
        }
    }
    DisposableEffect(webView) {
        onDispose {
            try {
                webView?.stopLoading()
                webView?.destroy()
            } catch (_: Exception) {
                // Closing the panel must never crash the app.
            }
        }
    }
    // Keep the open panel current: login, presence changes
    // and logout all re-send the escaped profile state.
    LaunchedEffect(profile, pageLoaded) {
        if (pageLoaded) {
            try {
                webView?.evaluateJavascript(profile.bridgeScript(), null)
            } catch (_: Exception) {
                // Dropped safely; the app stays open.
            }
        }
    }
    Column(modifier = modifier) {
        val error = loadError
        if (webView == null) {
            Text(
                "The profile & help panel could not load. " +
                    "Tap Close and try again.",
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            if (error != null) {
                Text(error, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
            }
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun PlaceholderTab(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(body, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun StatusTab() {
    val context = LocalContext.current
    val shaderResults = remember {
        listOf("shaders/sanctuary_glow.vert", "shaders/sanctuary_glow.frag").map { path ->
            val source = runCatching {
                context.assets.open(path).bufferedReader().use { it.readText() }
            }.getOrDefault("")
            path to if (source.isEmpty()) "missing" else NativeCore.checkShader(source)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Status", style = MaterialTheme.typography.titleLarge)
        Text("Native core: ${NativeCore.version()}")
        shaderResults.forEach { (path, result) ->
            Text("Shader $path: $result")
        }
        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        ModuleStatus.modules.forEach { module ->
            Column {
                Text(
                    "${module.name} — ${module.stack}",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(module.job, style = MaterialTheme.typography.bodyMedium)
                Text(module.state, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
