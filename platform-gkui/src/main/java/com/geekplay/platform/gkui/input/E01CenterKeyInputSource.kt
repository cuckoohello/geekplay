package com.geekplay.platform.gkui.input

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.IInterface
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.geekplay.platform.gkui.GkuiHeadUnitResolver
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.vehicle.input.VehicleInputSource

class E01CenterKeyInputSource(
    context: Context,
    private val diagnostic: (String) -> Unit = {},
) : VehicleInputSource {
    private val applicationContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val interpreter = E01CenterKeyInterpreter()
    private var sink: VehicleInputSink? = null
    private var bound = false
    private var registered = false
    private var requestBinder: IBinder? = null

    private val resetPressedState = Runnable { interpreter.reset() }

    private val keyCallback = object : Binder(), IInterface {
        init {
            attachInterface(this, KEY_CALLBACK_DESCRIPTOR)
        }

        override fun asBinder(): IBinder = this

        override fun onTransact(
            code: Int,
            data: Parcel,
            reply: Parcel?,
            flags: Int,
        ): Boolean =
            when (code) {
                INTERFACE_TRANSACTION -> {
                    reply?.writeString(KEY_CALLBACK_DESCRIPTOR)
                    true
                }
                KEY_CALLBACK_TRANSACTION -> {
                    data.enforceInterface(KEY_CALLBACK_DESCRIPTOR)
                    handleKeyEvent(
                        keyCode = data.readInt(),
                        action = data.readInt(),
                        eventTimeMillis = SystemClock.uptimeMillis(),
                    )
                    reply?.writeNoException()
                    true
                }
                else -> super.onTransact(code, data, reply, flags)
            }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service == null) {
                report("E01 center-key service connected without a Binder")
                return
            }
            requestBinder = service
            registered = transactCallback(service, REGISTER_CALLBACK_TRANSACTION)
            report(
                if (registered) {
                    "E01 center-key source registered"
                } else {
                    "E01 center-key registration was rejected"
                },
            )
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            requestBinder = null
            registered = false
            interpreter.reset()
            mainHandler.removeCallbacks(resetPressedState)
            report("E01 center-key service disconnected")
        }
    }

    @Synchronized
    override fun start(sink: VehicleInputSink): Boolean {
        if (bound) return true
        if (!trustedServiceAvailable()) {
            report("E01 center-key system service is unavailable")
            return false
        }
        this.sink = sink
        val intent = Intent(SERVICE_ACTION).setComponent(SERVICE_COMPONENT)
        return try {
            applicationContext.bindService(
                intent,
                serviceConnection,
                Context.BIND_AUTO_CREATE,
            ).also { isBound ->
                bound = isBound
                if (!isBound) this.sink = null
            }
        } catch (error: RuntimeException) {
            this.sink = null
            report("E01 center-key bind failed: ${error.javaClass.simpleName}")
            false
        }
    }

    @Synchronized
    override fun close() {
        mainHandler.removeCallbacks(resetPressedState)
        interpreter.reset()
        val service = requestBinder
        if (registered && service != null) {
            transactCallback(service, UNREGISTER_CALLBACK_TRANSACTION)
        }
        registered = false
        requestBinder = null
        if (bound) runCatching {
            applicationContext.unbindService(serviceConnection)
        }
        bound = false
        sink = null
    }

    private fun handleKeyEvent(
        keyCode: Int,
        action: Int,
        eventTimeMillis: Long,
    ) {
        if (keyCode != E01CenterKeyInterpreter.CENTER_KEY_CODE) return
        if (action == E01CenterKeyInterpreter.ACTION_DOWN) {
            mainHandler.removeCallbacks(resetPressedState)
            mainHandler.postDelayed(
                resetPressedState,
                E01CenterKeyInterpreter.DEFAULT_MAXIMUM_SHORT_PRESS_DURATION_MILLIS +
                    PRESSED_STATE_RESET_MARGIN_MILLIS,
            )
        } else {
            mainHandler.removeCallbacks(resetPressedState)
        }
        val workMode = Settings.System.getInt(
            applicationContext.contentResolver,
            WORK_MODE_SETTING,
            E01CenterKeyInterpreter.NORMAL_WORK_MODE,
        )
        when (interpreter.onKeyEvent(keyCode, action, eventTimeMillis, workMode)) {
            E01CenterKeyDecision.PLAY_PAUSE ->
                mainHandler.post {
                    if (sink?.submit(VehicleInput.MediaPlayPause) != true) {
                        report("E01 center-key input was not accepted")
                    }
                }
            E01CenterKeyDecision.BLOCKED_BY_WORK_MODE ->
                report("E01 center key left to HUD workMode=$workMode")
            E01CenterKeyDecision.TOO_LONG ->
                report("E01 center-key long press ignored")
            E01CenterKeyDecision.IGNORED -> Unit
        }
    }

    private fun transactCallback(service: IBinder, transaction: Int): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(REQUEST_INTERFACE_DESCRIPTOR)
            data.writeStrongBinder(keyCallback)
            if (!service.transact(transaction, data, reply, 0)) {
                false
            } else {
                reply.readException()
                true
            }
        } catch (error: Exception) {
            report(
                "E01 center-key callback transaction $transaction failed: " +
                    error.javaClass.simpleName,
            )
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun trustedServiceAvailable(): Boolean {
        val applicationInfo = runCatching {
            applicationContext.packageManager
                .getServiceInfo(SERVICE_COMPONENT, 0)
                .applicationInfo
        }.getOrNull()
        return isTrustedSystemService(applicationInfo)
    }

    private fun report(message: String) {
        Log.i(TAG, message)
        diagnostic(message)
    }

    companion object {
        private const val TAG = "geekplay-e01-input"
        private const val SERVICE_ACTION = "com.neusoft.HardKeyAidlInterface"
        private const val SERVICE_PACKAGE = "com.neusoft.optimus.wheeljack.popview"
        private const val SERVICE_CLASS =
            "com.neusoft.optimus.wheeljack.popview.filters.AppAidlService"
        private const val REQUEST_INTERFACE_DESCRIPTOR =
            "com.neusoft.optimus.wheeljack.popview.AIDL.IRequestInterface"
        private const val KEY_CALLBACK_DESCRIPTOR =
            "com.neusoft.optimus.wheeljack.popview.AIDL.IEcarxkeyInterface"
        private const val REGISTER_CALLBACK_TRANSACTION = 10
        private const val UNREGISTER_CALLBACK_TRANSACTION = 11
        private const val KEY_CALLBACK_TRANSACTION = 1
        private const val WORK_MODE_SETTING = "WORK_MODE"
        private const val PRESSED_STATE_RESET_MARGIN_MILLIS = 400L

        internal val SERVICE_COMPONENT = ComponentName(SERVICE_PACKAGE, SERVICE_CLASS)

        internal fun isTrustedSystemService(applicationInfo: ApplicationInfo?): Boolean =
            applicationInfo?.let(GkuiHeadUnitResolver::isSystemApplication) == true
    }
}
