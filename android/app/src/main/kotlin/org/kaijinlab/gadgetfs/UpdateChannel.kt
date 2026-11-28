package org.kaijinlab.gadgetfs

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

internal class UpdateChannel(
    private val activity: Activity,
    messenger: BinaryMessenger,
    private val usbExecutor: ExecutorService,
    private val canInstall: () -> Boolean,
) {
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val updates = AppUpdates(activity.applicationContext)
    private val channel = MethodChannel(messenger, "org.kaijinlab.gadgetfs/updates")

    init {
        updates.schedule()
        channel.setMethodCallHandler { call, result ->
            try {
                when (call.method) {
                    "settings" -> result.success(updates.settings())
                    "setEnabled" -> {
                        updates.setEnabled(call.arguments == true)
                        result.success(updates.settings())
                    }
                    "notificationSettings" -> {
                        updates.openNotificationSettings(activity)
                        result.success(null)
                    }
                    "takeNavigation" -> {
                        val requested = activity.intent.getBooleanExtra(AppUpdates.OPEN_UPDATES, false)
                        activity.intent.removeExtra(AppUpdates.OPEN_UPDATES)
                        result.success(requested)
                    }
                    "check" -> executor.execute {
                        try {
                            val release = updates.check()?.let {
                                mapOf("version" to it.version.toString(), "installable" to (it.asset != null))
                            }
                            main.post { result.success(release) }
                        } catch (failure: Exception) {
                            main.post { result.error("update", failure.message, null) }
                        }
                    }
                    "install" -> {
                        val version = call.arguments as? String
                        require(!version.isNullOrBlank()) { "Check for an update first." }
                        whenUsbIdle(result) {
                            if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
                                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:${activity.packageName}")))
                                result.success(false)
                            } else {
                                executor.execute {
                                    try {
                                        val file = updates.prepareUpdate(version)
                                        whenUsbIdle(result, { file.delete() }) {
                                            updates.launchInstaller(activity, file)
                                            result.success(true)
                                        }
                                    } catch (failure: Exception) {
                                        main.post { result.error("update", failure.message, null) }
                                    }
                                }
                            }
                        }
                    }
                    else -> result.notImplemented()
                }
            } catch (failure: Exception) {
                result.error("update", failure.message, null)
            }
        }
    }

    private fun whenUsbIdle(
        result: MethodChannel.Result,
        cleanup: () -> Unit = {},
        action: () -> Unit,
    ) {
        usbExecutor.execute {
            try {
                check(canInstall()) { "Stop the USB session before updating." }
                main.post {
                    try {
                        check(!activity.isFinishing && !activity.isDestroyed) { "Reopen the app to install the update." }
                        action()
                    } catch (failure: Exception) {
                        cleanup()
                        result.error("update", failure.message, null)
                    }
                }
            } catch (failure: Exception) {
                cleanup()
                main.post { result.error("update", failure.message, null) }
            }
        }
    }

    fun onNewIntent(intent: Intent) {
        if (intent.getBooleanExtra(AppUpdates.OPEN_UPDATES, false)) {
            channel.invokeMethod("openUpdates", null)
        }
    }

    fun close() {
        channel.setMethodCallHandler(null)
        executor.shutdownNow()
    }
}
