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
import com.receiptdesigner.printer.receiptIsOut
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

    /** Prints a receipt, or the test page if there is no [receiptNo]. False if a job is already running. */
    fun print(bitmap: MonoBitmap, copies: Int, settings: PrinterSettings, receiptNo: String? = null): Boolean {
        val label = if (receiptNo == null) getString(R.string.screens_test_page) else getString(R.string.screens_receipt_number, receiptNo)
        return printer.print(bitmap, copies, settings.endFeed, settings.autoCut, label, settings.address) { BluetoothTransport(this, settings.address) }
    }

    /** Moves paper until `printer.stopFeeding()`. False if the printer is in use. */
    fun feedPaper(address: String): Boolean =
        printer.feed(getString(R.string.screens_feed_label), address) { BluetoothTransport(this, address) }

    /** Connects now, so that feeding starts at once. Until `printer.release()`. */
    fun preparePrinter(address: String) = printer.prepare(address) { BluetoothTransport(this, address) }

    /**
     * Prints a new receipt. Once the first copy was sent, the receipt goes into history and its number is
     * used up, even if a later copy fails; the draft is cleared at the end. Reprints use [print] alone.
     */
    fun printReceipt(template: Template, data: ReceiptData, bitmap: MonoBitmap, copies: Int, settings: PrinterSettings): Boolean {
        if (!print(bitmap, copies, settings, data.receiptNo)) return false
        scope.launch {
            if (printer.state.first { it !is PrintState.Sending || it.receiptIsOut }.receiptIsOut) {
                try {
                    repository.advanceReceiptNo()
                    repository.addHistory(template, data, System.currentTimeMillis())
                    printer.state.first { it !is PrintState.Sending }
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
