package com.fakeabid11.brotalk

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class UpdateControls(
    val status: String,
    val button: String,
    val enabled: Boolean,
    val onClick: () -> Unit,
)

@Composable
internal fun UpdateSettings(controls: UpdateControls) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        HorizontalDivider(color = BroTalkColors.Border)
        Text("App updates", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Text(controls.status, style = MaterialTheme.typography.bodyMedium, color = BroTalkColors.Secondary)
        OutlinedButton(
            enabled = controls.enabled, onClick = controls.onClick,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.small,
        ) { Text(controls.button) }
    }
}

@Composable
internal fun rememberUpdates(
    activity: MainActivity,
    revision: Long,
    inCall: Boolean,
    showPrompt: Boolean,
): UpdateControls {
    var ready by remember { mutableStateOf<AppUpdate?>(null) }
    var deferred by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Checks automatically every six hours") }
    var checking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var checkNumber by remember { mutableIntStateOf(0) }
    var nextCheck by remember { mutableLongStateOf(0L) }
    var installing by remember { mutableStateOf(false) }
    val busy by rememberUpdatedState(inCall)
    val scope = rememberCoroutineScope()
    fun canInstall() = !busy && CallRuntime.coordinator?.closed != false &&
        Api.sessionRevision == revision && Api.session != null &&
        activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    // A foreground check resumes after a call or an interrupted download. Do not
    // request a fresh manifest on every short trip to another app.
    LaunchedEffect(inCall, checkNumber) {
        if (inCall) return@LaunchedEffect
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive && Api.sessionRevision == revision) {
                delay((nextCheck - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                if (installing) {
                    delay(1_000)
                    continue
                }
                checking = true
                failed = false
                status = "Checking for updates…"
                try {
                    val data = Api.callAt(revision, "update", obj(
                        "version" to BuildConfig.VERSION_NAME, "platform" to "android",
                    )) as JSONObject
                    val download = parseUpdate(data, BuildConfig.VERSION_NAME, BuildConfig.SUPABASE_URL)
                    if (download == null) {
                        ready = null
                        status = "BroTalk is up to date"
                        clearUpdateCache(activity)
                    } else {
                        val update = download.update
                        status = "Downloading BroTalk " + update.version + "…"
                        download.download(activity) { percent ->
                            status = if (percent == 100) "Verifying download…"
                                else "Downloading BroTalk " + update.version + " · " + percent + "%"
                        }
                        ready = update
                        status = "BroTalk " + update.version + " is ready to install"
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    ready = null
                    failed = true
                    status = "Couldn’t check or verify the update. Try again later."
                } finally {
                    checking = false
                }
                nextCheck = SystemClock.elapsedRealtime() + if (failed) TimeUnit.MINUTES.toMillis(15)
                    else TimeUnit.HOURS.toMillis(6)
            }
        }
    }

    fun openInstaller(update: AppUpdate) {
        if (!canInstall() || installing || checking) return
        installing = true
        scope.launch {
            try {
                update.verify(activity)
                if (!canInstall() || update != ready) return@launch
                val uri = FileProvider.getUriForFile(activity, activity.packageName + ".updates", update.apk(activity))
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                activity.startActivity(intent)
                deferred = update.version
                status = "BroTalk " + update.version + " is ready to install"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ready = null
                failed = true
                status = "Couldn’t open this update. Check for updates again."
            } finally {
                installing = false
            }
        }
    }

    var awaitingPermission by remember { mutableStateOf<AppUpdate?>(null) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val update = awaitingPermission
        awaitingPermission = null
        if (update != null && update == ready && canInstall()) {
            if (activity.packageManager.canRequestPackageInstalls()) openInstaller(update)
            else status = "Allow installs from BroTalk in Android settings to continue."
        }
    }
    val install: () -> Unit = {
        val update = ready
        if (update != null && canInstall() && !installing && !checking) {
            try {
                if (activity.packageManager.canRequestPackageInstalls()) openInstaller(update)
                else {
                    awaitingPermission = update
                    permissions.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.packageName)))
                }
            } catch (_: Exception) {
                awaitingPermission = null
                status = "Allow installs from BroTalk in Android settings to continue."
            }
        }
    }

    val update = ready
    val blocked = inCall || checking || installing || awaitingPermission != null
    if (update != null && showPrompt && !blocked && deferred != update.version) {
        val later = { deferred = update.version }
        UpdatePrompt(update.version, install, later)
    }
    return UpdateControls(
        when {
            inCall -> "Updates resume after your call"
            installing -> "Verifying update…"
            else -> status
        },
        when {
            checking -> "Checking…"
            update != null -> "Install update"
            failed -> "Retry"
            else -> "Check for updates"
        },
        !blocked,
        onClick = {
            if (update != null) install()
            else {
                nextCheck = 0L
                checkNumber += 1
            }
        },
    )
}

@Composable
internal fun UpdatePrompt(version: String, install: () -> Unit, later: () -> Unit) {
    AlertDialog(
        onDismissRequest = later,
        title = { Text("BroTalk $version is ready") },
        text = { Text("Android will ask you to confirm the update. You may need to allow installs from BroTalk first. You can also install later from Settings.") },
        confirmButton = { TextButton(onClick = install) { Text("Install update") } },
        dismissButton = { TextButton(onClick = later) { Text("Later") } },
    )
}
