package com.receiptdesigner.ui.screens

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.receiptdesigner.App
import com.receiptdesigner.R
import com.receiptdesigner.app
import com.receiptdesigner.printer.PairedPrinters
import com.receiptdesigner.printer.PrintState
import com.receiptdesigner.printer.busy
import com.receiptdesigner.printer.pairedPrinters
import com.receiptdesigner.printer.testPattern
import com.receiptdesigner.render.MonoBitmap
import com.receiptdesigner.storage.PrinterSettings
import com.receiptdesigner.storage.Repository
import com.receiptdesigner.ui.ReceiptImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_TEAR_GAP_MM = 50

class PrinterViewModel(private val app: App, private val repo: Repository = app.repository) : ViewModel() {
    /** Null until loaded. */
    var settings by mutableStateOf<PrinterSettings?>(null)
        private set
    var paired by mutableStateOf<PairedPrinters?>(null)
        private set
    var pattern by mutableStateOf<MonoBitmap?>(null)
        private set
    var message by mutableStateOf<UiText?>(null)

    /** The permission prompt was closed without a yes. */
    var denied by mutableStateOf(false)

    /** Android gives no reason to ask again, so it may not show its prompt any more. */
    var blocked by mutableStateOf(false)
    private var writing: Job? = null

    init {
        viewModelScope.launch {
            try {
                settings = repo.printerSettings.first().also { draw(it.paperWidth) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = UiText(R.string.screens_load_failed, e.message.orEmpty())
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            paired = withContext(Dispatchers.IO) { pairedPrinters(app) }
            if (paired != PairedPrinters.NoPermission) denied = false
        }
    }

    fun change(new: PrinterSettings) {
        val old = settings
        settings = new
        if (new.paperWidth != old?.paperWidth) draw(new.paperWidth)
        val before = writing
        writing = app.scope.launch {
            before?.join()
            try {
                repo.savePrinterSettings(new)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { message = UiText(R.string.screens_save_failed, e.message.orEmpty()) }
            }
        }
    }

    private var drawing: Job? = null

    private fun draw(width: Int) {
        pattern = null
        drawing?.cancel()
        drawing = viewModelScope.launch { pattern = withContext(Dispatchers.Default) { testPattern(width) } }
    }

    override fun onCleared() = app.printer.dismiss()
}

@Composable
fun PrinterScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val vm = viewModel<PrinterViewModel>(factory = viewModelFactory { initializer { PrinterViewModel(app) } })
    val state by app.printer.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    snackbar.Show(vm.message) { vm.message = null }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    BluetoothChanges(vm::refresh)

    ScreenScaffold(
        title = stringResource(R.string.screens_printer),
        onBack = onBack,
        snackbar = snackbar,
        bottom = printStatusBar(state, app.printer.label, app.printer::dismiss, null),
    ) { padding ->
        val settings = vm.settings
        if (settings == null) {
            Loading(Modifier.padding(padding))
            return@ScreenScaffold
        }
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            Devices(vm, settings)
            Heading(R.string.screens_paper_width)
            PaperWidthChoice(settings.paperWidth) { width ->
                if (width != null) vm.change(vm.settings!!.copy(paperWidth = width))
            }
            Heading(R.string.screens_after_receipt)
            TearGap(settings.tearGapMm) { vm.change(vm.settings!!.copy(tearGapMm = it)) }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(settings.autoCut, role = Role.Switch) { vm.change(vm.settings!!.copy(autoCut = it)) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text(stringResource(R.string.screens_auto_cut))
                    Help(R.string.screens_auto_cut_help)
                }
                Switch(settings.autoCut, onCheckedChange = null)
            }
            TestPrint(vm, settings, state)
        }
    }
}

/** Bluetooth can be switched on, or a printer paired, without this screen ever pausing. */
@Composable
private fun BluetoothChanges(onChange: () -> Unit) {
    val context = LocalContext.current
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onChange()
        }
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        // Exported, or the Bluetooth app cannot reach it. Only the system may send these two actions.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
}

@Composable
private fun Heading(@StringRes text: Int) = Text(
    stringResource(text),
    Modifier.padding(top = 16.dp).semantics { heading() },
    style = MaterialTheme.typography.titleMedium,
)

@Composable
private fun Help(@StringRes text: Int) = Text(
    stringResource(text),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun Devices(vm: PrinterViewModel, settings: PrinterSettings) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    fun open(intent: Intent) = try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        vm.message = UiText(R.string.screens_no_settings)
    }
    val bluetoothSettings = { open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        vm.denied = !granted
        vm.blocked = activity?.shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT) == false
        vm.refresh()
    }
    val enable = rememberLauncherForActivityResult(StartActivityForResult()) { vm.refresh() }

    Heading(R.string.screens_paired_devices)
    when (val paired = vm.paired) {
        null -> Unit
        PairedPrinters.NoAdapter -> Text(stringResource(R.string.screens_no_bluetooth))
        PairedPrinters.NoPermission -> {
            Text(stringResource(if (vm.denied) R.string.screens_permission_denied else R.string.screens_permission_reason))
            Button(onClick = { permission.launch(Manifest.permission.BLUETOOTH_CONNECT) }) {
                Text(stringResource(if (vm.denied) R.string.screens_try_again else R.string.screens_allow_bluetooth))
            }
            // Android says the same when its first prompt was only swiped away, so "Try again" stays.
            if (vm.denied && vm.blocked) {
                Help(R.string.screens_permission_blocked)
                OutlinedButton(onClick = {
                    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }) { Text(stringResource(R.string.screens_app_settings)) }
            }
        }
        PairedPrinters.BluetoothOff -> {
            Text(stringResource(R.string.screens_bluetooth_off))
            Button(onClick = {
                try {
                    enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                } catch (_: ActivityNotFoundException) {
                    bluetoothSettings()
                } catch (_: SecurityException) { // the permission was taken away a moment ago
                    bluetoothSettings()
                }
            }) { Text(stringResource(R.string.screens_turn_on_bluetooth)) }
        }
        is PairedPrinters.Found -> {
            if (paired.printers.isEmpty()) Text(stringResource(R.string.screens_none_paired))
            else Help(R.string.screens_choose_printer_help)
            for (printer in paired.printers) {
                RadioRow(printer.name, selected = printer.address == settings.address) {
                    vm.change(vm.settings!!.copy(address = printer.address, name = printer.name))
                }
            }
            if (settings.address.isNotEmpty() && paired.printers.none { it.address == settings.address }) Text(
                stringResource(R.string.screens_not_paired_any_more, settings.name),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
    if (vm.paired != PairedPrinters.NoAdapter) {
        Text(
            stringResource(R.string.screens_pairing_title),
            Modifier.padding(top = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
        )
        Help(R.string.screens_pairing_steps)
        OutlinedButton(onClick = bluetoothSettings) { Text(stringResource(R.string.screens_open_bluetooth_settings)) }
    }
}

@Composable
private fun TearGap(initial: Int, onGap: (Int) -> Unit) {
    var typed by rememberSaveable { mutableStateOf(initial.toString()) }
    /** What a refused number goes back to, instead of keeping its first digits. */
    var accepted by rememberSaveable { mutableStateOf(initial) }
    val mm = typed.toIntOrNull()?.takeIf { it in 0..MAX_TEAR_GAP_MM }
    OutlinedTextField(
        value = typed,
        onValueChange = { new ->
            typed = digits(new).take(2)
            onGap(typed.toIntOrNull()?.takeIf { it in 0..MAX_TEAR_GAP_MM } ?: accepted)
        },
        label = { Text(stringResource(R.string.screens_tear_gap)) },
        supportingText = {
            Text(
                if (mm == null) stringResource(R.string.screens_tear_gap_error, MAX_TEAR_GAP_MM)
                else stringResource(R.string.screens_tear_gap_help),
            )
        },
        isError = mm == null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused && mm != null) accepted = mm },
    )
}

@Composable
private fun TestPrint(vm: PrinterViewModel, settings: PrinterSettings, state: PrintState) {
    val app = LocalContext.current.app
    val pattern = vm.pattern
    Heading(R.string.screens_test_print)
    if (settings.address.isEmpty()) Text(stringResource(R.string.screens_block_no_printer), color = MaterialTheme.colorScheme.error)
    Button(
        onClick = { app.print(pattern!!, 1, settings) },
        enabled = pattern != null && settings.address.isNotEmpty() && !state.busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text(stringResource(R.string.screens_print_test)) }
    FeedButton(state, settings.address)
    Help(R.string.screens_feed_help)
    Text(stringResource(R.string.screens_test_intro))
    if (pattern != null) ReceiptImage(pattern, Modifier.widthIn(max = 420.dp).fillMaxWidth())
    Text(stringResource(R.string.screens_test_edges))
    Text(stringResource(R.string.screens_test_ruler, settings.paperWidth))
    Text(stringResource(R.string.screens_test_lines))
    Text(stringResource(R.string.screens_test_margins))
}
