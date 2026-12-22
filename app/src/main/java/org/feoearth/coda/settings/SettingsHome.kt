// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal val LocalSettingsCategory = compositionLocalOf<SettingsPage?> { null }

/** Use the actual pane width after hinges and insets. Leave room for larger text. */
internal fun settingsSidebarWidth(available: Dp, fontScale: Float): Dp? {
    val extra = (fontScale - 1f).coerceIn(0f, 1f)
    if (available < (960 + extra * 240).dp) return null
    return (available * .33f).coerceIn((320 + extra * 80).dp, 420.dp)
}

@Composable
private fun Category(page: SettingsPage, content: @Composable () -> Unit) {
    val current = LocalSettingsCategory.current
    if (current == null) {
        content()
        return
    }
    val active = current == page
    val highlight by animateColorAsState(if (active) MaterialTheme.colorScheme.primary.copy(alpha = .13f) else Color.Transparent,
        tween(if (LocalReducedMotion.current) 0 else 150), label = "Settings selection")
    Box(Modifier.drawBehind { if (highlight.alpha > 0f) drawRect(highlight) }.semantics { selected = active }) { content() }
}

/** The iOS 0.1.6 section order, with Android's extra destinations in their own domains. */
@Composable
internal fun SettingsHome(
    modifier: Modifier, inset: Dp, bottom: Dp, accounts: @Composable () -> Unit,
    navigate: (SettingsPage) -> Unit, sync: @Composable () -> Unit,
) {
    val extensions = RuntimeSafety.mode.extensions
    SettingsList(modifier, inset, bottom) {
        item("accounts") { accounts() }
        item("preferences") {
            SettingsSection {
                PageLink(SettingsPage.General, Icons.Outlined.Settings, navigate)
                SettingsDivider(withIcon = true)
                PageLink(SettingsPage.Playback, SettingsIcons.Playback, navigate)
                SettingsDivider(withIcon = true)
                Category(SettingsPage.AutoMix) { AutoMixSettingsLink { navigate(SettingsPage.AutoMix) } }
                SettingsDivider(withIcon = true)
                PageLink(SettingsPage.Lyrics, SettingsIcons.Lyrics, navigate)
            }
        }
        item("sources") {
            SettingsSection(footer = if (extensions) null else "完整安全模式下已暂停扩展。可在「日志与诊断」中切换运行模式。") {
                PageLink(SettingsPage.Sources, SettingsIcons.WavePlus, navigate, if (extensions) null else "已暂停")
                SettingsDivider(withIcon = true)
                if (extensions) PluginLink(navigate) else PageLink(SettingsPage.Plugins, SettingsIcons.Plugins, navigate, "已暂停")
            }
        }
        item("library") {
            SettingsSection {
                PageLink(SettingsPage.Storage, SettingsIcons.Storage, navigate)
                SettingsDivider(withIcon = true)
                PageLink(SettingsPage.Transfer, SettingsIcons.Transfer, navigate)
                SettingsDivider(withIcon = true)
                sync()
            }
        }
        item("system") {
            SettingsSection {
                PageLink(SettingsPage.Network, SettingsIcons.Web, navigate)
                SettingsDivider(withIcon = true)
                PageLink(SettingsPage.Devices, SettingsIcons.Devices, navigate)
                SettingsDivider(withIcon = true)
                PageLink(SettingsPage.Diagnostics, SettingsIcons.Logs, navigate,
                    RuntimeSafety.mode.title.takeIf { RuntimeSafety.mode.simpleGraphics })
                SettingsDivider(withIcon = true)
                PageLink(SettingsPage.About, SettingsIcons.About, navigate)
            }
        }
    }
}

@Composable
private fun PageLink(
    page: SettingsPage, icon: ImageVector, navigate: (SettingsPage) -> Unit,
    value: String? = null, badge: (@Composable () -> Unit)? = null,
) {
    Category(page) {
        SettingsLine(page.displayTitle(), value, icon, kind = SettingsRowKind.Page, trailing = badge) { navigate(page) }
    }
}

@Composable
private fun PluginLink(navigate: (SettingsPage) -> Unit) {
    val plugins by PluginHub.installed.collectAsStateWithLifecycle()
    val stale by rememberPluginUpdates(plugins)
    PageLink(SettingsPage.Plugins, SettingsIcons.Plugins, navigate, plugins.size.takeIf { it > 0 }?.toString()) {
        if (stale.isNotEmpty()) {
            Box(Modifier.size(8.dp).background(CodaRed, CircleShape).semantics { contentDescription = "有可用更新" })
        }
    }
}

@Composable
internal fun SyncLink(connected: Boolean, failed: Boolean, navigate: (SettingsPage) -> Unit) {
    PageLink(SettingsPage.Sync, SettingsIcons.Sync, navigate, stringResource(if (connected) R.string.device_sync_on else R.string.device_sync_off)) {
        if (failed) Icon(SettingsIcons.Attention, stringResource(R.string.device_sync_attention), Modifier.size(18.dp), tint = Color(0xFFE98115))
    }
}
