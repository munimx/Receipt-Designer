package com.receiptdesigner.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.receiptdesigner.ui.editor.EditorScreen
import com.receiptdesigner.ui.screens.FillScreen
import com.receiptdesigner.ui.screens.HistoryScreen
import com.receiptdesigner.ui.screens.PrinterScreen
import com.receiptdesigner.ui.screens.ReprintScreen
import com.receiptdesigner.ui.screens.TemplateListScreen

@Composable
fun AppNavigation() {
    val nav = rememberNavController()
    // Ignoring taps during a transition stops a double tap from opening or closing two screens.
    fun NavBackStackEntry.go(route: String) { if (lifecycle.currentState == Lifecycle.State.RESUMED) nav.navigate(route) }
    fun NavBackStackEntry.back() { if (lifecycle.currentState == Lifecycle.State.RESUMED) nav.popBackStack() }

    NavHost(nav, startDestination = "templates") {
        composable("templates") { entry ->
            TemplateListScreen(
                onEdit = { entry.go("editor/$it") },
                onFill = { entry.go("fill/$it") },
                onHistory = { entry.go("history") },
                onPrinter = { entry.go("printer") },
            )
        }
        composable("editor/{id}") { entry ->
            val id = entry.arguments!!.getString("id")!!
            EditorScreen(id, onBack = { entry.back() }, onFill = { entry.go("fill/$id") })
        }
        composable("fill/{id}") { entry ->
            FillScreen(entry.arguments!!.getString("id")!!, onBack = { entry.back() }, onPrinter = { entry.go("printer") })
        }
        composable("history") { entry ->
            HistoryScreen(onBack = { entry.back() }, onOpen = { entry.go("reprint/$it") })
        }
        composable("reprint/{id}") { entry ->
            ReprintScreen(entry.arguments!!.getString("id")!!.toLong(), onBack = { entry.back() }, onPrinter = { entry.go("printer") })
        }
        composable("printer") { entry -> PrinterScreen(onBack = { entry.back() }) }
    }
}
