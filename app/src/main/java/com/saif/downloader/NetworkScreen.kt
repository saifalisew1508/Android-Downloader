package com.saif.downloader

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.*

@Composable
internal fun NetworkScreen(browser: GeckoBrowser, settings: AppSettings, close: () -> Unit) {
    val context = LocalContext.current
    val scene = LocalScene.current
    DisposableEffect(scene) {
        scene.pauseWallpaperSampling = true
        onDispose { scene.pauseWallpaperSampling = false }
    }
    val scroll = rememberScrollState()
    var editDns by remember { mutableStateOf(false) }
    if (editDns) {
        GeckoDnsDialog(browser, settings) { editDns = false }
        return
    }
    val network = rememberNetworkStatus()
    fun launch(action: String) {
        runCatching { context.startActivity(Intent(action)) }.onFailure {
            runCatching { context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
                .onFailure { Toast.makeText(context, "Open Android network settings", Toast.LENGTH_LONG).show() }
        }
    }
    BackHandler(onBack = close)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = close) { Icon(Icons.Default.ArrowBack, "Back") }
                Text("VPN/DNS", style = MaterialTheme.typography.titleLarge)
            }
            Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(network.summary, style = MaterialTheme.typography.titleMedium)
                network.details?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (network.route == Route.PORTAL) {
                    Text("Sign in to this network before testing VPN or DNS.")
                    OutlinedButton(onClick = { launch(Settings.ACTION_WIFI_SETTINGS) }) { Text("Wi-Fi settings") }
                }
                NetworkCard("VPN") {
                    if (Build.VERSION.SDK_INT >= 30 && supportsVpn(context)) {
                        VpnControls(settings, network)
                    } else {
                        Text("Use Android VPN settings on this device. In-app profiles require Android 11 and IPsec tunnel support.")
                    }
                    TextButton(onClick = { launch(Settings.ACTION_VPN_SETTINGS) }) { Text("Android VPN settings") }
                }
                NetworkCard("Browser DNS") {
                    val level = settings.dnsLevel()
                    val provider = secureResolvers.entries.firstOrNull { it.value == settings.geckoDns }?.key
                    val mode = when (level) {
                        "Max" -> "Provider only"
                        "Increased" -> "System fallback allowed"
                        "Default" -> "Automatic · encryption depends on the network"
                        else -> "Android DNS"
                    }
                    Text(if (!settings.geckoEnabled) "WebView uses Android DNS"
                        else if (settings.geckoDns.isBlank()) mode else "${provider ?: "Custom provider"} · $mode")
                    Text("DNS over HTTPS applies to GeckoView pages. Downloads use Android networking. DNS alone does not change your IP address.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { editDns = true }) { Text("Configure Secure DNS") }
                }
                NetworkCard("Android Private DNS") {
                    Text(network.privateDns ?: "Status unavailable")
                    PrivateDnsOptions(settings) { launch("android.settings.PRIVATE_DNS_SETTINGS") }
                }
            }
        }
    }
}

@Composable
private fun NetworkCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun PrivateDnsOptions(settings: AppSettings, launch: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val providers = remember { linkedMapOf("Cloudflare" to "one.one.one.one", "Google" to "dns.google",
        "AdGuard" to "dns.adguard-dns.com", "Quad9" to "dns.quad9.net") }
    var expanded by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf(settings.dnsHostname) }
    var copied by remember(host) { mutableStateOf(false) }
    val valid = remember(host) { runCatching { networkHost(host) }.getOrNull() }
    Text("Copy a DNS-over-TLS hostname, then paste and save it in Android settings. This affects the device.",
        style = MaterialTheme.typography.bodySmall)
    Box {
        TextButton(onClick = { expanded = true }) { Text("Choose a provider") }
        DropdownMenu(expanded, { expanded = false }) {
            providers.forEach { (name, value) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { host = value; expanded = false })
            }
        }
    }
    OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), label = { Text("Provider hostname") },
        singleLine = true, isError = valid == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
    TextButton(enabled = valid != null, onClick = {
        if (valid != null) {
            settings.dnsHostname = valid
            clipboard.setText(AnnotatedString(valid))
            copied = true
        }
    }) { Text(if (copied) "Hostname copied" else "Copy hostname") }
    OutlinedButton(onClick = launch) { Text("Open Private DNS settings") }
}

@RequiresApi(30)
@Composable
private fun VpnControls(settings: AppSettings, network: NetworkStatus) {
    val context = LocalContext.current
    val vpn = remember(settings) { PlatformVpn(context, settings) }
    var host by remember { mutableStateOf(vpn.host) }
    var state by remember { mutableStateOf(Tunnel.UNKNOWN) }
    var resumed by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var awaitingStart by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(Unit) {
        resumed = true
        revision++
        onPauseOrDispose { resumed = false }
    }
    LaunchedEffect(resumed, network, host, revision, busy) {
        if (!resumed || busy || host.isBlank()) return@LaunchedEffect
        var grace = 3
        while (isActive) {
            val actual = withContext(Dispatchers.IO) { runCatching { vpn.status() }.getOrDefault(Tunnel.UNKNOWN) }
            // The start call can return before Android publishes the session.
            if (actual == Tunnel.IDLE && awaitingStart && grace-- > 0) {
                delay(500)
                continue
            }
            state = actual
            if (actual != Tunnel.STARTING) {
                if (awaitingStart && actual == Tunnel.IDLE) notice = "VPN did not start. Check Android VPN settings."
                awaitingStart = false
                break
            }
            delay(1500)
        }
    }

    fun operate(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        awaitingStart = false
        notice = ""
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                notice = "Android denied this operation. Check VPN permission or always-on VPN settings."
            } catch (_: IllegalArgumentException) {
                notice = "Invalid profile. Check your provider’s IKEv2 settings."
            } catch (_: Exception) {
                notice = "VPN operation failed. Check Android settings or remove and add the profile again."
            } finally {
                host = vpn.host
                busy = false
                revision++
            }
        }
    }
    suspend fun requestConnection() {
        withContext(Dispatchers.IO) { vpn.start() }
        if (Build.VERSION.SDK_INT >= 33) {
            awaitingStart = true
            state = Tunnel.STARTING
        } else notice = "Connection requested. Check Android VPN settings before browsing."
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) operate { requestConnection() }
        else operate {
            withContext(Dispatchers.IO) { vpn.forget() }
            notice = "Permission declined. Profile removed."
        }
    }

    Text("Use an IKEv2 provider with username and password. Android routes device traffic through the VPN, which can replace another active VPN.",
        style = MaterialTheme.typography.bodySmall)
    if (host.isEmpty()) {
        Button(enabled = !busy, onClick = { editing = true }) { Text("Add VPN profile") }
    } else {
        Text(host, style = MaterialTheme.typography.titleSmall)
        Text(state.label, color = if (state == Tunnel.ERROR) MaterialTheme.colorScheme.error else LocalContentColor.current)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (state != Tunnel.UP && state != Tunnel.STARTING) {
                Button(enabled = !busy, onClick = { operate { requestConnection() } }) { Text("Connect") }
            }
            if (state == Tunnel.UP || state == Tunnel.STARTING || state == Tunnel.UNKNOWN) {
                OutlinedButton(enabled = !busy, onClick = {
                    operate {
                        withContext(Dispatchers.IO) { vpn.stop() }
                        notice = "Disconnect requested."
                    }
                }) { Text("Disconnect") }
            }
        }
        TextButton(enabled = !busy, onClick = { removing = true }) { Text("Remove profile") }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (notice.isNotBlank()) {
        Text(notice, style = MaterialTheme.typography.bodySmall)
    }
    if (editing) VpnEditor({ editing = false }) { server, identity, user, password ->
        editing = false
        operate {
            val request = withContext(Dispatchers.IO) { vpn.provision(server, identity, user, password) }
            if (request != null) consent.launch(request)
            else requestConnection()
        }
    }
    if (removing) AlertDialog(onDismissRequest = { removing = false },
        title = { Text("Remove VPN profile?") },
        text = { Text("This disconnects the Velox VPN and removes its saved credentials from Android.") },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancel") } },
        confirmButton = {
            TextButton(onClick = {
                removing = false
                operate {
                    withContext(Dispatchers.IO) { vpn.forget() }
                    state = Tunnel.IDLE
                    notice = "Profile removed."
                }
            }) { Text("Remove") }
        })
}

@Composable
private fun VpnEditor(close: () -> Unit, save: (String, String, String, String) -> Unit) {
    // Credentials never enter saved instance state, preferences, logs or backups.
    var server by remember { mutableStateOf("") }
    var identity by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text("IKEv2 VPN") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Use a trusted provider with a publicly trusted server certificate. Android saves the profile and credentials until you remove it. Velox remembers the server name.")
                OutlinedTextField(server, { server = it }, singleLine = true, label = { Text("Server hostname") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(identity, { identity = it }, singleLine = true, label = { Text("IKE identity") })
                OutlinedTextField(user, { user = it }, singleLine = true, label = { Text("Username") })
                OutlinedTextField(password, { password = it }, singleLine = true, label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        }, dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        confirmButton = {
            TextButton(onClick = {
                try {
                    val target = networkHost(server)
                    checkVpnLogin(identity.trim(), user.trim(), password)
                    save(target, identity.trim(), user.trim(), password)
                    password = ""
                } catch (invalid: IllegalArgumentException) {
                    error = invalid.message.orEmpty()
                }
            }) { Text("Save and connect") }
        })
}
