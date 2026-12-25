package com.sonora.music.ui

import android.Manifest
import android.net.Uri
import com.sonora.music.data.youtube.YtCollection
import com.sonora.music.ui.account.LoginScreen
import com.sonora.music.ui.library.RemoteCollectionScreen
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.sonora.music.ui.components.Backdrop
import com.sonora.music.ui.components.backdropSource
import com.sonora.music.ui.components.drawGlassBackdrop
import com.sonora.music.ui.components.glassSurface
import com.sonora.music.ui.components.rememberBackdrop
import com.sonora.music.ui.components.rememberGlass
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onSizeChanged
import com.sonora.music.quick.QuickAction
import com.sonora.music.ui.player.SharedArt
import com.sonora.music.ui.theme.AppearanceScreen
import com.sonora.music.ui.theme.Emphasized
import com.sonora.music.ui.theme.EmphasizedAccelerate
import com.sonora.music.ui.theme.EmphasizedDecelerate
import com.sonora.music.ui.theme.LocalMotion
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import com.sonora.music.data.update.AppUpdater
import com.sonora.music.ui.update.UpdateDialog
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sonora.music.AppGraph
import com.sonora.music.ui.equalizer.EqualizerScreen
import com.sonora.music.ui.home.HomeScreen
import com.sonora.music.ui.library.CollectionScreen
import com.sonora.music.ui.library.LibraryScreen
import com.sonora.music.ui.player.MiniPlayer
import com.sonora.music.ui.player.NowPlayingScreen
import com.sonora.music.ui.search.SearchScreen

private data class Tab(val route: String, val label: String, val selected: ImageVector, val unselected: ImageVector)

private val Tabs = listOf(
    Tab("home", "Home", Icons.Rounded.Home, Icons.Outlined.Home),
    Tab("search", "Search", Icons.Rounded.Search, Icons.Outlined.Search),
    Tab("library", "Library", Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
)
private val TabRoutes = Tabs.map { it.route }.toSet()

private fun NavBackStackEntry.isTab() = destination.route in TabRoutes

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SonoraRoot(
    openPlayerRequest: Boolean,
    onPlayerRequestHandled: () -> Unit,
    quickAction: QuickAction? = null,
    onQuickActionHandled: () -> Unit = {},
) {
    val context = LocalContext.current
    val nav = rememberNavController()
    val conn = AppGraph.player
    val state by conn.state.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var showEq by rememberSaveable { mutableStateOf(false) }
    var searchFocus by remember { mutableStateOf(false) }
    val bg = MaterialTheme.colorScheme.background
    val motion = LocalMotion.current
    // What scrolls under the bottom bar, for its frosted glass.
    val backdrop = rememberBackdrop()

    // Android 13+: media notification needs permission
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(Unit) {
        conn.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }
    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest) {
            expanded = true
            onPlayerRequestHandled()
        }
    }
    // Launcher shortcuts (long-press the app icon).
    LaunchedEffect(quickAction) {
        val action = quickAction ?: return@LaunchedEffect
        fun goTab(route: String) = nav.navigate(route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        when (action) {
            QuickAction.SEARCH -> {
                expanded = false
                showEq = false
                goTab("search")
                searchFocus = true
            }
            QuickAction.SHUFFLE_LIKED -> {
                if (conn.shuffleLiked()) expanded = true
                else Toast.makeText(context, "Like a few songs first, then shuffle them from here", Toast.LENGTH_LONG).show()
            }
            QuickAction.RESUME -> {
                conn.resume()
                expanded = true
            }
            QuickAction.DOWNLOADS -> {
                expanded = false
                showEq = false
                goTab("library")
                nav.navigate("collection/downloads")
            }
        }
        // Cleared last: clearing it first would cancel this effect before the work is done.
        onQuickActionHandled()
    }
    // If the queue empties while the player is open, close it, so it doesn't pop open by
    // itself (and swallow Back) the next time something plays.
    val hasSong = state.current != null
    var hadSong by remember { mutableStateOf(false) }
    LaunchedEffect(hasSong) {
        if (!hasSong && hadSong) {
            expanded = false
            showEq = false
        }
        hadSong = hasSong
    }
    // Back for the player and equalizer overlays is handled inside them (see below), so it is
    // registered after the screens' own Back and wins over it.
    LaunchedEffect(Unit) { AppUpdater.checkIfDue(context) }

    // Screen transitions: tabs fade through each other, pushed screens slide in from the side.
    val push = motion.ms(300)
    val fadeMs = motion.ms(220)

    SharedTransitionLayout(Modifier.fillMaxSize().background(bg)) {
        val shareArt = motion.enabled
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    // Floating dock: mini player stacked on a pill-shaped nav bar
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    // Lighter with glass, so the content shows under the bar.
                                    if (backdrop.enabled) listOf(Color.Transparent, bg.copy(alpha = 0.4f), bg.copy(alpha = 0.72f))
                                    else listOf(Color.Transparent, bg.copy(alpha = 0.85f), bg)
                                )
                            )
                            .padding(top = 20.dp)
                            .navigationBarsPadding()
                            .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                    ) {
                        // The mini player steps aside while the full player is open, so its
                        // artwork can fly up into the big one and back down when you close it.
                        AnimatedVisibility(
                            visible = state.current != null && !expanded,
                            enter = slideInVertically(motion.tween(320, EmphasizedDecelerate)) { it } + fadeIn(motion.tween(220)),
                            exit = slideOutVertically(motion.tween(260, EmphasizedAccelerate)) { it } + fadeOut(motion.tween(160)),
                        ) {
                            MiniPlayer(
                                state,
                                onExpand = { expanded = true },
                                modifier = Modifier.padding(bottom = 8.dp),
                                shared = if (shareArt) remember(this) { SharedArt(this@SharedTransitionLayout, this) } else null,
                            )
                        }
                        BottomNav(nav, backdrop)
                    }
                },
            ) { padding ->
                val bottom = padding.calculateBottomPadding()
                NavHost(
                    navController = nav,
                    startDestination = "home",
                    modifier = Modifier.backdropSource(backdrop),
                    enterTransition = {
                        if (initialState.isTab() && targetState.isTab()) {
                            // A plain fade: scaling a whole screen of artwork costs more for little gain.
                            fadeIn(tween(fadeMs, delayMillis = fadeMs / 3))
                        } else {
                            slideInHorizontally(tween(push, easing = Emphasized)) { it / 4 } + fadeIn(tween(push / 2))
                        }
                    },
                    exitTransition = {
                        if (initialState.isTab() && targetState.isTab()) fadeOut(tween(fadeMs / 2))
                        else slideOutHorizontally(tween(push, easing = Emphasized)) { -it / 8 } + fadeOut(tween(push / 2))
                    },
                    popEnterTransition = {
                        if (initialState.isTab() && targetState.isTab()) fadeIn(tween(fadeMs))
                        else slideInHorizontally(tween(push, easing = Emphasized)) { -it / 8 } + fadeIn(tween(push / 2))
                    },
                    popExitTransition = {
                        if (initialState.isTab() && targetState.isTab()) fadeOut(tween(fadeMs / 2))
                        else slideOutHorizontally(tween(push, easing = Emphasized)) { it / 4 } + fadeOut(tween(push / 2))
                    },
                ) {
                    composable("home") {
                        HomeScreen(
                            bottom,
                            onOpenCollection = { nav.navigate("collection/$it") },
                            onOpenRemote = { nav.openRemote(it) },
                        )
                    }
                    composable("search") {
                        SearchScreen(bottom, focusRequested = searchFocus, onFocusHandled = { searchFocus = false })
                    }
                    composable("library") {
                        LibraryScreen(
                            bottom,
                            onOpenCollection = { nav.navigate("collection/$it") },
                            onOpenPlaylist = { nav.navigate("collection/playlist?id=$it") },
                            onSignIn = { nav.navigate("login") },
                            onOpenRemote = { nav.openRemote(it) },
                            onOpenAppearance = { nav.navigate("appearance") },
                        )
                    }
                    composable("appearance") { entry ->
                        AppearanceScreen(bottom, onBack = { nav.popFrom(entry) })
                    }
                    composable("login") { entry ->
                        LoginScreen(bottom, onDone = { nav.popFrom(entry) })
                    }
                    composable(
                        "remote?id={id}&q={q}&t={t}&s={s}&th={th}",
                        arguments = listOf("id", "q", "t", "s", "th").map { name ->
                            navArgument(name) { type = NavType.StringType; defaultValue = "" }
                        },
                    ) { entry ->
                        val a = entry.arguments
                        val collection = YtCollection(
                            id = a?.getString("id").orEmpty(),
                            isQueue = a?.getString("q") == "1",
                            title = a?.getString("t").orEmpty(),
                            subtitle = a?.getString("s").orEmpty(),
                            thumbnail = a?.getString("th").orEmpty(),
                        )
                        RemoteCollectionScreen(collection, bottom, onBack = { nav.popFrom(entry) })
                    }
                    composable(
                        "collection/{kind}?id={id}",
                        arguments = listOf(
                            navArgument("kind") { type = NavType.StringType },
                            navArgument("id") { type = NavType.LongType; defaultValue = -1L },
                        ),
                    ) { entry ->
                        CollectionScreen(
                            kind = entry.arguments?.getString("kind") ?: "liked",
                            playlistId = entry.arguments?.getLong("id") ?: -1L,
                            bottomPadding = bottom,
                            onBack = { nav.popFrom(entry) },
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded && state.current != null,
                enter = slideInVertically(motion.tween(420, EmphasizedDecelerate)) { it / 2 } + fadeIn(motion.tween(260)),
                exit = slideOutVertically(motion.tween(320, EmphasizedAccelerate)) { it / 2 } + fadeOut(motion.tween(240)),
            ) {
                // Registered when the player opens, so it beats the screens' Back underneath
                // (before, Back on a playlist screen closed the playlist behind the open player).
                OverlayBackHandler(enabled = expanded && !showEq) { expanded = false }
                NowPlayingScreen(
                    onCollapse = { expanded = false },
                    onOpenEqualizer = { showEq = true },
                    shared = if (shareArt) remember(this) { SharedArt(this@SharedTransitionLayout, this) } else null,
                )
            }

            AnimatedVisibility(
                visible = showEq,
                enter = slideInVertically(motion.tween(360, EmphasizedDecelerate)) { it } + fadeIn(motion.tween(200)),
                exit = slideOutVertically(motion.tween(280, EmphasizedAccelerate)) { it } + fadeOut(motion.tween(200)),
            ) {
                OverlayBackHandler(enabled = showEq) { showEq = false }
                EqualizerScreen(onClose = { showEq = false })
            }

            UpdateDialog()
        }
    }
}

/**
 * Back for a full-screen overlay. Android asks the newest Back handler first, so this one is
 * added a frame after the overlay appears: that puts it after the screens' own handlers (even
 * when the app reopens with the player already showing) and Back always closes the overlay.
 */
@Composable
private fun OverlayBackHandler(enabled: Boolean, onBack: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        armed = true
    }
    if (armed) BackHandler(enabled = enabled, onBack = onBack)
}

/**
 * Goes back from [entry], once. A second tap on a back arrow while the screen fades out used to
 * pop the Home screen too, leaving a blank page where Back did nothing.
 */
private fun NavHostController.popFrom(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id && previousBackStackEntry != null) popBackStack()
}

private fun NavHostController.openRemote(c: YtCollection) {
    fun e(v: String) = Uri.encode(v)
    navigate("remote?id=${e(c.id)}&q=${if (c.isQueue) "1" else "0"}&t=${e(c.title)}&s=${e(c.subtitle)}&th=${e(c.thumbnail)}")
}

/**
 * The bottom tab bar: frosted glass with a pill under the current tab. Tap a tab, or press and
 * slide along the bar: the pill follows your finger (stretching a little as it moves, like
 * iOS's Liquid Glass), ticks as it passes each tab and settles on the one you let go over.
 */
@Composable
private fun BottomNav(nav: NavHostController, backdrop: Backdrop) {
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    // The tab you're "inside": the newest tab on the back stack. Keeps Home highlighted on a mix
    // opened from Home, and Library highlighted on a playlist or the sign-in screen.
    val activeTab = remember(entry) {
        val stack = runCatching { nav.currentBackStack.value }.getOrDefault(emptyList())
        stack.mapNotNull { it.destination.route }.lastOrNull { r -> Tabs.any { it.route == r } }
            ?: Tabs.firstOrNull { it.route == route }?.route
    }
    val selectedIndex = Tabs.indexOfFirst { it.route == activeTab }.coerceAtLeast(0)
    val view = LocalView.current
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    val pillBrush = remember(primary, secondary) {
        Brush.horizontalGradient(listOf(primary, lerp(primary, secondary, 0.35f)))
    }
    val glass = rememberGlass(backdrop)
    val lastTab = Tabs.size - 1

    // Pill position in tabs (0 = first tab), animated in the draw phase only: sliding never
    // recomposes the bar. [aim] is where it is heading (the finger while you drag); the gap
    // between the two is what stretches it. [lift] grows the pill while you hold it.
    val pos = remember { Animatable(selectedIndex.toFloat()) }
    var aim by remember { mutableFloatStateOf(selectedIndex.toFloat()) }
    val lift = remember { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }
    // Tab under the pill while dragging, so its icon lights up before you let go.
    var hover by remember { mutableIntStateOf(selectedIndex) }
    val shown = if (dragging) hover else selectedIndex

    // Selection changed some other way (Back, a shortcut): glide there.
    LaunchedEffect(selectedIndex) {
        if (dragging) return@LaunchedEffect
        hover = selectedIndex
        aim = selectedIndex.toFloat()
        if (pos.targetValue != selectedIndex.toFloat() || pos.value != selectedIndex.toFloat()) {
            pos.animateTo(selectedIndex.toFloat(), motion.spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow))
        }
    }

    fun select(index: Int) {
        val tab = Tabs[index]
        if (index == selectedIndex) {
            // Tapping the tab you're already in takes you back to its top screen.
            if (route != tab.route) nav.popBackStack(tab.route, inclusive = false)
        } else {
            nav.navigate(tab.route) {
                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }
    val currentSelected by rememberUpdatedState(selectedIndex)
    val currentSelect by rememberUpdatedState(::select)
    val currentMotion by rememberUpdatedState(motion)

    fun tick() {
        view.performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            else HapticFeedbackConstants.CLOCK_TICK
        )
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            // The edge Back swipe would fight a slide that starts near the screen's edge.
            .systemGestureExclusion()
            .shadow(18.dp, CircleShape, ambientColor = primary.copy(alpha = 0.5f), spotColor = primary.copy(alpha = 0.35f))
            .glassSurface(glass)
            .clip(CircleShape)
            .drawBehind {
                if (glass.enabled) {
                    drawGlassBackdrop(glass, 22.dp.toPx())
                    drawRect(container.copy(alpha = 0.58f))
                } else {
                    drawRect(container.copy(alpha = 0.94f))
                }
                // Light catching the top edge of the glass.
                drawRect(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = 0.10f),
                        0.45f to Color.Transparent,
                    )
                )
            }
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.04f))),
                CircleShape,
            )
            .padding(6.dp)
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slot = size.width / Tabs.size.toFloat()
                    fun indexAt(x: Float) = (x / slot).toInt().coerceIn(0, lastTab)
                    // Finger position in tabs, with a soft give past either end.
                    fun fingerPos(x: Float): Float {
                        val raw = x / slot - 0.5f
                        return when {
                            raw < 0f -> (raw * 0.25f).coerceAtLeast(-0.3f)
                            raw > lastTab -> (lastTab + (raw - lastTab) * 0.25f).coerceAtMost(lastTab + 0.3f)
                            else -> raw
                        }
                    }
                    var sliding = false
                    var finished = false
                    var lastX = down.position.x
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                finished = true
                                if (sliding) {
                                    change.consume()
                                    val m = currentMotion
                                    val target = fingerPos(lastX).roundToInt().coerceIn(0, lastTab)
                                    dragging = false
                                    hover = target
                                    aim = target.toFloat()
                                    scope.launch {
                                        // A little wobble as it lands (none with Reduced motion).
                                        pos.animateTo(target.toFloat(), m.spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
                                    }
                                    scope.launch { lift.animateTo(0f, m.spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium)) }
                                    if (target != currentSelected) {
                                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        currentSelect(target)
                                    }
                                } else if (!change.isConsumed) {
                                    val index = indexAt(change.position.x)
                                    if (index != currentSelected) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    currentSelect(index)
                                }
                                break
                            }
                            lastX = change.position.x
                            if (!sliding) {
                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                if (abs(dy) > slop && abs(dy) > abs(dx)) {
                                    // A vertical swipe, not ours (and not a tap either).
                                    finished = true
                                    break
                                }
                                if (abs(dx) > slop) {
                                    sliding = true
                                    dragging = true
                                    hover = currentSelected
                                    if (currentMotion.decorative) {
                                        scope.launch { lift.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium)) }
                                    }
                                }
                            }
                            if (sliding) {
                                change.consume()
                                val f = fingerPos(change.position.x)
                                aim = f
                                val m = currentMotion
                                if (m.decorative) {
                                    // Trails the finger on a spring, which is what stretches it.
                                    scope.launch { pos.animateTo(f, spring(dampingRatio = 0.82f, stiffness = 900f)) }
                                } else {
                                    scope.launch { pos.snapTo(f) }
                                }
                                val now = f.roundToInt().coerceIn(0, lastTab)
                                if (now != hover) {
                                    hover = now
                                    tick()
                                }
                            }
                        }
                    } finally {
                        // Gesture cancelled (another touch took over, or the bar went away):
                        // put the pill back on the current tab.
                        if (sliding && !finished) {
                            dragging = false
                            hover = currentSelected
                            aim = currentSelected.toFloat()
                            scope.launch { pos.animateTo(currentSelected.toFloat(), currentMotion.spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)) }
                            scope.launch { lift.animateTo(0f) }
                        }
                    }
                }
            },
    ) {
        val stretchy = motion.decorative
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(1f / Tabs.size)
                .graphicsLayer {
                    val slot = size.width
                    translationX = slot * pos.value
                    val l = lift.value
                    // Wider (and a touch flatter) the further it trails its target.
                    val lag = if (stretchy) abs(pos.value - aim).coerceAtMost(1f) else 0f
                    scaleX = 1f + lag * 0.22f + l * 0.10f
                    scaleY = 1f - lag * 0.07f + l * 0.10f
                }
                .drawBehind {
                    val l = lift.value
                    val radius = CornerRadius(size.height / 2f)
                    // Held, it turns more see-through, like a lens over the bar.
                    drawRoundRect(pillBrush, cornerRadius = radius, alpha = 1f - 0.28f * l)
                    drawRoundRect(
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.Transparent)),
                        cornerRadius = radius,
                        alpha = 0.35f + 0.65f * l,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
        )
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Tabs.forEachIndexed { index, tab ->
                val isShown = index == shown
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics(mergeDescendants = true) {
                            role = Role.Tab
                            selected = index == selectedIndex
                            onClick(label = tab.label) { select(index); true }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    NavItem(tab, isShown)
                }
            }
        }
    }
}

@Composable
private fun NavItem(tab: Tab, selected: Boolean) {
    val motion = LocalMotion.current
    val content by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        motion.tween(250), label = "navFg",
    )
    // The icon hops when its tab gets picked.
    val hop = remember { Animatable(0f) }
    LaunchedEffect(selected) {
        if (selected && motion.decorative) {
            hop.snapTo(1f)
            hop.animateTo(0f, spring(dampingRatio = 0.35f, stiffness = Spring.StiffnessMediumLow))
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (selected) tab.selected else tab.unselected,
            tab.label,
            tint = content,
            modifier = Modifier
                .size(23.dp)
                .graphicsLayer {
                    val h = hop.value
                    translationY = -h * 5.dp.toPx()
                    scaleX = 1f + h * 0.15f
                    scaleY = 1f + h * 0.15f
                },
        )
        AnimatedVisibility(
            visible = selected,
            enter = expandHorizontally(motion.spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)) + fadeIn(motion.tween(200, delay = 60)),
            exit = shrinkHorizontally(motion.tween(180)) + fadeOut(motion.tween(120)),
        ) {
            Text(
                tab.label,
                style = MaterialTheme.typography.labelLarge,
                color = content,
                maxLines = 1,
                modifier = Modifier.padding(start = 7.dp),
            )
        }
    }
}
