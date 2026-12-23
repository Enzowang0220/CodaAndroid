// SPDX-License-Identifier: AGPL-3.0-or-later
// Coda v0.1.7 MainWindow, WideTopChromeBar and AccountSwitcherGlassPill.
package org.feoearth.coda

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.graphics.drawable.toBitmap

@Composable
internal fun TabletTopBar(
    model: CodaModel, canGoBack: Boolean, page: CoverFlowPage?, showingFlow: Boolean,
    onBack: () -> Unit, toggle: () -> Unit, onSettings: (SettingsPage) -> Unit, modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth().padding(horizontal = TabletSideInset).padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val reduced = LocalReducedMotion.current
        AnimatedContent(canGoBack, transitionSpec = {
            (topActionEnter(reduced, if (targetState) .90f else .95f) togetherWith
                topActionExit(reduced, if (initialState) .90f else .95f)).using(null)
        }, contentAlignment = Alignment.CenterStart, label = "Navigation action") { back ->
            Box(if (back == canGoBack) Modifier else Modifier.inactivePage()) {
                if (back) TabletBackButton(onBack) else AccountSwitcherPill(model, onSettings)
            }
        }
        Spacer(Modifier.weight(1f))
        val style = when {
            page == null -> null
            !showingFlow -> PlayerIcons.CoverFlow
            page is CoverFlowPage.Songs -> PlayerIcons.TrackList
            else -> PlayerIcons.Grid
        }
        AnimatedContent(style, contentKey = { it != null }, transitionSpec = {
            (topActionEnter(reduced) togetherWith topActionExit(reduced)).using(null)
        }, label = "Browse style action") { icon ->
            if (icon != null) {
                val label = stringResource(if (showingFlow) R.string.nav_standard_style else R.string.nav_cover_flow)
                val action = if (page == null) Modifier.inactivePage() else Modifier
                    .clickable(null, pressIndication(PressFeedback.Action), role = Role.Button, onClick = toggle)
                    .semantics { contentDescription = label }
                FloatingGlassSurface(Modifier.size(44.dp).clip(CircleShape).then(action)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Crossfade(icon, animationSpec = if (reduced) snap() else tween(165), label = "Browse style") { glyph ->
                            Icon(glyph, null, Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        FloatingGlassSurface(Modifier.size(44.dp)) {
            SettingsGear(onSettings, Modifier.size(44.dp), Modifier.size(18.dp), tint = LocalContentColor.current)
        }
    }
}

@Composable
internal fun TabletBackButton(back: () -> Unit, modifier: Modifier = Modifier, label: String = stringResource(R.string.nav_back)) {
    FloatingGlassSurface(modifier.size(44.dp).clip(CircleShape)
        .clickable(null, pressIndication(PressFeedback.Action), role = Role.Button, onClick = back)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, label, Modifier.size(25.dp))
        }
    }
}

/** Reserve the gesture area once. With a hidden navigation bar keep the original 12 dp margin. */
internal fun tabletDockInsets(safe: WindowInsets): WindowInsets =
    safe.add(WindowInsets(bottom = 4.dp)).union(WindowInsets(bottom = LandscapeChromeMetrics.bottomInset))

@Composable
internal fun LandscapeCapsules(
    insets: WindowInsets, metrics: LandscapeBarMetrics, selected: LandscapeShortcut,
    onSelect: (LandscapeShortcut) -> Unit, player: @Composable () -> Unit,
) {
    // Reflect the choice while the page turns, including a shortcut waiting on sign-in.
    var pending by remember(selected) { mutableStateOf<LandscapeShortcut?>(null) }
    if (pending != null) LaunchedEffect(pending) {
        kotlinx.coroutines.delay(800)
        pending = null
    }
    val choose: (LandscapeShortcut) -> Unit = { item ->
        pending = item.takeUnless { it == selected }
        onSelect(item)
    }
    val dockInsets = if (metrics.phone) insets.add(WindowInsets(bottom = LandscapeChromeMetrics.bottomInset))
        else tabletDockInsets(insets)
    Box(Modifier.fillMaxWidth().windowInsetsPadding(dockInsets).padding(horizontal = metrics.inset),
        contentAlignment = Alignment.BottomCenter) {
        Row(Modifier.width(metrics.barWidth).height(LandscapeChromeMetrics.barHeight),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            LandscapeShortcutGroup(LandscapeShortcut.leading, metrics, pending ?: selected, choose)
            Box(Modifier.weight(1f).zIndex(1f)) { player() }
            LandscapeShortcutGroup(LandscapeShortcut.trailing, metrics, pending ?: selected, choose)
        }
    }
}

@Composable
private fun LandscapeShortcutGroup(
    items: List<LandscapeShortcut>, metrics: LandscapeBarMetrics, selected: LandscapeShortcut,
    onSelect: (LandscapeShortcut) -> Unit,
) {
    val index = items.indexOf(selected)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val motion = rememberShortcutMotion(index, items.size)
    val position = motion.position
    val reduced = LocalReducedMotion.current
    FloatingGlassSurface(Modifier.height(LandscapeChromeMetrics.barHeight), sampleSurface = true) {
        val gesture = Modifier.railDrag(position, rtl, items.size, hold = motion::hold) { next ->
            if (next != index) onSelect(items[next])
        }
        Box(Modifier.padding(4.dp).then(gesture)) {
            if (index >= 0 || motion.visible) {
                CompatibleGlassSurface(Modifier.size(metrics.cell, 44.dp).shortcutLens(motion, metrics.cell, items.size, rtl),
                    role = GlassRole.Selection, scene = inlineGlassScene)
            }
            Row(Modifier.selectableGroup()) {
                items.forEach { item ->
                    Box(Modifier.size(metrics.cell, 44.dp).clip(CircleShape)
                        .selectable(item == selected, interactionSource = null, indication = pressIndication(PressFeedback.Action),
                            role = Role.Tab, onClick = { motion.tapped(); onSelect(item) }),
                        contentAlignment = Alignment.Center) {
                        val tint by animateColorAsState(
                            if (item == selected) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                            if (reduced) snap() else tween(150, easing = CodaEaseOut), label = "Shortcut tint")
                        Icon(item.icon, stringResource(item.title),
                            Modifier.size(if (item == LandscapeShortcut.Library) metrics.icon + 3.dp else metrics.icon),
                            tint = tint)
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountSwitcherPill(model: CodaModel, onSettings: (SettingsPage) -> Unit) {
    val accounts = model.musicAccounts
    val count = accounts.browsingProviders.size
    var expanded by remember { mutableStateOf(false) }
    val editing = rememberPlatformReorder(accounts.directory, visible = expanded)
    val reordering = editing?.value == true
    var addingProvider by remember { mutableStateOf<MusicProvider?>(null) }
    var removingAccount by remember { mutableStateOf<SavedMusicAccount?>(null) }
    val chevron by animateFloatAsState(if (expanded) 180f else 0f,
        if (LocalReducedMotion.current) snap() else CodaMotion.settle, label = "Account switcher")

    LaunchedEffect(expanded, accounts.saved.accountKeys()) {
        if (expanded) accounts.refreshStatuses(accounts.saved)
    }
    Box {
        FloatingGlassSurface(Modifier.height(44.dp).clip(CircleShape)
            .clickable(null, pressIndication(PressFeedback.Action), role = Role.Button,
                onClickLabel = stringResource(R.string.nav_choose_account)) { expanded = true }) {
            Row(Modifier.fillMaxHeight().padding(start = 8.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PadCodaLogo(Modifier.size(30.dp))
                Text(if (count == 0) stringResource(R.string.nav_no_platform) else pluralStringResource(R.plurals.nav_platform_count, count, count),
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                if (accounts.busy) CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(15.dp).graphicsLayer { rotationZ = chevron })
            }
        }
        CodaMenu(expanded, { expanded = false }, stringResource(R.string.nav_accounts), alignment = Alignment.Start, width = 336.dp) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.nav_accounts), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                PlatformReorderButton(editing)
            }
            AccountScrollColumn(360.dp, 8.dp) {
                MusicAccountCards(
                    model = model,
                    reorder = reordering,
                    login = { provider ->
                        expanded = false
                        addingProvider = provider
                    },
                    remove = { account ->
                        expanded = false
                        removingAccount = account
                    },
                )
            }
            CodaMenuDivider()
            val target = accounts.directory.loginTarget(accounts.saved)
            if (target != null) {
                CodaMenuItem(stringResource(R.string.nav_add_account), icon = PlayerIcons.AddAccount, enabled = !accounts.busy) {
                    expanded = false
                    addingProvider = target
                }
            }
            if (RuntimeSafety.mode.extensions) {
                CodaMenuItem(stringResource(R.string.nav_add_plugin), icon = SettingsIcons.FileAdd) {
                    expanded = false
                    onSettings(SettingsPage.Plugins)
                }
            }
            CodaMenuItem(stringResource(R.string.nav_account_settings), icon = Icons.Outlined.Settings) {
                expanded = false
                onSettings(SettingsPage.Overview)
            }
        }
    }

    addingProvider?.let { provider ->
        AccountSignInDialog(model, provider, addOnly = true) {
            model.cancelAccountSignIn(provider, adding = true)
            addingProvider = null
        }
    }
    removingAccount?.let { item ->
        RemoveMusicAccountPrompt(item, dismiss = { removingAccount = null }) {
            model.removeSavedMusicAccount(item)
            removingAccount = null
        }
    }
}

@Composable
private fun PadCodaLogo(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val logo = remember(context) {
        runCatching {
            context.packageManager.getApplicationIcon(context.packageName).toBitmap(128, 128).asImageBitmap()
        }.getOrNull()
    }
    val shape = ContinuousArtworkShape(6.dp)
    if (logo != null) {
        Image(
            bitmap = logo,
            contentDescription = "Coda",
            modifier = modifier.clip(shape),
        )
    } else {
        Box(
            modifier.clip(shape).background(CodaRed),
            contentAlignment = Alignment.Center,
        ) {
            Text("C", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
    }
}

@Composable
internal fun BrowseBottomBar(
    model: CodaModel, layout: BrowseLayout, width: Dp, insets: WindowInsets,
    route: PhoneDestination, shared: PlayerSharedLayout, panels: TabletPanels?,
    selectTab: (PhoneTab) -> Unit, dragToTab: (PhoneTab) -> Unit, openPlayer: () -> Unit,
    onShortcut: (LandscapeShortcut) -> Unit,
) {
    when (layout) {
        BrowseLayout.WideTablet -> {
            val current = landscapeShortcutFor(route) ?: LandscapeShortcut.leading[route.tab.ordinal]
            LandscapeCapsules(insets, remember(width) { LandscapeBarMetrics(width) }, current, onShortcut) {
                TabletPlayerCapsule(model, shared, panels, openPlayer)
            }
        }
        BrowseLayout.PhoneLandscape -> LandscapeChromeBar(model, insets,
            landscapeShortcutFor(route) ?: LandscapeShortcut.leading[route.tab.ordinal],
            shared, openPlayer, onShortcut, compact = width < 660.dp)
        BrowseLayout.Phone, BrowseLayout.CompactTablet ->
            PhoneDock(model, insets, route.tab, selectTab, dragToTab, openPlayer, shared)
    }
}
