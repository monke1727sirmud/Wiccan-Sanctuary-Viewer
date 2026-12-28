package com.wiccansanctuary.viewer.core

/** Module roster: one clear job per stack, no competing main UIs. */
data class ModuleInfo(
    val name: String,
    val stack: String,
    val job: String,
    val state: String,
)

object ModuleStatus {
    const val APP_NAME: String = "Wiccan Sanctuary"
    const val VERSION: String = "0.5.1"
    const val TITLE: String = "$APP_NAME $VERSION"
    const val GRID_NAME: String = "Elysium Isles"

    /**
     * Honest Flutter state for the Panels and Status tabs.
     * Updated only to match what was actually proven in the
     * build sandbox; never a button that pretends.
     */
    const val FLUTTER_PANEL_WORDING: String =
        "Live in this app: open it below. Your real " +
            "inventory is fetched from the grid, read-only " +
            "for now; its settings change this panel only."
    const val FLUTTER_MODULE_STATE: String =
        "Live in this app: open Panels, then Inventory & " +
            "settings (Flutter). Real inventory fetched " +
            "read-only; wearing and rezzing not yet"

    val modules: List<ModuleInfo> = listOf(
        ModuleInfo(
            name = "Android shell",
            stack = "Kotlin + Jetpack Compose",
            job = "Main app: Login, Chat, Friends, Panels, World and Status tabs",
            state = "Built into this app; grid login, chat, friends and panels are live in Stage 3",
        ),
        ModuleInfo(
            name = "Native core",
            stack = "C/C++ (JNI) + GLSL",
            job = "Native doorway, protocol zerocoding and custom shader effects",
            state = "Built into this app; zerocoding runs in the native core, " +
                "shader check runs on the Status tab",
        ),
        ModuleInfo(
            name = "3D world",
            stack = "C# + Unity",
            job = "3D world rendering (Unity as a library, later stage)",
            state = "Source and bridge contract included; not compiled yet",
        ),
        ModuleInfo(
            name = "Companion panels",
            stack = "Dart + Flutter",
            job = "Inventory and settings panels",
            state = FLUTTER_MODULE_STATE,
        ),
        ModuleInfo(
            name = "Web panels",
            stack = "TypeScript + React",
            job = "Profile and help panels (Panels tab)",
            state = "Live in this app: open Panels, then Profile & help (React)",
        ),
    )

    /** Returns a user-visible problem with the login form, or null if it is filled in. */
    fun loginProblem(firstName: String, lastName: String, password: String): String? = when {
        firstName.isBlank() -> "Enter your first name."
        lastName.isBlank() -> "Enter your last name."
        password.isEmpty() -> "Enter your password."
        else -> null
    }

    /**
     * Shown before the grid login because this grid uses http,
     * not https. The user must confirm before anything is sent.
     * No network address appears in this or any visible string.
     */
    const val HTTP_LOGIN_WARNING: String =
        "Elysium Isles uses http, not https, for login. " +
            "Your password hash would travel without encryption. " +
            "Only continue on a network you trust."
}
