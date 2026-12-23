package com.receiptdesigner

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteException
import android.util.Log
import android.widget.Toast
import com.receiptdesigner.model.ReceiptData
import com.receiptdesigner.model.Template
import com.receiptdesigner.printer.BluetoothTransport
import com.receiptdesigner.printer.PrintService
import com.receiptdesigner.printer.PrintState
import com.receiptdesigner.render.MonoBitmap
import com.receiptdesigner.render.Renderer
import com.receiptdesigner.storage.AppDatabase
import com.receiptdesigner.storage.PrinterSettings
import com.receiptdesigner.storage.Repository
import com.receiptdesigner.storage.RoomRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class App : Application() {
    /** For work that must finish even if its screen is closed, such as autosave and history. */
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e("App", "Background work failed", e) },
    )
    val repository: Repository by lazy { RoomRepository(AppDatabase.open(this)) }
    val renderer by lazy { Renderer(assets) }
    val printer = PrintService()

    override fun onCreate() {
        super.onCreate()
        scope.launch { repository.seedStarters() }
    }

    /** Prints any image, such as the test pattern. False if a job is already running. */
    fun print(bitmap: MonoBitmap, copies: Int, settings: PrinterSettings): Boolean =
        printer.print(bitmap, copies, settings.endFeed, settings.autoCut) { BluetoothTransport(this, settings.address) }

    /**
     * Prints a new receipt. Once it was sent, it goes into history, its draft is cleared and the
     * receipt number moves on. Reprints use [print], which does none of that.
     */
    fun printReceipt(template: Template, data: ReceiptData, bitmap: MonoBitmap, copies: Int, settings: PrinterSettings): Boolean {
        if (!print(bitmap, copies, settings)) return false
        scope.launch {
            if (printer.state.first { it !is PrintState.Sending } is PrintState.Sent) {
                try {
                    repository.advanceReceiptNo()
                    repository.addHistory(template, data, System.currentTimeMillis())
                    repository.clearDraft(template.id)
                } catch (e: SQLiteException) {
                    Log.e("App", "Sent receipt was not recorded", e)
                    withContext(Dispatchers.Main) { Toast.makeText(this@App, R.string.not_recorded, Toast.LENGTH_LONG).show() }
                }
            }
        }
        return true
    }
}

val Context.app: App get() = applicationContext as App
