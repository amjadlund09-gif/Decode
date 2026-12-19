package com.decode.app.ui.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost as ComposeNavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.decode.app.ui.screens.about.AboutScreen
import com.decode.app.ui.screens.editor.EditorScreen
import com.decode.app.ui.screens.elf.ElfAnalyzerScreen
import com.decode.app.ui.screens.home.HomeScreen
import com.decode.app.ui.screens.project.ProjectScreen
import com.decode.app.ui.screens.tools.ToolsScreen

object Routes {
    const val HOME = "home"
    const val EDITOR = "editor/{filePath}"
    const val TOOLS = "tools"
    const val ELF = "elf/{sourcePath}"
    const val PROJECT = "project/{projectId}"
    const val ABOUT = "about"

    fun editor(filePath: String) = "editor/${Uri.encode(filePath)}"
    fun elf(sourcePath: String) = "elf/${Uri.encode(sourcePath)}"
    fun project(projectId: String) = "project/${Uri.encode(projectId)}"
}

@Composable
fun AppNavHost(modifier: Modifier = Modifier) {
    val navController = rememberNavController()

    ComposeNavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier
    ) {
        composable(Routes.HOME) {
            HomeScreen(
                onOpenProject = { projectId ->
                    navController.navigate(Routes.project(projectId))
                },
                onOpenEditor = { filePath ->
                    navController.navigate(Routes.editor(filePath))
                },
                onOpenTools = {
                    navController.navigate(Routes.TOOLS)
                },
                onOpenAbout = {
                    navController.navigate(Routes.ABOUT)
                }
            )
        }

        composable(
            route = Routes.EDITOR,
            arguments = listOf(navArgument("filePath") { type = NavType.StringType })
        ) { backStackEntry ->
            val encodedPath = backStackEntry.arguments?.getString("filePath") ?: ""
            val filePath = Uri.decode(encodedPath)
            EditorScreen(
                filePath = filePath,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(Routes.TOOLS) {
            ToolsScreen(
                onNavigateBack = { navController.popBackStack() },
                onOpenEditor = { filePath ->
                    navController.navigate(Routes.editor(filePath))
                },
                onOpenElfAnalyzer = { sourcePath ->
                    navController.navigate(Routes.elf(sourcePath))
                }
            )
        }

        composable(
            route = Routes.ELF,
            arguments = listOf(navArgument("sourcePath") { type = NavType.StringType })
        ) { backStackEntry ->
            val encodedPath = backStackEntry.arguments?.getString("sourcePath") ?: ""
            ElfAnalyzerScreen(
                sourcePath = Uri.decode(encodedPath),
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.PROJECT,
            arguments = listOf(navArgument("projectId") { type = NavType.StringType })
        ) { backStackEntry ->
            val encodedId = backStackEntry.arguments?.getString("projectId") ?: ""
            val projectId = Uri.decode(encodedId)
            ProjectScreen(
                projectId = projectId,
                onNavigateBack = { navController.popBackStack() },
                onOpenEditor = { filePath ->
                    navController.navigate(Routes.editor(filePath))
                }
            )
        }

        composable(Routes.ABOUT) {
            AboutScreen(
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
}
