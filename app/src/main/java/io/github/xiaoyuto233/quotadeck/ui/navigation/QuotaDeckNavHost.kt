package io.github.xiaoyuto233.quotadeck.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.xiaoyuto233.quotadeck.ui.account.AccountEditorScreen
import io.github.xiaoyuto233.quotadeck.ui.dashboard.DashboardScreen
import io.github.xiaoyuto233.quotadeck.ui.settings.SettingsScreen

private object Routes {
    const val DASHBOARD = "dashboard"
    const val ADD_ACCOUNT = "account/add"
    const val EDIT_ACCOUNT = "account/edit/{accountId}"
    const val SETTINGS = "settings"

    fun editAccount(accountId: String) = "account/edit/$accountId"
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
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.ADD_ACCOUNT) {
            AccountEditorScreen(onBack = { navController.popBackStack() })
        }
        composable(
            route = Routes.EDIT_ACCOUNT,
            arguments = listOf(navArgument("accountId") { type = NavType.StringType }),
        ) {
            AccountEditorScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
    }
}
