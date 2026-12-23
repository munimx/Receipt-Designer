package com.receiptdesigner.ui.screens

import androidx.compose.runtime.Composable

@Composable
fun TemplateListScreen(onEdit: (String) -> Unit, onFill: (String) -> Unit, onHistory: () -> Unit, onPrinter: () -> Unit) = Unit

@Composable
fun FillScreen(templateId: String, onBack: () -> Unit, onPrinter: () -> Unit) = Unit

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (Long) -> Unit) = Unit

@Composable
fun ReprintScreen(historyId: Long, onBack: () -> Unit, onPrinter: () -> Unit) = Unit

@Composable
fun PrinterScreen(onBack: () -> Unit) = Unit
