package rsv.squitv.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import rsv.squitv.core.ui.components.ExitConfirmationCard
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import rsv.squitv.desktop.data.WindowsCredentialStore
import rsv.squitv.desktop.data.XtreamClient
import rsv.squitv.shared.xtream.ServerCredentials
import rsv.squitv.shared.brand.AppBrand
import rsv.squitv.desktop.player.WindowsLivePlayer
import rsv.squitv.desktop.update.DesktopUpdateController
import rsv.squitv.shared.account.FavoriteCloudSession

internal val palette = darkColorScheme(
    primary = Color(AppBrand.PRIMARY), onPrimary = Color.Black,
    secondary = Color(AppBrand.SECONDARY), onSecondary = Color.White,
    primaryContainer = Color(AppBrand.PRIMARY_VARIANT), onPrimaryContainer = Color.White,
    background = Color(AppBrand.BACKGROUND), surface = Color(AppBrand.SURFACE),
    onBackground = Color(AppBrand.TEXT), surfaceVariant = Color(AppBrand.SURFACE_VARIANT), onSurface = Color(AppBrand.TEXT),
    onSurfaceVariant = Color(AppBrand.MUTED), outline = Color(AppBrand.GLASS_BORDER),
    outlineVariant = Color(AppBrand.GLASS_WHITE), error = Color(AppBrand.ERROR), onError = Color.White)

fun main(args: Array<String>) {
    if (args.size == 2 && args[0] == "--self-check") {
        selfCheck(Path.of(args[1]))
        return
    }
    val instance = SingleInstance.acquire() ?: return
    try { runApplication() } finally { instance.close() }
}

private fun runApplication() {
    application {
        val scope = rememberCoroutineScope()
        val directory = remember {
            Path.of(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), DesktopBuildInfo.DATA_FOLDER)
        }
        val history = remember { DesktopWatchHistory(directory, scope) }
        remember(directory) { initializeDesktopAppDns(directory) }
        val downloads = remember { DesktopDownloads(directory, scope) }
        val liveDiagnostics = remember { LivePlaybackDiagnostics(directory, scope) }
        val controller = remember { DesktopController(XtreamClient(),
            WindowsCredentialStore(directory, useDebugDefaults = DesktopBuildInfo.DEBUG,
                debugDefaultsFile = if (DesktopBuildInfo.DEBUG)
                    System.getProperty("squitv.debug.defaultsFile")?.let(Path::of) ?: directory.resolve("debug-login.dpapi")
                else directory.resolve("debug-login.dpapi")), scope).also {
                    it.watchHistory = history; it.downloads = downloads; it.catalog.attachMetadata(directory)
                    it.liveDiagnostics = liveDiagnostics
                } }
        val preferences = remember { DesktopPreferencesStore(directory, scope) }
        SideEffect { controller.preferences = preferences }
        val preferencesLoaded by preferences.loaded.collectAsState()
        val profilePreferences by preferences.state.collectAsState()
        DisposableEffect(history, preferences, controller) {
            fun progressStore(account: String): rsv.squitv.shared.account.FavoriteLocalStore? {
                val current = controller.state.value
                val link = current.portalLinkId ?: return null
                if (controller.profileDataScope(current.credentials) != account) return null
                return preferences.favoriteCloudStore(account, link) { _, _ -> null }
            }
            history.onNewProgress = { account, progress ->
                progressStore(account)?.let { FavoriteCloudSession.recordProgress(it, progress) }
            }
            history.onRemoveProgress = { account, changes ->
                progressStore(account)?.let { local ->
                    val journal = local.progressJournal()
                    val linked = (journal.downloaded + journal.pending).mapTo(HashSet()) { it.key }
                    FavoriteCloudSession.recordProgressBatch(local, changes.filter { it.key in linked })
                }
            }
            onDispose { history.onNewProgress = null; history.onRemoveProgress = null }
        }
        val cloudSession by FavoriteCloudSession.state.collectAsState()
        val selectedScope = remember(cloudSession, profilePreferences.selectedProfileScopes) {
            cloudSession?.let { preferences.dataScope(it.localAccount, it.client.scopeId) }
        }
        LaunchedEffect(cloudSession, preferencesLoaded, selectedScope) {
            if (!preferencesLoaded) return@LaunchedEffect
            val active = cloudSession ?: return@LaunchedEffect
            val dataScope = selectedScope ?: return@LaunchedEffect
            val local = preferences.favoriteCloudStore(dataScope, active.client.scopeId,
                onProgressApplied = { boundAt, rows ->
                    if (FavoriteCloudSession.state.value !== active ||
                        controller.profileDataScope(controller.state.value.credentials) != dataScope)
                        throw CancellationException("A conta ativa mudou.")
                    history.applyCloudProgress(dataScope, boundAt, rows)
                },
            ) { _, _ -> null }
            active.client.maintainAssociatedData(local, syncCategories = true)
        }
        val updates = remember { DesktopUpdateController(directory.resolve("updates"), preferences, scope) }
        val updateState by updates.state.collectAsState()
        DisposableEffect(updates) { onDispose { updates.close() } }
        val settings by preferences.state.collectAsState()
        LaunchedEffect(preferencesLoaded, settings.groupLiveChannels, settings.preferredChannelQuality) {
            if (preferencesLoaded) controller.configureLiveChannels(settings.groupLiveChannels,
                rsv.squitv.domain.model.ChannelQuality.fromPreference(settings.preferredChannelQuality))
        }
        // The AWT peer stays Floating in both modes; fullscreen only changes its borderless bounds.
        val windowState = rememberWindowState(placement = WindowPlacement.Floating, width = 1120.dp, height = 630.dp)
        var requestedFullscreen by remember { mutableStateOf<Boolean?>(null) }
        var windowShowing by remember { mutableStateOf(false) }
        var closing by remember { mutableStateOf(false) }
        LaunchedEffect(preferencesLoaded) {
            if (preferencesLoaded && requestedFullscreen == null) requestedFullscreen = settings.fullscreen
        }
        val fullscreen = requestedFullscreen == true
        val toggleFullscreen: () -> Unit = {
            val fullscreen = !(requestedFullscreen ?: settings.fullscreen)
            requestedFullscreen = fullscreen
            preferences.update { it.copy(fullscreen = fullscreen) }
        }
        var showExitDialog by remember { mutableStateOf(false) }
        var activePlayer by remember { mutableStateOf<WindowsLivePlayer?>(null) }
        val closeApplication: () -> Unit = {
            if (!closing) {
                closing = true
                scope.launch {
                    try {
                        controller.catalog.preparation?.stopAndFlush()
                        downloads.stopAndFlush()
                        controller.flushWatchProgress(activePlayer?.state?.value)
                        preferences.flushCatalogPosition()
                        preferences.updateAndAwait { it.copy(fullscreen =
                            requestedFullscreen ?: it.fullscreen) }
                        liveDiagnostics.flush()
                    }
                    finally { exitApplication() }
                }
            }
        }
        var livePlayerInput by remember { mutableStateOf<((KeyEvent) -> Boolean)?>(null) }
        var navigationInput by remember { mutableStateOf<((KeyEvent) -> Boolean)?>(null) }
        DisposableEffect(controller) { onDispose { controller.close() } }
        Window(onCloseRequest = closeApplication, title = DesktopBuildInfo.APP_NAME,
            visible = preferencesLoaded && requestedFullscreen != null,
            icon = brandPainter(), state = windowState, undecorated = true,
            resizable = !fullscreen,
            onPreviewKeyEvent = { event ->
                val current = controller.state.value
                val catalog = controller.catalog.state.value
                val playing = current.playback != null || catalog.playback != null
                val back = event.key == Key.Escape || event.key == Key.Back
                if (event.key == Key.F11) {
                    if (event.type == KeyEventType.KeyUp) toggleFullscreen()
                    true
                }
                else if (showExitDialog && back) {
                    if (event.type == KeyEventType.KeyUp) showExitDialog = false
                    true
                }
                else if (showExitDialog) false
                else if (updateState.prompt && current.account != null && current.loginSync == null && current.page == DesktopPage.DASHBOARD && catalog.detail == null && !playing && back) {
                    if (event.type == KeyEventType.KeyUp) updates.dismissPrompt()
                    true
                }
                else if (updateState.prompt && current.account != null && current.loginSync == null && current.page == DesktopPage.DASHBOARD && catalog.detail == null && !playing) false
                else if ((playing || current.page == DesktopPage.MULTIVIEW) && livePlayerInput?.invoke(event) == true) true
                else if (back) {
                    if (event.type == KeyEventType.KeyUp) when {
                        current.loginSync != null -> if (current.loginSync.isRunning) controller.cancelConnection() else controller.disconnect()
                        current.playback != null -> controller.stopPlayback()
                        catalog.playback != null -> controller.catalog.stopPlayback()
                        catalog.detail != null -> controller.catalog.closeDetail()
                        current.page == DesktopPage.APP_DNS -> {
                            if (current.account == null) controller.openIptvLogin() else controller.openSettings()
                        }
                        current.account == null && current.page in setOf(DesktopPage.IPTV_LOGIN, DesktopPage.LOCAL_LOGIN) -> {
                            if (current.busy) controller.cancelConnection()
                            controller.home()
                        }
                        current.page == DesktopPage.DOWNLOADS && current.account == null -> controller.home()
                        current.account != null && current.page == DesktopPage.UPDATES -> controller.openSettings()
                        current.account != null && current.page != DesktopPage.DASHBOARD -> controller.home()
                        else -> showExitDialog = true
                    }
                    true
                }
                else if (event.type != KeyEventType.KeyDown) false
                else when {
                    playing && event.key == Key.Spacebar -> { activePlayer?.togglePause(); true }
                    current.playback != null && event.key == Key.PageUp -> { controller.stepChannel(-1); true }
                    current.playback != null && event.key == Key.PageDown -> { controller.stepChannel(1); true }
                    playing && event.key == Key.F -> {
                        toggleFullscreen(); true
                    }
                    else -> false
                }
            }, onKeyEvent = { navigationInput?.invoke(it) ?: false }) {
            MaintainWindowAspectRatio(window, windowState, fullscreen)
            MaintainBorderlessWindow(window, fullscreen, windowShowing)
            MouseBackNavigation(window)
            DisposableEffect(window) {
                val listener = object : java.awt.event.ComponentAdapter() {
                    override fun componentShown(event: java.awt.event.ComponentEvent) { windowShowing = window.isShowing }
                    override fun componentHidden(event: java.awt.event.ComponentEvent) { windowShowing = false }
                }
                window.addComponentListener(listener)
                windowShowing = window.isShowing // Covers a show event before registration.
                onDispose { window.removeComponentListener(listener) }
            }
            DisposableEffect(window) {
                val focus = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
                val listener = java.beans.PropertyChangeListener {
                    var active = focus.activeWindow
                    while (active != null && active != window) active = active.owner
                    controller.catalog.preparation?.setForeground(active == window && window.isShowing)
                }
                focus.addPropertyChangeListener("activeWindow", listener)
                onDispose { focus.removePropertyChangeListener("activeWindow", listener) }
            }
            MaterialTheme(colorScheme = palette, typography = desktopTypography) {
                val navigation = rememberDirectionalNavigation()
                SideEffect { navigationInput = navigation }
                Surface(Modifier.fillMaxSize(), color = palette.background) {
                    val state by controller.state.collectAsState()
                    val contentState by controller.catalog.state.collectAsState()
                    val dashboardActive = state.page == DesktopPage.DASHBOARD && state.playback == null &&
                        state.loginSync == null && contentState.detail == null && contentState.playback == null
                    LaunchedEffect(state.account != null, dashboardActive, preferencesLoaded) {
                        if (preferencesLoaded && state.account != null && dashboardActive) updates.check(notify = true)
                    }
                    val density = LocalDensity.current
                    Box(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalDesktopWindow provides window, LocalDesktopUpdates provides updates,
                            LocalDensity provides Density(density.density * settings.interfaceScale, density.fontScale),
                            LocalWindowDragArea provides { modifier, content ->
                            WindowDragArea(window, !fullscreen, modifier, toggleFullscreen, content)
                        }) {
                            DesktopScreen(state, controller, preferences, fullscreen,
                                toggleFullscreen, { activePlayer = it }, { livePlayerInput = it }, installUpdate = { updates.install(closeApplication) })
                            if (!showExitDialog && updateState.prompt && state.account != null && dashboardActive)
                                updateState.info?.let { info -> DesktopUpdateNotice(updates, info) { updates.dismissPrompt(); controller.openUpdates() } }
                        }
                        if (showExitDialog) Box(Modifier.fillMaxSize()
                            .clickable(remember { MutableInteractionSource() }, indication = null) { showExitDialog = false },
                            contentAlignment = Alignment.Center) {
                            Surface(Modifier.fillMaxSize(), color = Color.Black.copy(alpha = .72f)) {}
                            ExitConfirmationCard("SAIR DO APLICATIVO", "Deseja realmente fechar o Squi TV?", "SAIR", "FICAR",
                                palette.surfaceVariant, palette.primary, palette.onSurfaceVariant, palette.onSurface, palette.error,
                                MaterialTheme.typography.headlineMedium, MaterialTheme.typography.bodyMedium,
                                MaterialTheme.shapes.extraLarge, MaterialTheme.shapes.medium,
                                onDismiss = { showExitDialog = false }, onExit = closeApplication,
                                modifier = Modifier.padding(24.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DesktopScreen(state: DesktopState, controller: DesktopController, preferences: DesktopPreferencesStore,
    fullscreen: Boolean = false, toggleFullscreen: () -> Unit = {},
    registerPlayer: (WindowsLivePlayer?) -> Unit = {},
    registerLiveInput: (((KeyEvent) -> Boolean)?) -> Unit = {}, installUpdate: () -> Unit = {}) {
    val images = remember(state.credentials) { DesktopImages(state.credentials?.baseUrl) }
    DisposableEffect(images) { onDispose { images.close() } }
    CompositionLocalProvider(LocalDesktopImages provides images) {
        DesktopScreenContent(state, controller, preferences, fullscreen, toggleFullscreen,
            registerPlayer, registerLiveInput, installUpdate)
    }
}

@Composable
private fun DesktopScreenContent(state: DesktopState, controller: DesktopController, preferences: DesktopPreferencesStore,
    fullscreen: Boolean, toggleFullscreen: () -> Unit,
    registerPlayer: (WindowsLivePlayer?) -> Unit,
    registerLiveInput: (((KeyEvent) -> Boolean)?) -> Unit, installUpdate: () -> Unit) {
    val screens = rememberSaveableStateHolder()
    val catalog by controller.catalog.state.collectAsState()
    var savedDetailKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(catalog.detail?.kind, catalog.detail?.item?.id) {
        val next = catalog.detail?.let { "detail-${it.kind}-${it.item.id}" }
        if (savedDetailKey != next) {
            savedDetailKey?.let(screens::removeState)
            savedDetailKey = next
        }
    }
    val loginFinished = state.account != null && state.loginSync == null
    LaunchedEffect(state.account == null, loginFinished) { if (state.account == null) {
        listOf("dashboard", "live", "MOVIES", "SERIES", "settings", "search", "favorites", "downloads").forEach(screens::removeState)
    } else if (loginFinished) screens.removeState("login") }
    if (state.account != null && state.loginSync != null) {
        Box(Modifier.fillMaxSize().directionalNavigation()) { DesktopLoginSyncScreen(state.loginSync, controller) }
        return
    }
    if (state.page == DesktopPage.APP_DNS) {
        Box(Modifier.fillMaxSize().directionalNavigation()) { rsv.squitv.core.ui.components.settings.AppDnsPanel() }
        return
    }
    if (state.playback != null) {
        LivePlayerScreen(state, controller, preferences, fullscreen, toggleFullscreen, registerPlayer, registerLiveInput)
        return
    }
    val vod = catalog.playback
    val vodAccount = state.credentials ?: state.savedCredentials?.takeIf { vod?.localDownloadKey != null }
    if (vod != null && vodAccount != null) {
        VodPlayerScreen(vod, vodAccount, controller, preferences, fullscreen, toggleFullscreen, registerPlayer, registerLiveInput)
        return
    }
    if (state.page == DesktopPage.DOWNLOADS && !state.restoring) {
        screens.SaveableStateProvider("downloads") { DesktopDownloadsScreen(controller) }
        return
    }
    Column(Modifier.fillMaxSize()) {
        if (state.restoring) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        } else if (state.account == null && state.automaticLogin) {
            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator(Modifier.size(32.dp))
                Spacer(Modifier.height(16.dp))
                Text("Reconectando sua conta…", color = palette.onSurfaceVariant)
                TextButton(controller::cancelConnection) { Text("Cancelar") }
            }
        } else if (state.account == null) {
            screens.SaveableStateProvider("login") {
                Box(Modifier.weight(1f).fillMaxWidth().directionalNavigation()) {
                    LoginForm(state, controller, Modifier.fillMaxSize())
                    LocalWindowDragArea.current(Modifier.align(Alignment.TopCenter).fillMaxWidth(0.65f).height(24.dp)) {}
                }
            }
        } else if (catalog.detail != null && state.page == DesktopPage.DASHBOARD) {
            val detail = requireNotNull(catalog.detail)
            screens.SaveableStateProvider("detail-${detail.kind}-${detail.item.id}") { OnDemandDetailScreen(detail, controller, preferences) }
        } else if (state.page == DesktopPage.DASHBOARD) {
            screens.SaveableStateProvider("dashboard") { Dashboard(state, controller, preferences, Modifier.weight(1f)) }
        } else if (state.page == DesktopPage.LIVE) {
            screens.SaveableStateProvider("live") { LiveCatalogScreen(state, controller, preferences, Modifier.weight(1f)) }
        } else if (state.page == DesktopPage.UPDATES) {
            DesktopUpdatesScreen(installUpdate)
        } else if (state.page == DesktopPage.SETTINGS) {
            screens.SaveableStateProvider("settings") { DesktopSettingsScreen(state, controller, preferences) }
        } else if (state.page == DesktopPage.NOTIFICATIONS) {
            controller.liveDiagnostics?.let { DesktopLiveNotifications(it) }
        } else if (catalog.detail != null) {
            val detail = requireNotNull(catalog.detail)
            screens.SaveableStateProvider("detail-${detail.kind}-${detail.item.id}") {
                OnDemandDetailScreen(detail, controller, preferences)
            }
        } else if (state.page == DesktopPage.SEARCH) {
            screens.SaveableStateProvider("search") { DesktopSearchScreen(controller, preferences) }
        } else if (state.page == DesktopPage.FAVORITES) {
            screens.SaveableStateProvider("favorites") { DesktopFavoritesScreen(controller, preferences) }
        } else if (state.page == DesktopPage.MULTIVIEW) {
            DesktopMultiViewScreen(controller, preferences, registerLiveInput, toggleFullscreen)
        } else {
            screens.SaveableStateProvider(catalog.kind.name) { OnDemandCatalogScreen(catalog, controller, preferences) }
        }
    }
}

private fun selfCheck(report: Path) {
    val directory = Files.createTempDirectory("squitv-windows-check-")
    try {
        val store = WindowsCredentialStore(directory)
        val fixture = ServerCredentials("https://example.invalid/", "fixture", "not-a-real-password")
        store.save(fixture)
        check(store.load() == fixture)
        check(!Files.readAllBytes(directory.resolve("account.dpapi")).toString(Charsets.ISO_8859_1).contains(fixture.password))
        store.clear()
        check(store.load() == null)
        check(rsv.squitv.shared.update.VersionComparator.compareVersions("1.21", "1.21.0") == 0)
        Files.writeString(report, """{"ok":true,"variant":"${if (DesktopBuildInfo.DEBUG) "debug" else "release"}","version":"${DesktopBuildInfo.VERSION}","dataFolder":"${DesktopBuildInfo.DATA_FOLDER}","dpapi":true}""")
    } finally {
        Files.deleteIfExists(directory.resolve("account.dpapi"))
        Files.deleteIfExists(directory.resolve("accounts.dpapi"))
        Files.deleteIfExists(directory.resolve("login.paused"))
        Files.deleteIfExists(directory)
    }
}
