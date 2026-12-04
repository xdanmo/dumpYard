package io.github.xdanmo.dumpyard.ui.navigation

import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.xdanmo.dumpyard.library.LibraryViewModel
import io.github.xdanmo.dumpyard.queue.IntakeEnqueueResult
import io.github.xdanmo.dumpyard.search.SearchState
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.ui.ask.AskScreen
import io.github.xdanmo.dumpyard.ui.home.HomeScreen
import io.github.xdanmo.dumpyard.ui.settings.SettingsScreen
import io.github.xdanmo.dumpyard.ui.setup.SetupScreen
import io.github.xdanmo.dumpyard.ui.theme.LocalReducedMotion
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

private object Routes {
    const val SETUP = "setup"
    const val REPLACE_KEY = "replace_key"
    const val HOME = "home"
    const val ASK_BASE = "ask"
    const val ASK_PATTERN = "ask?prompt={prompt}"
    const val SETTINGS = "settings"

    fun ask(prompt: String? = null): String = if (prompt.isNullOrBlank()) {
        ASK_BASE
    } else {
        "$ASK_BASE?prompt=${Uri.encode(prompt.trim())}"
    }
}

@Composable
fun DumpYardNavHost(
    preferences: AppPreferences = koinInject(),
    libraryViewModel: LibraryViewModel = koinViewModel(),
    externalOpenClipId: String? = null,
    onConsumedExternalClip: () -> Unit = {},
    externalOpenFailedFilter: Boolean = false,
    onConsumedExternalFailedFilter: () -> Unit = {},
) {
    val navController = rememberNavController()
    val clips by libraryViewModel.clips.collectAsState()
    val searchState by libraryViewModel.searchState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val reducedMotion = LocalReducedMotion.current
    val startDestination = remember {
        if (preferences.hasKey.value) Routes.HOME else Routes.SETUP
    }
    var pendingOpenClipId by remember { mutableStateOf<String?>(null) }
    var pendingFailedFilter by remember { mutableStateOf(false) }

    LaunchedEffect(externalOpenClipId) {
        if (externalOpenClipId != null) {
            if (preferences.hasKey.value) {
                navController.popBackStack(Routes.HOME, inclusive = false)
                pendingOpenClipId = externalOpenClipId
            }
            onConsumedExternalClip()
        }
    }

    LaunchedEffect(externalOpenFailedFilter) {
        if (externalOpenFailedFilter) {
            if (preferences.hasKey.value) {
                navController.popBackStack(Routes.HOME, inclusive = false)
                pendingFailedFilter = true
            }
            onConsumedExternalFailedFilter()
        }
    }

    LaunchedEffect(Unit) {
        libraryViewModel.similarClipEvents.collect { (matchedId, matchedTitle) ->
            snackbarHostState.currentSnackbarData?.dismiss()
            val res = snackbarHostState.showSnackbar(
                message = "Looks similar to \"$matchedTitle\"",
                actionLabel = "Open",
                duration = SnackbarDuration.Short,
            )
            if (res == SnackbarResult.ActionPerformed && preferences.hasKey.value) {
                navController.popBackStack(Routes.HOME, inclusive = false)
                pendingOpenClipId = matchedId
            }
        }
    }

    val popBackSafe: () -> Unit = {
        val current = navController.currentBackStackEntry
        if (current?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true &&
            navController.previousBackStackEntry != null
        ) {
            navController.popBackStack()
        }
    }

    val slideSpec = remember {
        spring<IntOffset>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        )
    }

    val removeClipWithUndo: (io.github.xdanmo.dumpyard.library.SavedClip) -> Unit = { removed ->
        libraryViewModel.removeClip(removed)
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val res = snackbarHostState.showSnackbar(
                message = "Removed \"${removed.title}\"",
                actionLabel = "Undo",
                duration = SnackbarDuration.Short,
            )
            if (res == SnackbarResult.ActionPerformed) {
                libraryViewModel.restoreLastRemoved()
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = {
            if (reducedMotion) {
                fadeIn(tween(150))
            } else {
                slideIntoContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                    animationSpec = slideSpec,
                ) + fadeIn(tween(180))
            }
        },
        exitTransition = {
            fadeOut(tween(150))
        },
        popEnterTransition = {
            if (reducedMotion) fadeIn(tween(150)) else fadeIn(tween(180))
        },
        popExitTransition = {
            if (reducedMotion) {
                fadeOut(tween(150))
            } else {
                slideOutOfContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                    animationSpec = slideSpec,
                ) + fadeOut(tween(150))
            }
        },
    ) {
        composable(Routes.SETUP) {
            SetupScreen(
                isReplaceMode = false,
                onCompleted = {
                    navController.navigate(Routes.HOME) {
                        popUpTo(Routes.SETUP) { inclusive = true }
                    }
                },
            )
        }
        composable(Routes.REPLACE_KEY) {
            SetupScreen(
                isReplaceMode = true,
                onCompleted = popBackSafe,
                onCancelReplace = popBackSafe,
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                clips = clips,
                snackbarHostState = snackbarHostState,
                pendingOpenClipId = pendingOpenClipId,
                onConsumedOpenClip = { pendingOpenClipId = null },
                pendingOpenFailedFilter = pendingFailedFilter,
                onConsumedFailedFilter = { pendingFailedFilter = false },
                searchState = searchState,
                onSearchQueryChanged = libraryViewModel::updateHybridSearch,
                findSimilarClips = libraryViewModel::findSimilarClips,
                onOpenSettings = {
                    navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                },
                onOpenAsk = { prompt ->
                    if (navController.currentDestination?.route?.startsWith(Routes.ASK_BASE) != true) {
                        libraryViewModel.startAskSession()
                    }
                    navController.navigate(Routes.ask(prompt)) { launchSingleTop = true }
                },
                onAddClipLink = { rawUrl ->
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        when (val result = libraryViewModel.addClipLink(rawUrl)) {
                            is IntakeEnqueueResult.Queued -> {
                                val msg = when {
                                    result.offlineSaved -> "Offline — source link saved for retry"
                                    result.waitingWifi -> "Saved — waiting for Wi-Fi"
                                    else -> "Saved — analyzing video with Gemini"
                                }
                                snackbarHostState.showSnackbar(msg)
                            }
                            is IntakeEnqueueResult.Duplicate -> {
                                pendingOpenClipId = result.existingClip.id
                                snackbarHostState.showSnackbar("Already saved — opening existing item")
                            }
                            is IntakeEnqueueResult.Invalid -> {
                                snackbarHostState.showSnackbar(result.reason)
                            }
                        }
                    }
                },
                onRetryClip = { clipId -> libraryViewModel.retryClip(clipId) },
                onRetryAllFailed = { libraryViewModel.retryAllFailed() },
                onReanalyzeClip = { clipId ->
                    libraryViewModel.reanalyzeClip(clipId)
                    scope.launch { snackbarHostState.showSnackbar("Queued for re-analysis") }
                },
                onSaveClipEdits = libraryViewModel::saveClipEdits,
                onRemoveClip = removeClipWithUndo,
            )
        }
        composable(
            route = Routes.ASK_PATTERN,
            arguments = listOf(
                navArgument("prompt") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) { entry ->
            AskScreen(
                clips = clips,
                initialPrompt = entry.arguments?.getString("prompt"),
                onBack = popBackSafe,
                askController = libraryViewModel.askSession,
                snackbarHostState = snackbarHostState,
                findSimilarClips = libraryViewModel::findSimilarClips,
                onRetryClip = libraryViewModel::retryClip,
                onReanalyzeClip = libraryViewModel::reanalyzeClip,
                onSaveClipEdits = libraryViewModel::saveClipEdits,
                onRemoveClip = removeClipWithUndo,
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = popBackSafe,
                onReplaceKey = { navController.navigate(Routes.REPLACE_KEY) },
            )
        }
    }
}
