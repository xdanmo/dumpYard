package com.example.dumpyard.ui.navigation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.dumpyard.settings.AppPreferences
import com.example.dumpyard.ui.common.DumpYardWordmark
import com.example.dumpyard.ui.common.SectionCard
import com.example.dumpyard.ui.settings.SettingsScreen
import com.example.dumpyard.ui.setup.SetupScreen
import com.example.dumpyard.ui.theme.BorderHairline
import com.example.dumpyard.ui.theme.Ivory
import com.example.dumpyard.ui.theme.MutedSage
import com.example.dumpyard.ui.theme.Obsidian
import com.example.dumpyard.ui.theme.Phosphor
import com.example.dumpyard.ui.theme.SubtleText
import org.koin.compose.koinInject

private enum class AppRoute(val route: String, val label: String) {
    SETUP("setup", "SETUP"),
    REPLACE_KEY("replace_key", "REPLACE"),
    LIBRARY("library", "LIBRARY"),
    ASK("ask", "ASK"),
    SETTINGS("settings", "SETTINGS"),
}

private val mainTabs = listOf(AppRoute.LIBRARY, AppRoute.ASK, AppRoute.SETTINGS)

@Composable
fun DumpYardNavHost(
    preferences: AppPreferences = koinInject(),
) {
    val navController = rememberNavController()
    val maskedKey by preferences.maskedKeyTail.collectAsState()
    val modelName by preferences.modelName.collectAsState()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    val startDestination = remember {
        if (preferences.hasKey.value) AppRoute.LIBRARY.route else AppRoute.SETUP.route
    }
    val showBottomBar = currentRoute in mainTabs.map { it.route }

    Scaffold(
        containerColor = Obsidian,
        bottomBar = {
            if (showBottomBar) {
                Column {
                    HorizontalDivider(color = BorderHairline)
                    NavigationBar(containerColor = Obsidian, tonalElevation = 0.dp) {
                        mainTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    TabGlyph(
                                        tab = tab,
                                        tint = if (selected) Phosphor else MutedSage,
                                    )
                                },
                                label = {
                                    Text(
                                        text = tab.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        color = if (selected) Phosphor else MutedSage,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    indicatorColor = Color.Transparent,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(AppRoute.SETUP.route) {
                SetupScreen(
                    isReplaceMode = false,
                    onCompleted = {
                        navController.navigate(AppRoute.LIBRARY.route) {
                            popUpTo(AppRoute.SETUP.route) { inclusive = true }
                        }
                    },
                )
            }
            composable(AppRoute.REPLACE_KEY.route) {
                SetupScreen(
                    isReplaceMode = true,
                    onCompleted = { navController.popBackStack() },
                    onCancelReplace = { navController.popBackStack() },
                )
            }
            composable(AppRoute.LIBRARY.route) {
                PhaseOneSkeletonScreen(
                    eyebrow = "PHASE 1 · READY",
                    title = "Archive foundation ready",
                    body = "Keystore vault is unlocked and verified. Link capture, yt-dlp metadata, and Gemini extraction arrive in Phases 2–4.",
                    maskedKey = maskedKey,
                    modelName = modelName,
                )
            }
            composable(AppRoute.ASK.route) {
                PhaseOneSkeletonScreen(
                    eyebrow = "ASK YOUR LIBRARY",
                    title = "Retrieval opens in Phase 5",
                    body = "Once Reels and Shorts are saved and indexed locally with FTS5 and embeddings, you can search and ask questions here.",
                    maskedKey = maskedKey,
                    modelName = modelName,
                )
            }
            composable(AppRoute.SETTINGS.route) {
                SettingsScreen(
                    onReplaceKey = { navController.navigate(AppRoute.REPLACE_KEY.route) },
                )
            }
        }
    }
}

@Composable
private fun PhaseOneSkeletonScreen(
    eyebrow: String,
    title: String,
    body: String,
    maskedKey: String?,
    modelName: String,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Obsidian)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        DumpYardWordmark(fontSize = 22.sp)
        Text(text = eyebrow, style = MaterialTheme.typography.labelSmall, color = Phosphor)
        Text(text = title, style = MaterialTheme.typography.headlineLarge, color = Ivory)
        Text(text = body, color = SubtleText, fontSize = 14.sp, lineHeight = 20.sp)

        SectionCard(label = "ACTIVE CONFIGURATION") {
            Text(
                text = "Key: ${maskedKey ?: "Not set"}",
                color = Ivory,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
            )
            Text(
                text = "Model: $modelName",
                color = MutedSage,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun TabGlyph(tab: AppRoute, tint: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = 1.6.dp.toPx()
        when (tab) {
            AppRoute.LIBRARY -> {
                val cell = size.width * 0.36f
                val gap = size.width - cell
                val r = CornerRadius(2.dp.toPx())
                listOf(
                    Offset(0f, 0f),
                    Offset(gap, 0f),
                    Offset(0f, gap),
                    Offset(gap, gap),
                ).forEach { topLeft ->
                    drawRoundRect(
                        color = tint,
                        topLeft = topLeft,
                        size = Size(cell, cell),
                        cornerRadius = r,
                        style = Stroke(width = stroke),
                    )
                }
            }
            AppRoute.ASK -> {
                val r = size.width * 0.34f
                val c = Offset(r + stroke, r + stroke)
                drawCircle(color = tint, radius = r, center = c, style = Stroke(width = stroke))
                drawLine(
                    color = tint,
                    start = Offset(c.x + r * 0.7f, c.y + r * 0.7f),
                    end = Offset(size.width - stroke, size.height - stroke),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
            AppRoute.SETTINGS -> {
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(
                    color = tint,
                    radius = size.width * 0.22f,
                    center = c,
                    style = Stroke(width = stroke),
                )
                drawCircle(
                    color = tint,
                    radius = size.width * 0.44f,
                    center = c,
                    style = Stroke(width = stroke * 0.8f),
                )
            }
            else -> Unit
        }
    }
}
