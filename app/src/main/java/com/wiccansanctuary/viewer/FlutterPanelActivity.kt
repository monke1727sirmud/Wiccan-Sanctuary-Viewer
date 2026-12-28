package com.wiccansanctuary.viewer

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.wiccansanctuary.viewer.core.Inventory
import com.wiccansanctuary.viewer.core.InventoryStore
import com.wiccansanctuary.viewer.core.ModuleStatus
import com.wiccansanctuary.viewer.core.PanelProfile
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.Executors

/**
 * Hosts the embedded Flutter inventory & settings panel
 * (Stage 3, live since 0.4.0) inside the app.
 *
 * The Kotlin shell hands over names and counts only, as
 * intent extras read back through the
 * `wiccan_sanctuary/panels` method channel (`panels.state`):
 * version, grid name, avatar name (absent when logged out)
 * and friends counts. Never UUIDs, network addresses,
 * capability URLs or the password. A fresh engine is created
 * per open, so after Logout the next open starts from the
 * logged-out extras the Panels tab passes and says
 * "Not logged in." Close (the panel's Close button or the
 * phone Back button) finishes this activity and returns to
 * the Panels tab. Any Flutter failure shows a plain message
 * with a working Close button; it never crashes the app.
 *
 * Since 0.5.1 the panel also fetches the real inventory,
 * read-only, one folder at a time: it calls
 * `getInventoryFolder` with an opaque folder handle (never
 * a UUID) and gets back folder/item names, plain-words
 * types and counts. The fetch runs off the main thread
 * through [InventoryPanelBridge]; the seed capability and
 * every ID stay inside Kotlin.
 */
class FlutterPanelActivity : FlutterActivity() {

    private val inventoryExecutor =
        Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        try {
            super.onCreate(savedInstanceState)
        } catch (_: Exception) {
            showPlainFailure()
        }
    }

    override fun onDestroy() {
        try {
            inventoryExecutor.shutdownNow()
        } catch (_: Exception) {
            // Closing must never crash the app.
        }
        super.onDestroy()
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        try {
            super.configureFlutterEngine(flutterEngine)
            MethodChannel(
                flutterEngine.dartExecutor.binaryMessenger,
                CHANNEL,
            ).setMethodCallHandler { call, result ->
                when (call.method) {
                    METHOD_GET_PANEL_STATE ->
                        result.success(panelStateMap())
                    METHOD_GET_INVENTORY_FOLDER -> {
                        val args = call.arguments as? Map<*, *>
                        val handle = args?.get("folder") as? String
                        val retry = args?.get("retry") as? Boolean
                            ?: false
                        inventoryExecutor.execute {
                            val map = try {
                                InventoryPanelBridge.fetchPanelMap(
                                    handle,
                                    retry,
                                )
                            } catch (_: Exception) {
                                InventoryStore.errorPanelMap(
                                    Inventory.FETCH_FAILED_MESSAGE,
                                )
                            }
                            mainHandler.post {
                                try {
                                    result.success(map)
                                } catch (_: Exception) {
                                    // Panel already closed; the
                                    // answer is simply dropped.
                                }
                            }
                        }
                    }
                    METHOD_CLOSE -> {
                        result.success(null)
                        finish()
                    }
                    else -> result.notImplemented()
                }
            }
        } catch (_: Exception) {
            // The panel still opens and shows its honest
            // logged-out default; Close falls back to the
            // phone Back button, which the panel explains.
        }
    }

    /** Names/counts state from the intent extras. */
    private fun panelStateMap(): Map<String, Any?> = mapOf(
        "version" to (intent?.getStringExtra(EXTRA_VERSION)
            ?: ModuleStatus.VERSION),
        "gridName" to (intent?.getStringExtra(EXTRA_GRID_NAME)
            ?: ModuleStatus.GRID_NAME),
        "avatarName" to intent?.getStringExtra(EXTRA_AVATAR_NAME),
        "friendsCount" to (intent?.getIntExtra(EXTRA_FRIENDS_COUNT, 0)
            ?: 0),
        "onlineCount" to (intent?.getIntExtra(EXTRA_ONLINE_COUNT, 0)
            ?: 0),
    )

    /** Plain failure screen: message plus a Close that works. */
    private fun showPlainFailure() {
        try {
            val layout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(48, 48, 48, 48)
                setBackgroundColor(Color.rgb(20, 16, 30))
            }
            val message = TextView(this).apply {
                setText(R.string.flutter_panel_failure)
                setTextColor(Color.WHITE)
                textSize = 18f
            }
            val close = Button(this).apply {
                setText(R.string.flutter_panel_close)
                setOnClickListener { finish() }
            }
            layout.addView(message)
            layout.addView(close)
            setContentView(layout)
        } catch (_: Exception) {
            finish()
        }
    }

    companion object {
        const val CHANNEL: String = "wiccan_sanctuary/panels"
        const val METHOD_GET_PANEL_STATE: String = "getPanelState"
        const val METHOD_CLOSE: String = "close"
        const val METHOD_GET_INVENTORY_FOLDER: String =
            "getInventoryFolder"
        const val FAILURE_MESSAGE: String =
            "The inventory & settings panel could not open. " +
                "Tap Close and try again."

        private const val EXTRA_VERSION: String = "panel.version"
        private const val EXTRA_GRID_NAME: String = "panel.gridName"
        private const val EXTRA_AVATAR_NAME: String = "panel.avatarName"
        private const val EXTRA_FRIENDS_COUNT: String =
            "panel.friendsCount"
        private const val EXTRA_ONLINE_COUNT: String = "panel.onlineCount"

        /**
         * Intent carrying the current names/counts profile.
         * Logged out (including after Logout) passes no avatar
         * name, so the panel says "Not logged in."
         */
        fun intent(context: Context, profile: PanelProfile): Intent {
            val map = profile.toFlutterMap()
            return Intent(context, FlutterPanelActivity::class.java).apply {
                putExtra(EXTRA_VERSION, map["version"] as? String)
                putExtra(EXTRA_GRID_NAME, map["gridName"] as? String)
                putExtra(EXTRA_AVATAR_NAME, map["avatarName"] as? String)
                putExtra(
                    EXTRA_FRIENDS_COUNT,
                    (map["friendsCount"] as? Int) ?: 0,
                )
                putExtra(
                    EXTRA_ONLINE_COUNT,
                    (map["onlineCount"] as? Int) ?: 0,
                )
            }
        }
    }
}
