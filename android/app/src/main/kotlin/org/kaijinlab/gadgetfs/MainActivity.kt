package org.kaijinlab.gadgetfs

import android.os.Handler
import android.os.Looper
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.Executors

class MainActivity : FlutterActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var updateChannel: UpdateChannel? = null

    private lateinit var logBus: LogBus
    private lateinit var manager: GadgetManager
    private lateinit var prefs: Prefs

    override fun onResume() {
        super.onResume()
        if (::manager.isInitialized) executor.execute {
            try { manager.refreshAndEmitStatus(restoreFromPrefs = false) }
            catch (failure: Throwable) { logBus.logError("usb", failure.message ?: "USB refresh failed.") }
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        // Keep a single backend instance per process.
        val backend = BackendHolder.get(applicationContext)
        logBus = backend.logBus
        manager = backend.manager
        prefs = Prefs(applicationContext)

        val messenger = flutterEngine.dartExecutor.binaryMessenger
        updateChannel = UpdateChannel(this, messenger, executor) {
            manager.getStatusSnapshot().state == "IDLE"
        }

        // Methods
        MethodChannel(messenger, CHANNEL_METHODS).setMethodCallHandler { call, result ->
            when (call.method) {
                "checkRoot" -> runAsync(result) { manager.checkRoot() }
                "checkSupport" -> runAsync(result) { manager.checkSupport() }
                "listUdcs" -> runAsync(result) { manager.listUdcs() }
                "getStatus" -> runAsync(result) { manager.getStatusSnapshot().toMap() }
                "getDiagnostics" -> runAsync(result) { manager.getDiagnostics() }
                "activateProfile" -> {
                    manager.cancelKeyboardInput()
                    val map = call.arguments as? Map<*, *> ?: emptyMap<String, Any>()
                    runAsync(result) {
                        manager.activate(map)
                        manager.requireSessionState("ACTIVE")
                        null
                    }
                }
                "deactivate", "panicStop" -> {
                    manager.cancelKeyboardInput()
                    runAsync(result) {
                        manager.deactivate()
                        manager.requireSessionState("IDLE")
                        null
                    }
                }
                "cancelKeyboardInput" -> {
                    manager.cancelKeyboardInput()
                    result.success(null)
                }
                "testKeyboardText" -> {
                    val args = (call.arguments as? Map<*, *>) ?: emptyMap<String, Any>()
                    val text = args["text"] as? String ?: ""
                    val layout = (args["layout"] as? Number)?.toInt() ?: 0
                    val token = manager.keyboardInputToken()
                    runAsync(result) { manager.testKeyboardText(text, layout, token); null }
                }
                "testMouseMove" -> {
                    val args = (call.arguments as? Map<*, *>) ?: emptyMap<String, Any>()
                    val dx = (args["dx"] as? Number)?.toInt() ?: 8
                    val dy = (args["dy"] as? Number)?.toInt() ?: 0
                    val wheel = (args["wheel"] as? Number)?.toInt() ?: 0
                    val buttons = (args["buttons"] as? Number)?.toInt() ?: 0
                    runAsync(result) {
                        manager.testMouseMove(dx, dy, wheel, buttons)
                        null
                    }
                }
                "testKeyboardKey" -> {
                    val args = (call.arguments as? Map<*, *>) ?: emptyMap<String, Any>()
                    // Dart sends: {'label': '<key>'}
                    val key = args["label"]?.toString() ?: args["key"]?.toString() ?: "A"
                    runAsync(result) {
                        manager.testKeyboardKey(key)
                        null
                    }
                }
                "testCtrlAltDel" -> runAsync(result) {
                    manager.testCtrlAltDel(); null
                }
                "addFunction" -> {
                    val args = (call.arguments as? Map<*, *>) ?: emptyMap<String, Any>()
                    val gadgetDir = args["gadgetDir"]?.toString() ?: ""
                    val functionType = args["functionType"]?.toString() ?: ""
                    runAsync(result) { manager.addFunction(gadgetDir, functionType) }
                }
                "removeFunction" -> {
                    val args = (call.arguments as? Map<*, *>) ?: emptyMap<String, Any>()
                    val gadgetDir = args["gadgetDir"]?.toString() ?: ""
                    val functionName = args["functionName"]?.toString() ?: ""
                    runAsync(result) { manager.removeFunction(gadgetDir, functionName) }
                }
                "setBootProfile" -> {
                    val map = call.arguments as? Map<*, *> ?: emptyMap<String, Any>()
                    // Serialize the map to JSON for BootReceiver
                    val json = org.json.JSONObject(map.entries.associate { (key, value) ->
                        (key as? String ?: error("Invalid profile field")) to value
                    }).toString()
                    runAsync(result) {
                        prefs.bootProfileJson = json
                        prefs.bootAttemptCount = 0 // Reset counter on explicit user action
                        true
                    }
                }
                "clearBootProfile" -> {
                    val id = (call.arguments as? Map<*, *>)?.get("profileId") as? String
                    runAsync(result) {
                        val saved = prefs.bootProfileJson
                        if (id == null || saved == null || org.json.JSONObject(saved).optString("id") == id) {
                            prefs.bootProfileJson = null
                            prefs.bootAttemptCount = 0
                        }
                        true
                    }
                }
                else -> result.notImplemented()
            }
        }

        // Logs stream
        EventChannel(messenger, CHANNEL_LOGS).setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink) {
                logBus.attach(events)
            }

            override fun onCancel(arguments: Any?) {
                logBus.detach()
            }
        })

        // Status stream
        EventChannel(messenger, CHANNEL_STATUS).setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink) {
                manager.attachStatusSink(events)
                executor.execute { manager.refreshAndEmitStatus(restoreFromPrefs = false) }
            }

            override fun onCancel(arguments: Any?) {
                manager.detachStatusSink()
            }
        })
    }

    private fun runAsync(result: MethodChannel.Result, block: () -> Any?) {
        executor.execute {
            try {
                val value = block()
                mainHandler.post { result.success(value) }
            } catch (t: Throwable) {
                mainHandler.post { result.error("ERR", t.message, null) }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        updateChannel?.onNewIntent(intent)
    }

    override fun onDestroy() {
        updateChannel?.close()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_METHODS = "org.kaijinlab.gadgetfs/gadget"
        private const val CHANNEL_LOGS = "org.kaijinlab.gadgetfs/gadget_logs"
        private const val CHANNEL_STATUS = "org.kaijinlab.gadgetfs/gadget_status"
    }
}

private object BackendHolder {
    @Volatile
    private var instance: Backend? = null

    fun get(ctx: android.content.Context): Backend {
        return instance ?: synchronized(this) {
            instance ?: Backend(ctx.applicationContext).also { instance = it }
        }
    }

    class Backend(ctx: android.content.Context) {
        val logBus = LogBus()
        val manager = GadgetManager(ctx, logBus)
    }
}
