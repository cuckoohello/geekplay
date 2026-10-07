package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.IInterface
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

internal class E01CenterKeyBridge(
    context: Context,
    private val onPlayPause: (eventTimeMs: Long) -> Unit,
    private val onDiagnostic: (String) -> Unit = {},
) {
    private val applicationContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val interpreter = E01CenterKeyInterpreter()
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
                        eventTimeMs = SystemClock.elapsedRealtime(),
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
                Log.w(TAG, "E01 center-key bridge connected without a binder")
                onDiagnostic("E01 center-key bridge unavailable")
                return
            }
            requestBinder = service
            registered = transactCallback(service, REGISTER_CALLBACK_TRANSACTION)
            val message = if (registered) {
                "E01 center-key bridge connected"
            } else {
                "E01 center-key bridge registration was rejected"
            }
            Log.i(TAG, message)
            onDiagnostic(message)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            requestBinder = null
            registered = false
            interpreter.reset()
            mainHandler.removeCallbacks(resetPressedState)
            Log.w(TAG, "E01 center-key bridge disconnected")
            onDiagnostic("E01 center-key bridge disconnected")
        }
    }

    fun start(): Boolean {
        if (bound) return true
        val intent = Intent(SERVICE_ACTION).setComponent(
            ComponentName(SERVICE_PACKAGE, SERVICE_CLASS),
        )
        return try {
            applicationContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
                .also { isBound ->
                    bound = isBound
                    if (!isBound) Log.d(TAG, "E01 PopView key service is unavailable")
                }
        } catch (error: RuntimeException) {
            Log.d(TAG, "Could not bind E01 PopView key service", error)
            false
        }
    }

    fun stop() {
        mainHandler.removeCallbacks(resetPressedState)
        interpreter.reset()
        val service = requestBinder
        if (registered && service != null) {
            transactCallback(service, UNREGISTER_CALLBACK_TRANSACTION)
        }
        registered = false
        requestBinder = null
        if (bound) {
            runCatching { applicationContext.unbindService(serviceConnection) }
        }
        bound = false
    }

    private fun handleKeyEvent(
        keyCode: Int,
        action: Int,
        eventTimeMs: Long,
    ) {
        if (keyCode != E01CenterKeyInterpreter.CENTER_KEY_CODE) return
        if (action == E01CenterKeyInterpreter.ACTION_DOWN) {
            mainHandler.removeCallbacks(resetPressedState)
            mainHandler.postDelayed(
                resetPressedState,
                E01CenterKeyInterpreter.DEFAULT_MAXIMUM_SHORT_PRESS_DURATION_MS + 400L,
            )
        } else {
            mainHandler.removeCallbacks(resetPressedState)
        }
        val workMode = Settings.System.getInt(
            applicationContext.contentResolver,
            WORK_MODE_SETTING,
            E01CenterKeyInterpreter.NORMAL_WORK_MODE,
        )
        when (interpreter.onKeyEvent(keyCode, action, eventTimeMs, workMode)) {
            E01CenterKeyDecision.PLAY_PAUSE -> {
                mainHandler.post { onPlayPause(eventTimeMs) }
            }

            E01CenterKeyDecision.BLOCKED_BY_WORK_MODE -> {
                onDiagnostic("E01 center key left to HUD workMode=$workMode")
            }

            E01CenterKeyDecision.TOO_LONG -> {
                onDiagnostic("E01 center-key long press ignored")
            }

            E01CenterKeyDecision.IGNORED -> Unit
        }
    }

    private fun transactCallback(
        service: IBinder,
        transaction: Int,
    ): Boolean {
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
            Log.w(TAG, "E01 PopView callback transaction $transaction failed", error)
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    companion object {
        private const val TAG = "xcertplay-e01-keys"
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
    }
}
