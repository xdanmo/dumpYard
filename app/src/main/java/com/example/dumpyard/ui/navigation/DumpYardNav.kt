package com.example.dumpyard.ui.navigation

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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.dumpyard.library.ClipKind
import com.example.dumpyard.library.ClipLinkStatus
import com.example.dumpyard.library.PREVIEW_LIBRARY_CLIPS
import com.example.dumpyard.library.SavedClip
import com.example.dumpyard.library.parseClipLink
import com.example.dumpyard.settings.AppPreferences
import com.example.dumpyard.ui.ask.AskScreen
import com.example.dumpyard.ui.home.HomeScreen
import com.example.dumpyard.ui.search.SearchScreen
import com.example.dumpyard.ui.settings.SettingsScreen
import com.example.dumpyard.ui.setup.SetupScreen
import com.example.dumpyard.ui.theme.LocalReducedMotion
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

private object Routes {
    const val SETUP = "setup"
    const val REPLACE_KEY = "replace_key"
    const val HOME = "home"
    const val SEARCH = "search"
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
) {
    val navController = rememberNavController()
    val clips = remember { mutableStateListOf<SavedClip>().apply { addAll(PREVIEW_LIBRARY_CLIPS) } }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val reducedMotion = LocalReducedMotion.current
    val startDestination = remember {
        if (preferences.hasKey.value) Routes.HOME else Routes.SETUP
    }

    val slideSpec = remember {
        spring<IntOffset>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        )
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
            if (reducedMotion) fadeOut(tween(150)) else fadeOut(tween(150))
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
                onCompleted = { navController.popBackStack() },
                onCancelReplace = { navController.popBackStack() },
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                clips = clips,
                snackbarHostState = snackbarHostState,
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenSearch = { navController.navigate(Routes.SEARCH) },
                onOpenAsk = { prompt -> navController.navigate(Routes.ask(prompt)) },
                onAddClipLink = { rawUrl ->
                    val status = parseClipLink(rawUrl)
                    val kind = (status as? ClipLinkStatus.Ready)?.kind ?: ClipKind.Reel
                    clips.add(
                        index = 0,
                        element = SavedClip(
                            id = "pending-${System.currentTimeMillis()}",
                            title = "Queued ${kind.label}",
                            snippet = "$rawUrl (video download ships in Phase 2)",
                            category = null,
                            kind = kind,
                            timeLabel = "Just now",
                            isAnalyzing = true,
                            isSample = false,
                            sourceUrl = rawUrl,
                        ),
                    )
                    scope.launch {
                        snackbarHostState.showSnackbar("Link queued in preview library")
                    }
                },
                onRemoveClip = { removed ->
                    val idx = clips.indexOf(removed)
                    if (idx >= 0) {
                        clips.removeAt(idx)
                        scope.launch {
                            val res = snackbarHostState.showSnackbar(
                                message = "Removed \"${removed.title}\"",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Short,
                            )
                            if (res == SnackbarResult.ActionPerformed) {
                                clips.add(idx.coerceAtMost(clips.size), removed)
                            }
                        }
                    }
                },
            )
        }
        composable(Routes.SEARCH) {
            SearchScreen(
                clips = clips,
                onBack = { navController.popBackStack() },
                onAskAi = { q -> navController.navigate(Routes.ask(q)) },
                onSelectClip = { clip -> navController.navigate(Routes.ask(clip.title)) },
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
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                clipCount = clips.size,
                onBack = { navController.popBackStack() },
                onReplaceKey = { navController.navigate(Routes.REPLACE_KEY) },
            )
        }
    }
}
