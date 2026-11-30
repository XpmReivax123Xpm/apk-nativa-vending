package com.vending.kiosk.app

import android.content.res.ColorStateList
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.repeatOnLifecycle
import com.vending.kiosk.R
import com.vending.kiosk.app.audio.KioskSound
import com.vending.kiosk.app.audio.KioskSounds
import com.vending.kiosk.app.interaction.BitacoraDispensacionUploader
import com.vending.kiosk.app.interaction.CustomerInteractionMonitor
import com.vending.kiosk.app.ui.catalog.CatalogScreen
import com.vending.kiosk.app.ui.catalog.CatalogUiState
import com.vending.kiosk.app.ui.catalog.CatalogViewModel
import com.vending.kiosk.app.ui.cart.CartUiState
import com.vending.kiosk.app.ui.cart.CartScreen
import com.vending.kiosk.app.ui.cart.CartViewModel
import com.vending.kiosk.app.ui.dispense.DispenseErrorUi
import com.vending.kiosk.app.ui.dispense.DispenseProductSummary
import com.vending.kiosk.app.ui.dispense.DispenseScreen
import com.vending.kiosk.app.ui.dispense.DispenseSurface
import com.vending.kiosk.app.ui.dispense.DispenseUiState
import com.vending.kiosk.app.ui.dispense.DispenseViewModel
import com.vending.kiosk.app.ui.dispense.ManualRetryUiState
import com.vending.kiosk.app.ui.idle.IdleController
import com.vending.kiosk.app.ui.idle.IdleVideoOverlayView
import com.vending.kiosk.app.ui.monitoring.MonitoringViewerController
import com.vending.kiosk.app.ui.payment.PaymentEvent
import com.vending.kiosk.app.ui.payment.PaymentScreen
import com.vending.kiosk.app.ui.payment.PaymentStep
import com.vending.kiosk.app.ui.payment.PaymentTerminalResult
import com.vending.kiosk.app.ui.payment.PaymentUiState
import com.vending.kiosk.app.ui.payment.PaymentViewModel
import com.vending.kiosk.app.data.backend.HttpVendingBackendGateway
import com.vending.kiosk.app.data.backend.DispenseStatusUploader
import com.vending.kiosk.app.data.backend.MachineAuthGateway
import com.vending.kiosk.app.data.backend.MachineLoginResult
import com.vending.kiosk.app.data.backend.AdminAccessGateway
import com.vending.kiosk.app.data.backend.AdminAccessResult
import com.vending.kiosk.app.data.images.CatalogImageCache
import com.vending.kiosk.app.data.session.AuthSessionManager
import com.vending.kiosk.app.device.Registro
import com.vending.kiosk.app.mqtt.MaquinaMqttService
import com.vending.kiosk.app.mqtt.MqttCommandBus
import com.vending.kiosk.app.domain.cart.CartItem
import com.vending.kiosk.app.domain.cart.CartUseCase
import androidx.compose.ui.platform.ComposeView
import com.vending.kiosk.integration.backend.models.CreateOrderQrResponse
import com.vending.kiosk.integration.backend.models.DispenseStatusRequest as BackendDispenseStatusRequest
import com.vending.kiosk.integration.serial.runtime.CommandSet
import com.vending.kiosk.integration.serial.runtime.HexUtil
import com.vending.kiosk.integration.serial.runtime.SerialManager
import com.vending.kiosk.integration.serial.runtime.VendingFlowController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class KioskCatalogActivity : AppCompatActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var screenRootView: View
    private lateinit var catalogComposeHost: ComposeView
    private lateinit var catalogViewModel: CatalogViewModel
    private lateinit var cartViewModel: CartViewModel
    private lateinit var paymentViewModel: PaymentViewModel
    private lateinit var dispenseViewModel: DispenseViewModel
    private var catalogComposeState by mutableStateOf(CatalogUiState())
    private var cartComposeState by mutableStateOf(CartUiState())
    private var paymentComposeState by mutableStateOf(PaymentUiState())
    private var dispenseComposeState by mutableStateOf(DispenseUiState())
    private var hasSavedRawBitacora by mutableStateOf(false)
    private var screenInitialized = false
    private var cartTimeoutTimer: CountDownTimer? = null
    private var paymentTimeoutTimer: CountDownTimer? = null
    private var cartModalShown = false
    private var paymentModalShown = false
    private var dispenseModalShown = false
    private var paymentTimeoutStep: PaymentStep? = null
    private var paidOrderHandledId: Int? = null
    private var catalogLoadInProgress = false
    private var sessionLostHandled = false
    private var machineOutOfServiceShown = false
    private var btnKioskBackToMain: Button? = null
    private var btnKioskViewLogs: Button? = null
    private var btnKioskViewBitacora: Button? = null
    private var btnKioskViewRawBitacora: Button? = null
    private var btnDisableAutoResumeKiosk: Button? = null
    private var kioskUnlockedByPin = false

    private val authSessionManager by lazy { AuthSessionManager(this) }
    private val vendingBackendGateway by lazy { HttpVendingBackendGateway(authSessionManager) }
    private var machineId: Int = 0
    private var machineCode: String = ""
    private var authHeader: String = ""
    private val catalogImageCache by lazy { CatalogImageCache(this) }

    private val serial = SerialManager()
    private lateinit var vendFlow: VendingFlowController
    private var dispensingQueue: List<DispenseQueueItem> = emptyList()
    private var dispensingCursor = 0
    private var dispensingInProgress = false
    private var avisoEstadoPendiente = false
    private var clearCartOnDispenseFinish = false
    private var activeDispensePedidoId = 0

    /**
     * La venta cerro pero el reporte COMPLETADO todavia no llego al backend. La maquina no descuenta
     * stock por su cuenta, asi que hasta que ese reporte viaje el planograma sigue trayendo la unidad:
     * el catalogo se pide cuando la cola de reportes quede vacia, no antes.
     */
    private var catalogReloadAwaitingDispenseReport = false
    private val dispenseStatusRetryHandler = Handler(Looper.getMainLooper())
    private var dispenseStatusRetryRunnable: Runnable? = null
    private var dispenseStatusRetryDelayMs = DISPENSE_STATUS_RETRY_MIN_MS
    private var lastMachineSessionRenewalMs = 0L
    private val dispenseSuccessTimerHandler = Handler(Looper.getMainLooper())
    private var dispenseSuccessTimerRunnable: Runnable? = null
    private val anomalyTimerHandler = Handler(Looper.getMainLooper())
    private var anomalyTimerRunnable: Runnable? = null
    private var anomalySecondsLeft = 0
    private val monitoringViewerController = MonitoringViewerController(this)
    private var idleVideoOverlayView: IdleVideoOverlayView? = null
    private var sounds: KioskSounds? = null
    private var kioskLocked = false
    private val unlockHoldHandler = Handler(Looper.getMainLooper())
    private var unlockHoldTriggered = false
    private val idleIoHandler = Handler(Looper.getMainLooper())
    private var idleIoPollingActive = false
    private val idleController = IdleController(::enterIdle)

    private val serialListener = object : SerialManager.Listener {
        override fun onRx(data: ByteArray, size: Int) {
            val rx = HexUtil.bytesToHex(data, size).replace(" ", "").uppercase()
            interactionMonitor.appendRaw("RX_RAW size=$size | $rx")
            interactionMonitor.appendBitacora("RX: $rx")
            if (::vendFlow.isInitialized) {
                vendFlow.onRx(data, size)
            }
        }

        override fun onError(e: Exception) {
            interactionMonitor.appendRaw("SERIAL_ERROR: ${e.message ?: e.javaClass.simpleName}")
            if (dispensingInProgress) {
                runOnUiThread {
                    onDispenseError("Error serial: ${e.message ?: "sin detalle"}", "DRIVER_0000")
                }
            }
        }

        override fun onStatus(msg: String) {
            interactionMonitor.appendRaw("SERIAL_STATUS: $msg")
            interactionMonitor.appendBitacora(msg)
            if (dispensingInProgress && msg.startsWith("TX:")) {
                runOnUiThread {
                    dispenseViewModel.updateStatus("Espera un momento, por favor...")
                }
            }
        }
    }

    private val vendingUi = object : VendingFlowController.Ui {
        override fun onLog(msg: String) {
            interactionMonitor.appendBoth(msg)
        }

        override fun onNeedRetrieve(msg: String) {
            interactionMonitor.appendBoth("NEED_RETRIEVE: $msg")
            runOnUiThread {
                if (dispensingInProgress) {
                    reportDispenseStateByIndex(
                        index = dispensingCursor,
                        tnEstado = 3,
                        tcEstado = "RECOJO_PENDIENTE"
                    )
                }
            }
        }

        override fun onDone() {
            interactionMonitor.appendBoth("DONE: ciclo de retiro confirmado")
            runOnUiThread { onDispenseItemDone() }
        }

        override fun onPlatformStuck(msg: String) {
            interactionMonitor.appendBoth("PLATFORM_STUCK: $msg")
            runOnUiThread {
                if (dispensingInProgress) {
                    dispenseViewModel.showPlatformStuck(msg)
                }
            }
        }

        override fun onError(msg: String) {
            interactionMonitor.appendBoth("ERROR_RUNTIME: $msg")
            runOnUiThread {
                val parsed = parseRuntimeDispenseError(msg)
                onDispenseError(parsed.second, parsed.first)
            }
        }

        override fun onStep(stepMsg: String) {
            interactionMonitor.appendBoth("STEP: $stepMsg")
            runOnUiThread {
                val parts = stepMsg.split("|", limit = 2)
                val code = parts.firstOrNull()?.trim().orEmpty()
                if (code == "PICKUP_UNLOCKED") {
                    if (dispensingInProgress) {
                        sounds?.play(KioskSound.ProductReadyToCollect)
                        showRetrieveDialogForCurrentItem()
                    }
                } else if (code == "IO_TIMEOUT_RECOVERED") {
                    if (dispensingInProgress) {
                        showRetrieveDialogForCurrentItem()
                    }
                } else if (code == "IO_TIMEOUT_PROLONGED") {
                    if (dispensingInProgress) {
                        showDispenseIoProlongedWaitDialog()
                    }
                } else if (code == "DRIVER_ZERO_PICKUP_MODE") {
                    // `delivered` lo decide el controlador con la etapa del ciclo: sin plataforma
                    // bajando el producto no viajo, aunque el retiro se cierre igual.
                    val unidad = dispensingQueue.getOrNull(dispensingCursor)
                    if (stepMsg.contains("delivered=1")) {
                        unidad?.driverZeroDelivered = true
                    } else {
                        unidad?.driverZeroSinProducto = true
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Registro.i("KioskCatalogActivity: onCreate")
        // Un fallo del audio no puede tumbar el kiosko: sin sonido la operacion sigue igual.
        sounds = runCatching { KioskSounds(applicationContext) }.getOrNull()
        runCatching { initializeScreen() }
            .onFailure { error -> showSafeFallback(error) }
    }

    private fun initializeScreen() {
        SimulationRuntime.apply()
        applyCatalogSystemBars()
        val layoutRes = if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.N_MR1) {
            R.layout.activity_kiosk_catalog_legacy
        } else {
            R.layout.activity_kiosk_catalog
        }
        setContentView(layoutRes)
        tvTitle = findViewById(R.id.tvCatalogTitle)
        catalogComposeHost = findViewById(R.id.catalogComposeHost)
        btnKioskBackToMain = findViewById(R.id.btnKioskBackToMain)
        btnKioskViewLogs = findViewById(R.id.btnKioskViewLogs)
        btnKioskViewBitacora = findViewById(R.id.btnKioskViewBitacora)
        btnKioskViewRawBitacora = findViewById(R.id.btnKioskViewRawBitacora)
        screenRootView = (findViewById<View>(android.R.id.content) as ViewGroup).getChildAt(0)
        hasSavedRawBitacora = interactionMonitor.hasSavedRawBitacora()
        setupDispenseRuntime()
        setupBackToMainButton()
        setupMonitoringButtons()
        idleVideoOverlayView = IdleVideoOverlayView(
            root = screenRootView,
            onOverlayTouched = {
                exitIdleAndRegisterInteraction()
            },
            onPlaybackError = {
                exitIdleAndRegisterInteraction()
            }
        )

        machineId = intent.getIntExtra(EXTRA_MACHINE_ID, 0)
        machineCode = intent.getStringExtra(EXTRA_MACHINE_CODE).orEmpty()
        val machineLocation = intent.getStringExtra(EXTRA_MACHINE_LOCATION).orEmpty()

        if (machineId <= 0) {
            throw IllegalStateException("Maquina invalida")
        }

        // El canal de avisos del backend: si no hay broker configurado se apaga solo y queda el sondeo.
        MaquinaMqttService.iniciar(this)

        moveUnlockGestureTargetAboveComposeHost()
        setupUnlockGestureOnMachineTitle()
        enterKioskMode()

        authHeader = authSessionManager.getAuthorizationHeader().orEmpty()
        flushPendingBitacoras()
        flushPendingDispenseStatuses()
        catalogViewModel = ViewModelProvider(
            this,
            CatalogViewModelFactory(vendingBackendGateway, catalogImageCache, authSessionManager)
        )[CatalogViewModel::class.java]
        cartViewModel = ViewModelProvider(
            this,
            CartViewModelFactory(CartUseCase())
        )[CartViewModel::class.java]
        paymentViewModel = ViewModelProvider(
            this,
            PaymentViewModelFactory(
                vendingBackendGateway,
                MachineAuthGateway,
                authSessionManager,
                machineId
            )
        )[PaymentViewModel::class.java]
        dispenseViewModel = ViewModelProvider(this)[DispenseViewModel::class.java]
        observeCartState()
        observeCatalogState()
        observePaymentState()
        observeDispenseState()
        observeMqttAvisos()
        catalogViewModel.configureMachine(machineId, machineCode, machineLocation)
        catalogLoadInProgress = true
        catalogViewModel.loadCatalog()
        screenInitialized = true
    }

    override fun onResume() {
        super.onResume()
        if (!screenInitialized) {
            applyImmersiveKioskUi()
            return
        }
        paymentViewModel.prefetchPaymentMethodsIfNeeded()
        applyImmersiveKioskUi()
        startIdleIoPolling()
        idleController.start()
    }

    override fun onPause() {
        idleVideoOverlayView?.hide()
        unlockHoldHandler.removeCallbacksAndMessages(null)
        idleController.stop()
        monitoringViewerController.cancelRefresh()
        stopIdleIoPolling()
        super.onPause()
    }

    override fun onDestroy() {
        cartTimeoutTimer?.cancel()
        cartTimeoutTimer = null
        paymentTimeoutTimer?.cancel()
        paymentTimeoutTimer = null
        stopDispenseSuccessCountdown()
        stopAnomalyCountdown()
        idleVideoOverlayView?.hide()
        idleVideoOverlayView?.stopPlayback()
        monitoringViewerController.dismiss()
        dispenseStatusRetryHandler.removeCallbacksAndMessages(null)
        dispenseStatusRetryRunnable = null
        unlockHoldHandler.removeCallbacksAndMessages(null)
        idleController.stop()
        if (::vendFlow.isInitialized) {
            runCatching { vendFlow.stop() }
        }
        runCatching { serial.close() }
        sounds?.release()
        sounds = null
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && kioskLocked) {
            applyImmersiveKioskUi()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (kioskLocked && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_APP_SWITCH,
                KeyEvent.KEYCODE_MENU -> return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun setupDispenseRuntime() {
        vendFlow = VendingFlowController(
            serial = serial,
            serialListener = serialListener,
            ui = vendingUi,
            platformRecoveryCommand = if (SimulationRuntime.isSimulator()) {
                SimulatorPlatformRecoveryCommand(
                    serial = serial,
                    serialListener = serialListener,
                    portProvider = { DEFAULT_PORT },
                    baudProvider = { DEFAULT_BAUD }
                )
            } else {
                SdkYZeroPlatformRecoveryCommand(
                    context = this,
                    serial = serial,
                    serialListener = serialListener,
                    portProvider = { DEFAULT_PORT },
                    baudProvider = { DEFAULT_BAUD },
                    beforeSdkOpen = { stopIdleIoPolling() },
                    afterRawReopen = { startIdleIoPolling() }
                )
            }
        )
    }

    private val interactionMonitor by lazy { CustomerInteractionMonitor(this) }

    private fun setupBackToMainButton() {
        setupDisableAutoResumeButton()
        btnKioskBackToMain?.setOnClickListener {
            if (!kioskUnlockedByPin) return@setOnClickListener
            // Con el extra, MainActivity muestra el menu en vez de volver a entrar al kiosco: es la
            // unica puerta al menu de tecnico.
            startActivity(
                Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_MENU, true)
            )
            finish()
        }
        updateBackToMainVisibility()
    }

    private fun updateBackToMainVisibility() {
        val visibility = if (kioskUnlockedByPin) View.VISIBLE else View.GONE
        btnKioskBackToMain?.visibility = visibility
        btnKioskViewLogs?.visibility = visibility
        btnKioskViewBitacora?.visibility = visibility
        btnKioskViewRawBitacora?.visibility = visibility
        btnDisableAutoResumeKiosk?.visibility = visibility
    }

    private fun setupMonitoringButtons() {
        btnKioskViewLogs?.setOnClickListener {
            val text = interactionMonitor.getLastLogsText()
            if (text.isBlank()) {
                Toast.makeText(this, "Aun no hay logs guardados de clientes.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            monitoringViewerController.show(
                title = "Logs - ultima interaccion",
                live = false,
                contentProvider = interactionMonitor::getLastLogsText,
                onShown = ::onModalShown,
                onDismissed = ::onModalDismissed
            )
        }
        btnKioskViewBitacora?.setOnClickListener {
            val text = interactionMonitor.getLastBitacoraText()
            if (text.isBlank()) {
                Toast.makeText(this, "Aun no hay bitacora guardada de clientes.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            monitoringViewerController.show(
                title = "Bitacora - ultima interaccion",
                live = false,
                contentProvider = interactionMonitor::getLastBitacoraText,
                onShown = ::onModalShown,
                onDismissed = ::onModalDismissed
            )
        }
        btnKioskViewRawBitacora?.setOnClickListener {
            showDispenseRawBitacora()
        }
    }

    private fun setupDisableAutoResumeButton() {
        val existing = btnDisableAutoResumeKiosk
        if (existing != null) {
            btnDisableAutoResumeKiosk = existing
        } else {
            val backButton = btnKioskBackToMain ?: return
            val parent = backButton.parent as? LinearLayout ?: return
            btnDisableAutoResumeKiosk = Button(this).apply {
                text = "Desactivar auto-resume kiosk"
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                backgroundTintList = ColorStateList.valueOf(Color.parseColor("#B3261E"))
                visibility = View.GONE
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(40)
                ).apply {
                    marginStart = dp(10)
                }
                layoutParams = params
            }
            parent.addView(btnDisableAutoResumeKiosk)
        }

        btnDisableAutoResumeKiosk?.setOnClickListener {
            if (!kioskUnlockedByPin) return@setOnClickListener
            authSessionManager.disableKioskAutoResume()
            Log.d(TAG, "Auto-resume kiosk disabled by admin action")
            Toast.makeText(this, "Auto-resume kiosk desactivado", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onBackPressed() {
        if (dispenseComposeState.surface != DispenseSurface.Hidden) {
            return
        }
        if (kioskLocked) {
            Toast.makeText(this, "Modo kiosk activo", Toast.LENGTH_SHORT).show()
            return
        }
        super.onBackPressed()
    }

    private fun setupUnlockGestureOnMachineTitle() {
        val holdRunnable = Runnable {
            if (!kioskLocked) return@Runnable
            unlockHoldTriggered = true
            showUnlockPinDialog()
        }

        tvTitle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    unlockHoldTriggered = false
                    unlockHoldHandler.removeCallbacksAndMessages(null)
                    unlockHoldHandler.postDelayed(holdRunnable, 2_000L)
                    true
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    unlockHoldHandler.removeCallbacksAndMessages(null)
                    unlockHoldTriggered
                }

                else -> false
            }
        }
    }

    private fun moveUnlockGestureTargetAboveComposeHost() {
        val header = tvTitle.parent as? ViewGroup ?: return
        header.removeView(tvTitle)
        header.visibility = View.GONE
        val root = screenRootView as? FrameLayout ?: return
        root.addView(
            tvTitle,
            (root.childCount - 1).coerceAtLeast(0),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(72)
            )
        )
        tvTitle.alpha = 0f
    }

    private fun enterKioskMode() {
        Log.d(TAG, "entering kiosk mode")
        kioskLocked = true
        kioskUnlockedByPin = false
        updateBackToMainVisibility()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersiveKioskUi()
        Log.d(TAG, "Android LockTask disabled; OEM kiosk mode is responsible for navigation hiding")
    }

    private fun exitKioskMode() {
        Log.d(TAG, "exiting kiosk mode")
        kioskLocked = false
        kioskUnlockedByPin = true
        updateBackToMainVisibility()
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        Toast.makeText(this, "Modo kiosk desbloqueado", Toast.LENGTH_SHORT).show()
    }

    private fun applyImmersiveKioskUi() {
        var flags = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags
    }

    private fun showUnlockPinDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_unlock_pin, null)
        val etPin = view.findViewById<EditText>(R.id.etUnlockPin)
        val tvError = view.findViewById<TextView>(R.id.tvUnlockError)
        val progress = view.findViewById<ProgressBar>(R.id.progressUnlock)
        val btnCancel = view.findViewById<Button>(R.id.btnUnlockCancel)
        val btnConfirm = view.findViewById<Button>(R.id.btnUnlockConfirm)

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .setCancelable(false)
            .create()

        fun setLoading(loading: Boolean) {
            progress.visibility = if (loading) View.VISIBLE else View.GONE
            etPin.isEnabled = !loading
            btnCancel.isEnabled = !loading
            btnConfirm.isEnabled = !loading
        }

        btnCancel.setOnClickListener { dialog.dismiss() }
        btnConfirm.setOnClickListener {
            val pin = etPin.text?.toString()?.trim().orEmpty()
            if (pin.isBlank()) {
                tvError.visibility = View.VISIBLE
                tvError.text = "Ingresa el PIN"
                return@setOnClickListener
            }

            setLoading(true)
            tvError.visibility = View.GONE
            lifecycleScope.launch {
                // La salida del kiosko se valida con el MISMO login de maquina: su PIN es el de esta
                // maquina y el identificador es el del equipo configurado.
                val equipo = authSessionManager.getEquipo()
                val result = withContext(Dispatchers.IO) {
                    AdminAccessGateway.validateAccess(equipo?.direccionMac.orEmpty(), pin)
                }
                setLoading(false)
                when (result) {
                    is AdminAccessResult.Granted -> {
                        dialog.dismiss()
                        exitKioskMode()
                    }

                    is AdminAccessResult.Denied -> {
                        tvError.visibility = View.VISIBLE
                        tvError.text = result.message
                    }

                    is AdminAccessResult.Error -> {
                        tvError.visibility = View.VISIBLE
                        tvError.text = result.message
                    }
                }
            }
        }

        onModalShown()
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setOnDismissListener {
            onModalDismissed()
        }
    }

    private fun showSafeFallback(error: Throwable) {
        setContentView(R.layout.activity_kiosk_catalog_fallback)
        findViewById<TextView>(R.id.tvFallbackTitle).text =
            intent.getStringExtra(EXTRA_MACHINE_CODE).orEmpty().ifBlank { "Catalogo" }
        findViewById<TextView>(R.id.tvFallbackDetail).text =
            "No se pudo abrir la vista completa en este dispositivo.\nDetalle: ${error.message ?: "sin detalle"}"
        Toast.makeText(this, "Modo seguro de catalogo activado", Toast.LENGTH_SHORT).show()
    }

    private fun handleAuthSessionLost() {
        if (MachineAuthGateway.isMachineInactive()) {
            // La maquina fue desactivada en el backend: no se vuelve al menu, se bloquea el kiosko
            // hasta que la reactiven. El flag evita abrir dos veces la pantalla si dos flujos
            // detectan la sesion perdida a la vez.
            if (machineOutOfServiceShown) return
            machineOutOfServiceShown = true
            startActivity(Intent(this, MachineOutOfServiceActivity::class.java))
            finish()
            return
        }
        Toast.makeText(
            this,
            "Sesion de maquina expirada. Selecciona la maquina e ingresa PIN nuevamente.",
            Toast.LENGTH_LONG
        ).show()
        finish()
    }

    /**
     * Canal de avisos (MQTT): el backend avisa «cambio tu estado» y se comprueba en el acto.
     *
     * No cambia ninguna regla del kiosko: la comprobacion es la misma que la del sondeo —un login con
     * el equipo y el PIN guardados, donde un 403 significa maquina desactivada—, solo que disparada
     * por el aviso en vez de por el reloj.
     */
    private fun observeMqttAvisos() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                MqttCommandBus.avisosDeEstado.drop(1).collect {
                    verificarEstadoPorAviso()
                }
            }
        }
    }

    private fun verificarEstadoPorAviso() {
        // Una venta en curso no se corta: con el pago abierto o el producto saliendo, el aviso se
        // guarda y se aplica cuando el kiosko queda libre.
        if (dispensingInProgress || paymentComposeState.step != PaymentStep.Closed) {
            avisoEstadoPendiente = true
            return
        }

        avisoEstadoPendiente = false

        lifecycleScope.launch {
            val resultado = withContext(Dispatchers.IO) {
                MachineAuthGateway.refreshSessionWithStoredMachineCredentials(authSessionManager)
            }

            if (resultado is MachineLoginResult.Success) return@launch
            if ((resultado as? MachineLoginResult.Error)?.inactive == true) {
                handleAuthSessionLost()
            }
        }
    }

    /** Aplica el aviso que llego con una venta en curso, ahora que el kiosko esta libre. */
    private fun aplicarAvisoPendienteSiCorresponde() {
        if (!avisoEstadoPendiente) return
        if (dispensingInProgress || paymentComposeState.step != PaymentStep.Closed) return

        verificarEstadoPorAviso()
    }

    private fun loadCatalog() {
        catalogLoadInProgress = true
        catalogViewModel.loadCatalog()
    }

    private fun observeCatalogState() {
        catalogComposeHost.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                CatalogScreen(
                    state = catalogComposeState,
                    hasSavedRawBitacora = hasSavedRawBitacora,
                    cartQuantities = cartComposeState.items.associate { it.planogramCellId to it.quantity },
                    cartTotalUnits = cartComposeState.totalUnits,
                    cartTotalAmount = cartComposeState.totalAmount,
                    onIncrementProduct = { item ->
                        val applied = if (cartComposeState.items.any { it.planogramCellId == item.planogramCellId }) {
                            cartViewModel.increment(item.planogramCellId)
                        } else {
                            cartViewModel.addProduct(item)
                        }
                        // Sin stock la mutacion no se aplica y ese aviso lo da observeCartState.
                        if (applied) sounds?.play(KioskSound.ProductSelected)
                        catalogViewModel.preloadCartImages(listOf(item.primaryImageUrl))
                    },
                    onDecrementProduct = { item ->
                        if (cartViewModel.decrement(item.planogramCellId)) {
                            sounds?.play(KioskSound.ProductDeselected)
                        }
                    },
                    onCartClick = { cartViewModel.openCart() },
                    onPayClick = ::buyCartFromCompose,
                    imageCacheVersion = catalogComposeState.imageCacheVersion,
                    getCachedImageBitmap = catalogViewModel::getCachedImageBitmap,
                    onCatalogPageChanged = catalogViewModel::onCatalogPageChanged
                )

                AnimatedVisibility(
                    visible = cartComposeState.isCartOpen && paymentComposeState.step == PaymentStep.Closed,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(ComposeColor.Black.copy(alpha = 0.48f))
                            .clickable { closeCartFromCompose() }
                    )
                }

                AnimatedVisibility(
                    visible = cartComposeState.isCartOpen && paymentComposeState.step == PaymentStep.Closed,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it },
                    exit = slideOutVertically { it }
                ) {
                    CartScreen(
                        state = cartComposeState,
                        onIncrement = { cellId ->
                            if (cartViewModel.increment(cellId)) sounds?.play(KioskSound.ProductSelected)
                        },
                        onDecrement = { cellId ->
                            if (cartViewModel.decrement(cellId)) sounds?.play(KioskSound.ProductDeselected)
                        },
                        onRemove = { cellId ->
                            if (cartViewModel.remove(cellId)) sounds?.play(KioskSound.ProductDeselected)
                        },
                        onClear = {
                            if (cartComposeState.items.isNotEmpty()) sounds?.play(KioskSound.ProductDeselected)
                            cartViewModel.clear()
                        },
                        onBuy = ::buyCartFromCompose,
                        onClose = ::closeCartFromCompose,
                        onUserInteraction = ::restartCartTimeout,
                        imageCacheVersion = catalogComposeState.cartImageCacheVersion,
                        getCachedImageBitmap = catalogViewModel::getCachedCartImageBitmap,
                        onPreloadImages = catalogViewModel::preloadCartImages
                    )
                }

                if (paymentComposeState.step != PaymentStep.Closed) {
                    PaymentScreen(
                        state = paymentComposeState,
                        onSelectPaymentMethod = paymentViewModel::selectPaymentMethod,
                        onContinueToCheckout = paymentViewModel::continueToCheckout,
                        onReturnToMethodSelection = paymentViewModel::returnToMethodSelection,
                        onReturnFromPhone = paymentViewModel::returnFromPhone,
                        onSubmitCustomerPhone = paymentViewModel::submitCustomerPhone,
                        onReturnFromCode = paymentViewModel::returnFromCode,
                        onSubmitCustomerCode = paymentViewModel::submitCustomerCode,
                        onConfirmCheckout = paymentViewModel::confirmCheckout,
                        onCancel = ::cancelPaymentFromCompose,
                        onInteraction = ::restartPaymentTimeout,
                        imageCacheVersion = catalogComposeState.cartImageCacheVersion,
                        getCachedImageBitmap = catalogViewModel::getCachedCartImageBitmap
                    )
                }

                if (dispenseComposeState.surface != DispenseSurface.Hidden) {
                    DispenseScreen(
                        state = dispenseComposeState,
                        onManualPickupRetry = ::requestManualPickupRetry,
                        onPlatformRecoveryRequested = ::requestPlatformRecovery,
                        onSuccessCloseRequested = ::closeDispenseSuccessSurface,
                        onAnomalyProductReceived = ::onAnomalyProductReceived,
                        onAnomalyProductStuck = ::onAnomalyProductStuck,
                        onAnomalyReportClosed = ::onAnomalyReportClosed,
                        onErrorViewLogsRequested = ::showDispenseErrorLogs,
                        onErrorViewBitacoraRequested = ::showDispenseErrorBitacora,
                        onRawBitacoraRequested = ::showDispenseRawBitacora,
                        onErrorSaveMonitoringRequested = ::saveDispenseErrorMonitoring
                    )
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                catalogViewModel.uiState.collect { state ->
                    catalogComposeState = state
                    if (state.isLoading) {
                        catalogLoadInProgress = true
                    }
                    if (state.sessionLost) {
                        if (!sessionLostHandled) {
                            sessionLostHandled = true
                            handleAuthSessionLost()
                        }
                    } else {
                        sessionLostHandled = false
                    }
                    if (!state.isLoading && catalogLoadInProgress) {
                        catalogLoadInProgress = false
                        if (state.error != null || state.sessionLost) return@collect
                        authHeader = authSessionManager.getAuthorizationHeader().orEmpty()
                        flushPendingBitacoras()
                        flushPendingDispenseStatuses()
                        cartViewModel.syncWithCatalog(state.items)
                    }
                }
            }
        }
    }

    private fun observeDispenseState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                dispenseViewModel.uiState.collect { state ->
                    dispenseComposeState = state
                    handleDispenseVisibility(state.surface)
                }
            }
        }
    }

    private fun handleDispenseVisibility(surface: DispenseSurface) {
        // La pantalla de reporte del producto trabado NO bloquea la inactividad: el cliente puede
        // irse y el kiosko tiene que volver solo. La de eleccion si la bloquea, porque su contador
        // de dos minutos es el que decide el resultado.
        val holdsIdle = surface != DispenseSurface.Hidden && surface != DispenseSurface.AnomalyReport
        if (holdsIdle && !dispenseModalShown) {
            dispenseModalShown = true
            onModalShown()
        } else if (!holdsIdle && dispenseModalShown) {
            dispenseModalShown = false
            onModalDismissed()
        }
    }

    private fun observeCartState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                cartViewModel.uiState.collect { state ->
                    cartComposeState = state
                    handleCartVisibility(state.isCartOpen)
                    if (state.operationNotApplied) {
                        sounds?.play(KioskSound.ProductDeselected)
                        Toast.makeText(this@KioskCatalogActivity, "Stock maximo alcanzado en carrito", Toast.LENGTH_SHORT).show()
                        cartViewModel.consumeOperationNotApplied()
                    }
                }
            }
        }
    }

    private fun CartItem.toCeldaUi(): CeldaUi = CeldaUi(
        planogramaCeldaId = planogramCellId,
        productoId = productId,
        codigoCelda = cellCode,
        producto = name,
        precio = unitPrice,
        stockDisponible = availableStock,
        vendible = isVendible,
        physicalCell = physicalCell,
        imagenUrl = primaryImageUrl
    )

    private fun List<CartItem>.toPurchaseSelections(): List<PurchaseSelection> = map {
        PurchaseSelection(it.toCeldaUi(), it.quantity)
    }

    private fun handleCartVisibility(isCartOpen: Boolean) {
        if (isCartOpen && !cartModalShown) {
            cartModalShown = true
            onModalShown()
            restartCartTimeout()
        } else if (!isCartOpen && cartModalShown) {
            cartModalShown = false
            cartTimeoutTimer?.cancel()
            cartTimeoutTimer = null
            onModalDismissed()
        }
    }

    private fun restartCartTimeout() {
        if (!cartViewModel.uiState.value.isCartOpen) return
        cartTimeoutTimer?.cancel()
        cartTimeoutTimer = object : CountDownTimer(PRODUCT_DIALOG_TIMEOUT_MS, 1_000L) {
            override fun onTick(millisUntilFinished: Long) = Unit

            override fun onFinish() {
                cartViewModel.clear()
                cartViewModel.closeCart()
                refreshCatalogAndClearCart()
            }
        }.start()
    }

    private fun closeCartFromCompose() {
        cartViewModel.closeCart()
    }

    private fun buyCartFromCompose() {
        val snapshot = cartViewModel.uiState.value.items.map { it.copy() }
        if (snapshot.isEmpty()) return
        cartViewModel.closeCart()
        paymentViewModel.startPayment(
            items = snapshot,
            allowDispenseTest = kioskUnlockedByPin
        )
    }

    private fun refreshCatalogAndClearCart() {
        cartViewModel.clear()
        if (machineId > 0 && authHeader.isNotBlank()) {
            loadCatalog()
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        // onUserInteraction se dispara en ACTION_DOWN, antes del hit-test de la ventana: si aqui se
        // oculta el overlay, ese mismo toque cae sobre el catalogo y selecciona un producto. Con el
        // video visible el toque lo absorbe el overlay y se cierra recien con su propio clic.
        if (idleVideoOverlayView?.isVisible == true) return
        exitIdleAndRegisterInteraction()
    }

    private fun enterIdle() {
        if (!screenInitialized) return
        if (machineId <= 0 || authHeader.isBlank()) return
        // La ventana de producto sin entrega no puede sobrevivir a la inactividad: el cliente se
        // fue sin responder y el pedido ya esta reportado como fallido.
        if (isAnomalyVisible()) {
            cerrarAnomaliaSinInteraccion(recargarCatalogo = false)
        }
        refreshCatalogAndClearCart()
        idleVideoOverlayView?.show()
        Toast.makeText(
            this,
            "Inactividad detectada. Mostrando video de espera.",
            Toast.LENGTH_SHORT
        ).show()
        idleController.start()
    }

    private fun exitIdleAndRegisterInteraction() {
        idleVideoOverlayView?.hide()
        idleController.onUserInteraction()
    }

    private fun onModalShown() {
        idleController.onModalShown()
    }

    private fun onModalDismissed() {
        idleController.onModalDismissed()
    }

    private fun observePaymentState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                paymentViewModel.uiState.collect { state ->
                    paymentComposeState = state
                    handlePaymentVisibility(state)
                    if (state.sessionLost) {
                        paymentViewModel.consumeSessionLost()
                        handleAuthSessionLost()
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                paymentViewModel.events.collect { event ->
                    when (event) {
                        is PaymentEvent.Terminal -> handlePaymentTerminal(event.result)
                        is PaymentEvent.DispenseTestRequested -> {
                            showTestDispenseAndStart(event.items, event.paymentMethodLabel)
                        }
                        PaymentEvent.RefreshCatalogRequested -> {
                            paymentViewModel.closePayment()
                            refreshCatalogAndClearCart()
                        }
                        PaymentEvent.SessionLost -> Unit
                    }
                }
            }
        }
    }

    private fun handlePaymentVisibility(state: PaymentUiState) {
        val isActive = state.step != PaymentStep.Closed
        if (isActive && !paymentModalShown) {
            paymentModalShown = true
            onModalShown()
        } else if (!isActive && paymentModalShown) {
            paymentModalShown = false
            paymentTimeoutTimer?.cancel()
            paymentTimeoutTimer = null
            paymentTimeoutStep = null
            onModalDismissed()
            aplicarAvisoPendienteSiCorresponde()
        }

        if (state.step == PaymentStep.MethodSelection || state.step == PaymentStep.Checkout) {
            if (paymentTimeoutStep != state.step) restartPaymentTimeout()
        } else {
            paymentTimeoutTimer?.cancel()
            paymentTimeoutTimer = null
            paymentTimeoutStep = null
        }
    }

    private fun restartPaymentTimeout() {
        val step = paymentViewModel.uiState.value.step
        if (step != PaymentStep.MethodSelection && step != PaymentStep.Checkout) return
        paymentTimeoutTimer?.cancel()
        paymentTimeoutStep = step
        paymentTimeoutTimer = object : CountDownTimer(PRODUCT_DIALOG_TIMEOUT_MS, 1_000L) {
            override fun onTick(millisUntilFinished: Long) = Unit

            override fun onFinish() {
                paymentViewModel.closePayment()
                refreshCatalogAndClearCart()
            }
        }.start()
    }

    private fun cancelPaymentFromCompose() {
        when (paymentViewModel.uiState.value.step) {
            PaymentStep.Qr -> paymentViewModel.cancelPendingOrder()
            PaymentStep.MethodSelection,
            PaymentStep.Phone,
            PaymentStep.Code,
            PaymentStep.Checkout,
            PaymentStep.Completed -> paymentViewModel.closePayment()
            PaymentStep.Closed -> Unit
        }
    }

    private fun handlePaymentTerminal(result: PaymentTerminalResult) {
        when (result) {
            is PaymentTerminalResult.Paid -> {
                if (paidOrderHandledId == result.order.orderId) return
                paidOrderHandledId = result.order.orderId
                val state = paymentViewModel.uiState.value
                val paymentMethodLabel = state.selectedPaymentMethod?.label.orEmpty()
                val selections = state.items.toPurchaseSelections()
                if (selections.isEmpty() || paymentMethodLabel.isBlank()) return
                paymentViewModel.closePayment()
                sounds?.play(KioskSound.PaymentConfirmed)
                showDispenseDialogAndStart(selections, result.order, paymentMethodLabel)
            }

            is PaymentTerminalResult.Cancelled,
            is PaymentTerminalResult.TimedOut -> {
                val message = when (result) {
                    is PaymentTerminalResult.Cancelled -> result.message
                    is PaymentTerminalResult.TimedOut -> result.message
                    else -> ""
                }
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }

            is PaymentTerminalResult.Failed -> Unit
        }
    }

    private fun showDispenseDialogAndStart(
        selections: List<PurchaseSelection>,
        qrResult: CreateOrderQrResponse,
        paymentMethodLabel: String
    ) {
        startDispenseForSelections(
            selections = selections,
            orderDetails = qrResult.details,
            orderId = qrResult.orderId,
            paymentMethodLabel = paymentMethodLabel
        )
    }

    private fun showTestDispenseAndStart(
        items: List<CartItem>,
        paymentMethodLabel: String
    ) {
        val selections = items.toPurchaseSelections()
        if (selections.isEmpty()) return
        startDispenseForSelections(
            selections = selections,
            orderDetails = emptyList(),
            orderId = 0,
            paymentMethodLabel = paymentMethodLabel
        )
    }

    private fun startDispenseForSelections(
        selections: List<PurchaseSelection>,
        orderDetails: List<CreateOrderQrResponse.OrderDetail>,
        orderId: Int,
        paymentMethodLabel: String
    ) {
        val queue = when (val result = buildDispenseQueue(selections, orderDetails)) {
            is DispenseQueueBuildResult.InvalidCell -> {
                Toast.makeText(this, "No se pudo mapear la celda ${result.cellCode}", Toast.LENGTH_LONG).show()
                return
            }

            is DispenseQueueBuildResult.Success -> result.queue
        }

        if (queue.isEmpty()) {
            Toast.makeText(this, "No hay celdas para dispensar", Toast.LENGTH_SHORT).show()
            return
        }

        if (!ensureSerialConnection()) {
            Toast.makeText(this, "No se pudo abrir puerto serial /dev/ttyS1", Toast.LENGTH_LONG).show()
            return
        }

        dispensingQueue = queue
        dispensingCursor = 0
        dispensingInProgress = true
        clearCartOnDispenseFinish = true
        activeDispensePedidoId = orderId

        interactionMonitor.startSession(
            machineCode = machineCode,
            pedidoId = orderId,
            paymentMethodLabel = paymentMethodLabel,
            selectedCellsSummary = selections.map {
                "${it.item.codigoCelda} - ${it.item.producto} x${it.quantity}"
            }
        )
        interactionMonitor.appendBoth("Dispensacion iniciada para ${dispensingQueue.size} item(s)")
        if (orderId <= 0) {
            interactionMonitor.appendBoth("Modo dispensacion de prueba: sin pedido backend ni QR")
        }

        val firstItem = dispensingQueue.firstOrNull()
        dispenseViewModel.showDispensing(
            currentIndex = 1,
            totalItems = dispensingQueue.size,
            productName = firstItem?.item?.producto.orEmpty(),
            productImageSource = resolveDispenseImageSource(firstItem?.item?.imagenUrl.orEmpty())
        )

        startNextDispenseItem()
    }

    private fun buildDispenseQueue(
        selections: List<PurchaseSelection>,
        details: List<CreateOrderQrResponse.OrderDetail>
    ): DispenseQueueBuildResult {
        val queue = mutableListOf<DispenseQueueItem>()
        val detallePendiente = details.toMutableList()
        selections.forEach { selection ->
            val physical = selection.item.physicalCell.takeIf { it in 10..68 }
                ?: mapCellCodeToPhysical(selection.item.codigoCelda)
                ?: return DispenseQueueBuildResult.InvalidCell(selection.item.codigoCelda)
            repeat(selection.quantity) {
                val idx = detallePendiente.indexOfFirst { it.planogramCellId == selection.item.planogramaCeldaId }
                val detalle = if (idx >= 0) {
                    detallePendiente.removeAt(idx)
                } else {
                    if (detallePendiente.isNotEmpty()) detallePendiente.removeAt(0) else null
                }
                queue += DispenseQueueItem(
                    cell = physical,
                    item = selection.item,
                    tnPedidoDetalle = detalle?.orderDetailId ?: 0,
                    tnEstadoDispensacion = 0
                )
            }
        }
        return DispenseQueueBuildResult.Success(queue)
    }

    private sealed interface DispenseQueueBuildResult {
        data class Success(val queue: List<DispenseQueueItem>) : DispenseQueueBuildResult
        data class InvalidCell(val cellCode: String) : DispenseQueueBuildResult
    }

    private fun ensureSerialConnection(): Boolean {
        if (serial.isOpen()) return true
        serial.open(DEFAULT_PORT, DEFAULT_BAUD, serialListener)
        if (serial.isOpen()) {
            startIdleIoPolling()
        }
        return serial.isOpen()
    }

    private fun startIdleIoPolling() {
        if (idleIoPollingActive) return
        idleIoPollingActive = true
        idleIoHandler.post(idleIoPollRunnable)
    }

    private fun stopIdleIoPolling() {
        idleIoPollingActive = false
        idleIoHandler.removeCallbacks(idleIoPollRunnable)
    }

    private fun startNextDispenseItem() {
        if (!dispensingInProgress) return
        if (dispensingCursor >= dispensingQueue.size) {
            onDispenseFinished()
            return
        }

        val currentItem = dispensingQueue[dispensingCursor]
        val currentCell = currentItem.cell
        val currentNumber = dispensingCursor + 1
        val total = dispensingQueue.size
        // Cada unidad tiene SU bitacora: se abre aca y se cierra cuando la unidad termina, asi el
        // operador ve el texto de la que fallo y no el de toda la compra.
        interactionMonitor.startUnit(currentItem.tnPedidoDetalle)
        dispenseViewModel.showDispensing(
            currentIndex = currentNumber,
            totalItems = total,
            productName = currentItem.item.producto,
            productImageSource = resolveDispenseImageSource(currentItem.item.imagenUrl),
            statusText = "Espera un momento, por favor..."
        )
        interactionMonitor.appendBoth(
            "Inicio dispensacion celda ${currentItem.item.codigoCelda} (fisica $currentCell) | producto=${currentItem.item.producto} | item ${currentNumber} de $total"
        )
        reportDispenseStateByIndex(
            index = dispensingCursor,
            tnEstado = 2,
            tcEstado = "EN_PROCESO"
        )
        vendFlow.start(currentCell)
    }

    private fun onDispenseItemDone() {
        if (!dispensingInProgress) return
        val justDone = dispensingQueue.getOrNull(dispensingCursor)
        // El driver murio antes de que la plataforma bajara: el ciclo se cierra igual (el cliente
        // cierra la puerta y confirma el retiro) pero el producto nunca llego a la bandeja.
        val sinProducto = justDone?.driverZeroSinProducto == true
        if (justDone != null) {
            interactionMonitor.appendBoth(
                if (sinProducto) {
                    "Dispensacion celda ${justDone.item.codigoCelda} SIN ENTREGA | producto=${justDone.item.producto} | la plataforma nunca bajo"
                } else {
                    "Dispensacion celda ${justDone.item.codigoCelda} completa | producto=${justDone.item.producto}"
                }
            )
        }
        if (sinProducto) {
            reportDispenseStateByIndex(
                index = dispensingCursor,
                tnEstado = 5,
                tcEstado = "FALLIDO"
            )
        } else if (justDone?.driverZeroDelivered == true) {
            // El driver de la placa dejo de responder (0000) pero el producto salio y el retiro se
            // confirmo por IO: la unidad SI se entrego, y el 0000 queda como rastro en el evento.
            reportDispenseStateByIndex(
                index = dispensingCursor,
                tnEstado = 4,
                tcEstado = "COMPLETADO_CON_DRIVER_0000"
            )
        } else {
            reportDispenseStateByIndex(
                index = dispensingCursor,
                tnEstado = 4,
                tcEstado = "COMPLETADO"
            )
        }
        cerrarBitacoraDeUnidad()
        dispensingCursor++
        startNextDispenseItem()
    }

    private fun onDispenseError(message: String, errorCode: String = "") {
        interactionMonitor.appendBoth("Incidencia en dispensacion | code=$errorCode | message=$message")
        if (errorCode == "IO_TIMEOUT") {
            if (dispensingInProgress) {
                dispenseViewModel.showIoTimeout(message)
            }
            return
        }

        if (dispensingInProgress) {
            if (errorCode == "ANOMALO" || errorCode == "IO_TIMEOUT_CANCEL") {
                reportDispenseStateByIndex(
                    index = dispensingCursor,
                    tnEstado = 7,
                    tcEstado = "ANOMALO"
                )
            } else {
                reportDispenseStateByIndex(
                    index = dispensingCursor,
                    tnEstado = 5,
                    tcEstado = "FALLIDO"
                )
            }
            // La bitacora de la unidad que fallo: es la que el operador va a querer leer.
            cerrarBitacoraDeUnidad()
        }
        dispensingInProgress = false
        runCatching { vendFlow.stop() }
        if (isTerminalDispenseTimeout(errorCode)) {
            interactionMonitor.appendRaw("TIMEOUT_TRIGGERED | code=$errorCode | message=$message")
            val saved = interactionMonitor.finalizeAndSave(saveRawBitacora = true)
            if (saved?.rawBitacoraFile != null) {
                hasSavedRawBitacora = true
            }
        }
        stopDispenseSuccessCountdown()
        showDispenseError(message, errorCode)
    }

    private fun isTerminalDispenseTimeout(errorCode: String): Boolean {
        return errorCode.contains("TIMEOUT", ignoreCase = true) && errorCode != "IO_TIMEOUT"
    }

    /**
     * Cierra la bitacora de la unidad que acaba de terminar y la deja subiendo en segundo plano.
     *
     * La subida NO bloquea nada: el texto se comprime al instante y viaja en una corrutina de IO, y
     * si la red del local esta caida queda pendiente para el proximo arranque o la proxima unidad.
     * El reporte de negocio de la unidad no depende de esto.
     */
    private fun cerrarBitacoraDeUnidad() {
        val unidad = dispensingQueue.getOrNull(dispensingCursor) ?: return
        val pedidoId = activeDispensePedidoId

        if (pedidoId <= 0 || unidad.tnPedidoDetalle <= 0) return

        val bitacora = interactionMonitor.finalizeUnit() ?: return

        if (!BitacoraDispensacionUploader.enqueue(applicationContext, bitacora, pedidoId, unidad.tnPedidoDetalle)) {
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            BitacoraDispensacionUploader.flush(applicationContext, vendingBackendGateway)
        }
    }

    /**
     * Vacia las bitacoras que quedaron pendientes de subir: la red puede caerse justo en el fallo que
     * interesa, y el kiosko arranca varias veces al dia.
     */
    private fun flushPendingBitacoras() {
        if (authHeader.isBlank()) return

        lifecycleScope.launch(Dispatchers.IO) {
            BitacoraDispensacionUploader.flush(applicationContext, vendingBackendGateway)
        }
    }

    private fun onDispenseFinished() {
        dispensingInProgress = false
        runCatching { vendFlow.stop() }
        stopDispenseSuccessCountdown()
        val sinEntrega = dispensingQueue.filter { it.driverZeroSinProducto }
        interactionMonitor.appendBoth("Compra finalizada sin incidencias fatales")
        interactionMonitor.finalizeAndSave()

        if (clearCartOnDispenseFinish) {
            cartViewModel.clear()
        }

        if (sinEntrega.isNotEmpty() && activeDispensePedidoId > 0) {
            // El reporte FALLIDO ya viajo (o quedo encolado) desde onDispenseItemDone: el pedido
            // sigue reembolsable mientras el cliente no diga que si recibio el producto.
            showAnomalyChoice()
        } else {
            catalogReloadAwaitingDispenseReport = true
            flushPendingDispenseStatuses()
            showDispenseSuccessDialog()
        }

        // Si el aviso de «cambia tu estado» llego con la venta en curso, recien ahora se aplica.
        aplicarAvisoPendienteSiCorresponde()
    }

    private fun parseRuntimeDispenseError(raw: String): Pair<String, String> {
        val parts = raw.split("|", limit = 2)
        if (parts.size != 2) return "" to raw
        val code = parts[0].trim()
        val message = parts[1].trim()
        return when (code) {
            "ANOMALO", "DRIVER_0000", "DRIVER_TIMEOUT", "IO_TIMEOUT", "IO_TIMEOUT_CANCEL", "PRODUCT_CRUSHED", "PLATFORM_RECOVERY_COMMAND_FAILED", "PLATFORM_RECOVERY_TIMEOUT" -> code to message
            else -> "" to raw
        }
    }

    private fun reportDispenseStateByIndex(
        index: Int,
        tnEstado: Int,
        tcEstado: String,
        repetible: Boolean = false,
    ) {
        val current = dispensingQueue.getOrNull(index) ?: return
        // Un reporte repetido del MISMO estado no agrega nada... salvo el de un reintento manual,
        // que es otro intento de la unidad y el backend lo cuenta como tal.
        if (!repetible && current.tnEstadoDispensacion == tnEstado) return
        current.tnEstadoDispensacion = tnEstado
        if (activeDispensePedidoId <= 0 || current.tnPedidoDetalle <= 0) return

        val request = BackendDispenseStatusRequest(
            orderId = activeDispensePedidoId,
            orderDetailId = current.tnPedidoDetalle,
            planogramCellId = current.item.planogramaCeldaId,
            dispenseStatusId = tnEstado,
            dispenseStatus = tcEstado
        )

        // Primero queda en el equipo: con este reporte el backend cierra la venta y descuenta la celda,
        // asi que perderlo no puede depender de que la red este bien justo en ese segundo.
        if (!DispenseStatusUploader.enqueue(applicationContext, request, repetible)) {
            // Sin carpeta donde encolarlo (disco lleno, almacenamiento inaccesible): al menos se
            // intenta el envio directo, que es lo que hacia antes de existir la cola.
            Log.w(TAG, "No se pudo encolar el reporte de dispensacion de la linea ${current.tnPedidoDetalle}")
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { vendingBackendGateway.reportDispenseStatus(request) }
            }
        }
        flushPendingDispenseStatuses()
    }

    /**
     * Manda los reportes de dispensacion que quedaron esperando y, si todavia queda alguno, programa
     * otro intento mas adelante. Cuando la cola queda vacia, el backend ya consumio las unidades y el
     * planograma se puede pedir sin que vuelva a traer la celda que se acaba de vender.
     */
    private fun flushPendingDispenseStatuses() {
        if (DispenseStatusUploader.pendientes(applicationContext) == 0) {
            // Nada en la cola: el cierre ya esta en el backend (o ya viajo con el vaciado anterior).
            reloadCatalogIfDispenseReportDelivered()
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val pendientes = DispenseStatusUploader.flush(
                context = applicationContext,
                gateway = vendingBackendGateway,
                renovarSesion = ::renewMachineSession,
            )

            withContext(Dispatchers.Main) {
                if (pendientes == 0) {
                    dispenseStatusRetryDelayMs = DISPENSE_STATUS_RETRY_MIN_MS
                    reloadCatalogIfDispenseReportDelivered()
                } else {
                    scheduleDispenseStatusRetry()
                }
            }
        }
    }

    private fun reloadCatalogIfDispenseReportDelivered() {
        if (!catalogReloadAwaitingDispenseReport) return

        catalogReloadAwaitingDispenseReport = false
        loadCatalog()
    }

    /**
     * Reabre la sesion de maquina con el equipo y el PIN que ya estan guardados, para que un reporte
     * pendiente no quede esperando a que alguien vuelva a entrar con el PIN. El login esta limitado en el
     * backend, asi que un fallo no se reintenta antes de 10 minutos.
     */
    private fun renewMachineSession(): Boolean {
        val ahora = System.currentTimeMillis()
        if (ahora - lastMachineSessionRenewalMs < MACHINE_SESSION_RENEWAL_INTERVAL_MS) return false
        lastMachineSessionRenewalMs = ahora

        return when (MachineAuthGateway.refreshSessionWithStoredMachineCredentials(authSessionManager)) {
            is MachineLoginResult.Success -> {
                authHeader = authSessionManager.getAuthorizationHeader().orEmpty()
                true
            }
            is MachineLoginResult.Error -> false
        }
    }

    private fun scheduleDispenseStatusRetry() {
        if (dispenseStatusRetryRunnable != null) return

        val runnable = Runnable {
            dispenseStatusRetryRunnable = null
            flushPendingDispenseStatuses()
        }
        dispenseStatusRetryRunnable = runnable
        dispenseStatusRetryHandler.postDelayed(runnable, dispenseStatusRetryDelayMs)

        // Cada vez que no se puede vaciar la cola se espera mas, para no golpear una red caida.
        dispenseStatusRetryDelayMs = (dispenseStatusRetryDelayMs * 2).coerceAtMost(DISPENSE_STATUS_RETRY_MAX_MS)
    }

    private fun showDispenseError(message: String, errorCode: String) {
        // Un segundo error terminal sobre la misma incidencia no repite el aviso.
        if (dispenseViewModel.uiState.value.surface != DispenseSurface.Error) {
            sounds?.play(KioskSound.DispenseStuck)
        }
        fun List<DispenseQueueItem>.toProductSummaries(): List<DispenseProductSummary> =
            groupingBy { it.item.producto.ifBlank { "Producto sin nombre" } to it.item.imagenUrl }
                .eachCount()
                .map { (entry, quantity) ->
                    DispenseProductSummary(
                        name = entry.first,
                        quantity = quantity,
                        imageSource = resolveDispenseImageSource(entry.second)
                    )
                }

        dispenseViewModel.showError(
            DispenseErrorUi(
                message = message.ifBlank { "No se pudo completar la dispensacion." },
                code = errorCode.takeIf { it.isNotBlank() },
                isProductCrushed = errorCode == "PRODUCT_CRUSHED",
                deliveredProducts = dispensingQueue.filter { it.tnEstadoDispensacion == 4 }.toProductSummaries(),
                pendingProducts = dispensingQueue.filter { it.tnEstadoDispensacion != 4 && it.tnEstadoDispensacion != 7 }.toProductSummaries(),
                reviewProducts = dispensingQueue.filter { it.tnEstadoDispensacion == 7 }.toProductSummaries()
            )
        )
    }

    private fun showDispenseIoProlongedWaitDialog() {
        sounds?.play(KioskSound.ManualRetry)
        dispenseViewModel.showProlongedWait(
            message = "Esto está tardando más de lo esperado. Por favor, presione el botón para un reintento manual.",
            manualRetryState = ManualRetryUiState.Available
        )
    }

    private fun showDispenseSuccessDialog() {
        sounds?.play(KioskSound.OrderComplete)
        dispenseViewModel.showSuccess("Dispensado completado correctamente.")
        startDispenseSuccessCountdown()
    }

    private fun startDispenseSuccessCountdown() {
        stopDispenseSuccessCountdown()
        var secondsLeft = (DISPENSE_SUCCESS_DIALOG_TIMEOUT_MS / 1000L).toInt().coerceAtLeast(0)

        fun scheduleNextTick() {
            dispenseViewModel.updateSuccessCountdown(secondsLeft)
            if (secondsLeft <= 0) {
                dispenseViewModel.hide()
                return
            }
            secondsLeft -= 1
            val runnable = Runnable { scheduleNextTick() }
            dispenseSuccessTimerRunnable = runnable
            dispenseSuccessTimerHandler.postDelayed(runnable, 1000L)
        }

        scheduleNextTick()
    }

    private fun stopDispenseSuccessCountdown() {
        dispenseSuccessTimerRunnable?.let { dispenseSuccessTimerHandler.removeCallbacks(it) }
        dispenseSuccessTimerRunnable = null
    }

    /**
     * El producto no bajo de la celda. Se le da al cliente la eleccion con un contador de dos
     * minutos; el FALLIDO ya quedo reportado, asi que el reembolso no depende de lo que pase aca.
     */
    private fun showAnomalyChoice() {
        anomalySecondsLeft = ANOMALY_CHOICE_TIMEOUT_S
        dispenseViewModel.showAnomalyChoice(
            orderNumber = activeDispensePedidoId,
            companyPhone = authSessionManager.getMachinePhone().orEmpty(),
            secondsLeft = anomalySecondsLeft
        )
        startAnomalyCountdown()
    }

    private fun startAnomalyCountdown() {
        stopAnomalyCountdown()

        fun tick() {
            // Si el cliente ya eligio «NO» o la ventana se cerro, no hay nada que contar.
            if (dispenseViewModel.uiState.value.surface != DispenseSurface.AnomalyChoice) return
            if (anomalySecondsLeft <= 0) {
                cerrarAnomaliaSinInteraccion(recargarCatalogo = true)
                return
            }
            dispenseViewModel.updateAnomalyCountdown(anomalySecondsLeft)
            anomalySecondsLeft -= 1
            val runnable = Runnable { tick() }
            anomalyTimerRunnable = runnable
            anomalyTimerHandler.postDelayed(runnable, 1_000L)
        }

        tick()
    }

    private fun stopAnomalyCountdown() {
        anomalyTimerRunnable?.let { anomalyTimerHandler.removeCallbacks(it) }
        anomalyTimerRunnable = null
    }

    /**
     * «Si, obtuve mi producto»: la unidad pasa a COMPLETADO con el evento que deja el rastro de que
     * lo dijo el cliente. La bitacora no se toca: su texto ya conto lo que vio la maquina.
     */
    private fun onAnomalyProductReceived() {
        stopAnomalyCountdown()
        catalogReloadAwaitingDispenseReport = true
        dispensingQueue.forEachIndexed { index, unidad ->
            if (unidad.driverZeroSinProducto) {
                reportDispenseStateByIndex(
                    index = index,
                    tnEstado = 4,
                    tcEstado = "COMPLETADO_ANOMALO_USUARIO"
                )
            }
        }
        // El primer reporte puede vaciar la cola y recargar el catalogo antes de que se encolen los
        // demas: se deja la recarga pedida otra vez para que el planograma quede con la foto final.
        catalogReloadAwaitingDispenseReport = true
        flushPendingDispenseStatuses()
        showDispenseSuccessDialog()
        limpiarDatosDeAnomalia()
    }

    /** «NO, quedo trabado»: el fallo reportado se mantiene y se muestran los datos de la devolucion. */
    private fun onAnomalyProductStuck() {
        stopAnomalyCountdown()
        dispenseViewModel.showAnomalyReport(
            orderNumber = activeDispensePedidoId,
            companyPhone = authSessionManager.getMachinePhone().orEmpty()
        )
    }

    private fun onAnomalyReportClosed() {
        dispenseViewModel.hide()
        catalogReloadAwaitingDispenseReport = true
        flushPendingDispenseStatuses()
        limpiarDatosDeAnomalia()
    }

    /**
     * Cierra la ventana sin respuesta: el pedido queda FALLIDO y reembolsable, como estaba antes de
     * que existiera esta pantalla. El reporte ya se hizo al cerrar la unidad.
     */
    private fun cerrarAnomaliaSinInteraccion(recargarCatalogo: Boolean) {
        stopAnomalyCountdown()
        dispenseViewModel.hide()
        if (recargarCatalogo) {
            catalogReloadAwaitingDispenseReport = true
            flushPendingDispenseStatuses()
        }
        limpiarDatosDeAnomalia()
    }

    private fun limpiarDatosDeAnomalia() {
        dispensingQueue = emptyList()
        dispensingCursor = 0
        activeDispensePedidoId = 0
    }

    private fun isAnomalyVisible(): Boolean {
        if (!::dispenseViewModel.isInitialized) return false
        val surface = dispenseViewModel.uiState.value.surface
        return surface == DispenseSurface.AnomalyChoice || surface == DispenseSurface.AnomalyReport
    }

    private fun showRetrieveDialogForCurrentItem() {
        val unidad = dispensingQueue.getOrNull(dispensingCursor)
        // Con el driver muerto y la plataforma sin bajar el producto nunca llego a la bandeja: pedirle
        // al cliente que lo retire seria mandarlo a buscar algo que no esta.
        val sinProducto = unidad?.driverZeroSinProducto == true
        val title = if (sinProducto) "NO SALIO EL PRODUCTO" else "RETIRE SU PRODUCTO"
        val message = if (sinProducto) {
            "La maquina no pudo entregar el producto. Cierre la puerta y confirme para terminar."
        } else {
            "Por favor, retire su producto."
        }

        val currentItem = unidad?.item
        dispenseViewModel.showRetrieve(
            title = title,
            message = message,
            productName = currentItem?.producto.orEmpty(),
            productImageSource = resolveDispenseImageSource(currentItem?.imagenUrl.orEmpty())
        )
    }

    private fun requestManualPickupRetry() {
        val wasAlreadyRetrying = vendFlow.isManualDoorRetryRunning()
        val started = runCatching { vendFlow.requestManualDoorRetrySequence() }.getOrDefault(false)
        when {
            started -> {
                // El reintento manual es OTRO intento de la misma unidad: se vuelve a reportar
                // EN_PROCESO para que el backend lo sume en NumeroIntento, que es lo que muestra el ERP.
                reportDispenseStateByIndex(
                    index = dispensingCursor,
                    tnEstado = 2,
                    tcEstado = "REINTENTO_MANUAL",
                    repetible = true
                )
                dispenseViewModel.setManualRetryInProgress()
            }
            wasAlreadyRetrying || vendFlow.isManualDoorRetryRunning() -> dispenseViewModel.setManualRetryAlreadyInProgress()
            else -> dispenseViewModel.setManualRetryUnableToStart()
        }
    }

    private fun requestPlatformRecovery() {
        val started = runCatching { vendFlow.requestPlatformRecoveryToBase() }.getOrDefault(false)
        if (started) {
            dispenseViewModel.showPlatformRecovering("Recuperando plataforma. Por favor espere...")
        } else {
            Toast.makeText(this, "No hay recuperacion pendiente.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun closeDispenseSuccessSurface() {
        stopDispenseSuccessCountdown()
        dispenseViewModel.hide()
    }

    private fun showDispenseErrorLogs() {
        monitoringViewerController.show(
            title = "Logs en vivo - incidencia",
            live = true,
            contentProvider = {
                if (interactionMonitor.isActive()) {
                    interactionMonitor.getCurrentLogsText()
                } else {
                    interactionMonitor.getLastLogsText()
                }
            },
            onShown = ::onModalShown,
            onDismissed = ::onModalDismissed
        )
    }

    private fun showDispenseErrorBitacora() {
        monitoringViewerController.show(
            title = "Bitacora en vivo - incidencia",
            live = true,
            contentProvider = {
                if (interactionMonitor.isActive()) {
                    interactionMonitor.getCurrentBitacoraText()
                } else {
                    interactionMonitor.getLastBitacoraText()
                }
            },
            onShown = ::onModalShown,
            onDismissed = ::onModalDismissed
        )
    }

    private fun showDispenseRawBitacora() {
        val isLive = interactionMonitor.isActive()
        val text = if (isLive) {
            interactionMonitor.getCurrentRawBitacoraText()
        } else {
            interactionMonitor.getLastRawBitacoraText()
        }
        if (text.isBlank()) {
            Toast.makeText(this, "Aun no hay captura cruda disponible.", Toast.LENGTH_SHORT).show()
            return
        }
        monitoringViewerController.show(
            title = if (isLive) "Bitacora en crudo - en vivo" else "Bitacora en crudo - ultima captura",
            live = isLive,
            contentProvider = {
                if (interactionMonitor.isActive()) {
                    interactionMonitor.getCurrentRawBitacoraText()
                } else {
                    interactionMonitor.getLastRawBitacoraText()
                }
            },
            onShown = ::onModalShown,
            onDismissed = ::onModalDismissed
        )
    }

    private fun saveDispenseErrorMonitoring() {
        val saved = interactionMonitor.finalizeAndSave()
        if (saved == null) {
            Toast.makeText(this, "No habia una sesion activa para guardar.", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(
                this,
                "Guardado en: ${saved.logsFile.parentFile?.absolutePath.orEmpty()}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun resolveDispenseImageSource(imageSource: String): String? {
        return imageSource.takeIf(catalogImageCache::isLocalImagePath)
    }

    private fun mapCellCodeToPhysical(code: String): Int? {
        val clean = code.trim().uppercase()
        clean.toIntOrNull()?.let { direct ->
            if (direct in 10..68) return direct
        }

        val match = Regex("^([A-F])(\\d{1,2})$").find(clean) ?: return null
        val letter = match.groupValues[1][0]
        val column = match.groupValues[2].toIntOrNull() ?: return null
        if (column !in 1..9) return null

        val rowIndex = letter - 'A'
        if (rowIndex !in 0..5) return null

        return ((rowIndex + 1) * 10) + (column - 1)
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun applyCatalogSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.statusBarColor = Color.parseColor("#FFFFFF")
            window.navigationBarColor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Color.parseColor("#FFFFFF")
            } else {
                Color.parseColor("#3F546D")
            }
        }
        var flags = window.decorView.systemUiVisibility
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags
    }

    private val idleIoPollRunnable = object : Runnable {
        override fun run() {
            if (!idleIoPollingActive) return
            try {
                if (
                    serial.isOpen() &&
                    ::vendFlow.isInitialized &&
                    !vendFlow.isRunning() &&
                    !vendFlow.isWaitingPickup() &&
                    !vendFlow.isWaitingPlatformRecovery()
                ) {
                    serial.sendHex(CommandSet.POLL_IO_STATUS, serialListener)
                }
            } catch (_: Exception) {
                // no bloquea UX
            } finally {
                idleIoHandler.postDelayed(this, IDLE_IO_POLL_MS)
            }
        }
    }

    companion object {
        private const val TAG = "KioskCatalogActivity"
        const val EXTRA_MACHINE_ID = "extra_machine_id"
        const val EXTRA_MACHINE_CODE = "extra_machine_code"
        const val EXTRA_MACHINE_LOCATION = "extra_machine_location"

        private const val DEFAULT_PORT = "/dev/ttyS1"
        private const val DEFAULT_BAUD = 9600
        private const val PRODUCT_DIALOG_TIMEOUT_MS = 60_000L
        private const val DISPENSE_SUCCESS_DIALOG_TIMEOUT_MS = 5_000L
        /** Dos minutos para que el cliente diga si recibio el producto que la celda no entrego. */
        private const val ANOMALY_CHOICE_TIMEOUT_S = 120
        private const val IDLE_IO_POLL_MS = 750L
        private const val DISPENSE_STATUS_RETRY_MIN_MS = 15_000L
        private const val DISPENSE_STATUS_RETRY_MAX_MS = 120_000L
        private const val MACHINE_SESSION_RENEWAL_INTERVAL_MS = 600_000L
    }
}

private class CatalogViewModelFactory(
    private val vendingBackendGateway: HttpVendingBackendGateway,
    private val catalogImageCache: CatalogImageCache,
    private val authSessionManager: AuthSessionManager
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(CatalogViewModel::class.java)) {
            return CatalogViewModel(
                vendingBackendGateway,
                catalogImageCache,
                authSessionManager
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}

private class CartViewModelFactory(
    private val cartUseCase: CartUseCase
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(CartViewModel::class.java)) {
            return CartViewModel(cartUseCase) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}

private class PaymentViewModelFactory(
    private val vendingBackendGateway: HttpVendingBackendGateway,
    private val machineAuthGateway: MachineAuthGateway,
    private val authSessionManager: AuthSessionManager,
    private val machineId: Int
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(PaymentViewModel::class.java)) {
            return PaymentViewModel(
                vendingBackendGateway,
                machineAuthGateway,
                authSessionManager,
                machineId
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}

private data class CeldaUi(
    val planogramaCeldaId: Int,
    val productoId: Int,
    val codigoCelda: String,
    val producto: String,
    val precio: Double,
    val stockDisponible: Int,
    val vendible: Boolean,
    val physicalCell: Int,
    val imagenUrl: String
)

private data class PurchaseSelection(
    val item: CeldaUi,
    val quantity: Int
)

private data class DispenseQueueItem(
    val cell: Int,
    val item: CeldaUi,
    val tnPedidoDetalle: Int = 0,
    var tnEstadoDispensacion: Int = 0,
    var driverZeroDelivered: Boolean = false,
    var driverZeroSinProducto: Boolean = false
)
