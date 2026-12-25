package com.saif.downloader

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun MenuShortcuts(
    settings: AppSettings, addonCount: Int, expanded: Boolean,
    site: String, navigate: (String) -> Unit, extensions: () -> Unit
) {
    val network = rememberNetworkStatus()
    val dns = settings.dnsLevel()
    val dark = MaterialTheme.colorScheme.background.luminance() < .45f
    val blocking = settings.adBlock
    var allowed by remember(site) { mutableStateOf(settings.values("ad_exceptions")) }
    val match = remember(allowed, site) { settings.allowedSites().matchingDomain(site) }
    val excepted = match != null
    var manage by remember(site) { mutableStateOf(false) }
    if (manage) {
        val inherited = match != null && match != site
        AlertDialog(
            onDismissRequest = { manage = false },
            title = { Text("Ad Blocker") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(site, style = MaterialTheme.typography.titleMedium)
                    Text(when {
                        inherited -> "Ads are allowed by the rule for $match. Manage that rule in Filters."
                        !excepted && allowed.size >= 100 -> "Remove an allowed site in Filters first."
                        else -> "This change applies to this host and its subdomains. Reload the page to apply it."
                    })
                    if (!inherited && (excepted || allowed.size < 100)) {
                        OutlinedButton(onClick = {
                            allowed = if (excepted) allowed - site else allowed + site
                            settings.save("ad_exceptions", allowed)
                            manage = false
                        }) { Text(if (excepted) "Remove exception" else "Allow ads here") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { manage = false; navigate("Ad blocking") }) { Text("Filters") } },
            dismissButton = { TextButton(onClick = { manage = false }) { Text("Close") } }
        )
    }
    val scale = LocalDensity.current.fontScale
    @Composable fun RowScope.shortcut(index: Int) {
        when (index) {
            0 -> Capsule(R.drawable.ic_menu_vpn, "VPN/DNS", network.badge(dns),
                network.vpn || (network.route == Route.ONLINE && (dns == "Max" || dns == "Increased"))) { navigate("VPN/DNS") }
            1 -> Capsule(R.drawable.ic_menu_extensions, "Extensions",
                when { expanded -> "Close"; addonCount == 0 -> "Off"; else -> "$addonCount on" },
                addonCount > 0, click = extensions)
            2 -> Capsule(R.drawable.ic_menu_blocker, "Ad Blocker", when { !blocking -> "Off"; excepted -> "Allowed"; else -> "On" },
                blocking && !excepted, "Manage filters", {
                    if (blocking && site.isNotBlank()) manage = true else navigate("Ad blocking")
                }) { settings.adBlock = !blocking }
            3 -> Capsule(R.drawable.ic_menu_night, "Night mode", if (dark) "On" else "Off",
                dark, "Follow system theme", { settings.theme = "System" }) {
                settings.theme = if (dark) "Light" else "Dark"
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val count = if (maxWidth < 294.dp * scale) 2 else 4
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(4 / count) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(count) { shortcut(row * count + it) }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.Capsule(
    icon: Int, title: String, status: String, active: Boolean,
    longLabel: String? = null, hold: (() -> Unit)? = null, click: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .45f
    val accent = if (dark) Color(0xFF88E6FF) else Color(0xFF064AA5)
    val ink = if (active) accent else colors.onSurface
    val base = if (active && dark) Color(0xFF103556)
        else if (active) Color(0xFFD4EAFF) else colors.surfaceVariant
    Column(
        Modifier.weight(1f).glassMotion().combinedClickable(
            role = Role.Button, onLongClickLabel = longLabel, onLongClick = hold, onClick = click
        ), horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.fillMaxWidth().height(56.dp).lens(28, base)
                .background(Brush.verticalGradient(listOf(
                    base.copy(alpha = .82f), base.copy(alpha = .66f), base.copy(alpha = .86f)
                )))
                .border(1.dp, if (active) accent.copy(alpha = .68f) else colors.outline.copy(alpha = .32f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(painterResource(icon), null, Modifier.size(27.dp), tint = ink)
        }
        Spacer(Modifier.height(7.dp))
        Text(title, color = colors.onSurface, fontSize = 12.sp, lineHeight = 15.sp, textAlign = TextAlign.Center)
        Text(status, color = if (active) accent else colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
    }
}
