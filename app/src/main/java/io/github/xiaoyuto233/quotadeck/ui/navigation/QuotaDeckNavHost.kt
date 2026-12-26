package io.github.xiaoyuto233.quotadeck.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.xiaoyuto233.quotadeck.ui.account.AccountEditorScreen
import io.github.xiaoyuto233.quotadeck.ui.dashboard.DashboardScreen
import io.github.xiaoyuto233.quotadeck.ui.script.ScriptEditorScreen
import io.github.xiaoyuto233.quotadeck.ui.script.ScriptListScreen
import io.github.xiaoyuto233.quotadeck.ui.settings.SettingsScreen

private object Routes {
    const val DASHBOARD = "dashboard"
    const val ADD_ACCOUNT = "account/add"
    const val EDIT_ACCOUNT = "account/edit/{accountId}"
    const val SCRIPTS = "scripts"
    const val ADD_SCRIPT = "script/add"
    const val EDIT_SCRIPT = "script/edit/{scriptId}"
    const val SETTINGS = "settings"

    fun editAccount(accountId: String) = "account/edit/$accountId"
    fun editScript(scriptId: String) = "script/edit/$scriptId"
}

@Composable
fun QuotaDeckNavHost() {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = Routes.DASHBOARD,
    ) {
        composable(Routes.DASHBOARD) {
            DashboardScreen(
                onAddAccount = { navController.navigate(Routes.ADD_ACCOUNT) },
                onEditAccount = { accountId -> navController.navigate(Routes.editAccount(accountId)) },
                onOpenScripts = { navController.navigate(Routes.SCRIPTS) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.ADD_ACCOUNT) {
            AccountEditorScreen(
                onBack = { navController.popBackStack() },
                onOpenScripts = { navController.navigate(Routes.SCRIPTS) },
            )
        }
        composable(
            route = Routes.EDIT_ACCOUNT,
            arguments = listOf(navArgument("accountId") { type = NavType.StringType }),
        ) {
            AccountEditorScreen(
                onBack = { navController.popBackStack() },
                onOpenScripts = { navController.navigate(Routes.SCRIPTS) },
            )
        }
        composable(Routes.SCRIPTS) {
            ScriptListScreen(
                onBack = { navController.popBackStack() },
                onAddScript = { navController.navigate(Routes.ADD_SCRIPT) },
                onEditScript = { scriptId -> navController.navigate(Routes.editScript(scriptId)) },
            )
        }
        composable(Routes.ADD_SCRIPT) {
            ScriptEditorScreen(onBack = { navController.popBackStack() })
        }
        composable(
            route = Routes.EDIT_SCRIPT,
            arguments = listOf(navArgument("scriptId") { type = NavType.StringType }),
        ) {
            ScriptEditorScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
    }
}
