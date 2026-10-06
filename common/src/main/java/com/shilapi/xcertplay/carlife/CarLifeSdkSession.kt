package com.shilapi.xcertplay.carlife

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.view.View
import dalvik.system.DexClassLoader
import java.io.Closeable
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.LinkedHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean

internal interface CarLifeSdkListener {
    fun onAttached()
    fun onReattached()
    fun onProgress(progressPercent: Int)
    fun onEstablished()
    fun onFirstVideoPacket()
    fun onDetached()
    fun onAuthenticationFailed()
    fun onVersionUnsupported()
    fun onConnectException(exceptionType: Int)
    fun onUsbPermissionResult(granted: Boolean)
    fun onRuntimeFailure(error: Throwable)
}

internal interface CarLifeSdkSession : Closeable {
    val projectionView: View
    fun start()
    fun attachWireless(phoneIp: String) {
        throw UnsupportedOperationException("This CarLife session does not support wireless IP attachment")
    }
    fun onResume()
    fun onPause()
}

internal fun interface CarLifeSdkSessionFactory {
    fun create(
        context: Activity,
        transport: CarLifeTransport,
        listener: CarLifeSdkListener,
    ): CarLifeSdkSession
}

internal object ReflectiveCarLifeSdkSessionFactory : CarLifeSdkSessionFactory {
    override fun create(
        context: Activity,
        transport: CarLifeTransport,
        listener: CarLifeSdkListener,
    ): CarLifeSdkSession = ReflectiveCarLifeSdkSession(context, transport, listener)
}

private class ReflectiveCarLifeSdkSession(
    private val activity: Activity,
    private val transport: CarLifeTransport,
    private val listener: CarLifeSdkListener,
) : CarLifeSdkSession {
    private val closed = AtomicBoolean(false)
    private val firstVideoPacket = AtomicBoolean(false)
    private val wirelessAttached = AtomicBoolean(false)
    private lateinit var classLoader: DexClassLoader
    private lateinit var engine: Any
    private lateinit var messageInterface: Class<*>
    private lateinit var messageProxy: Any
    private lateinit var progressHandler: Any
    private lateinit var progressSet: MutableSet<Any>
    private lateinit var progressProxy: Any
    override lateinit var projectionView: View
        private set

    init {
        try {
            val appContext = activity.applicationContext
            val sdkContext = CarLifeSdkContext(appContext, listener::onUsbPermissionResult)
            val sdkFile = CarLifeSdkArtifact.prepare(appContext)
            val optimizedDirectory = File(appContext.codeCacheDir, "carlife-opt").apply {
                if (!isDirectory && !mkdirs()) {
                    throw CarLifeSdkException(
                        CarLifeFailureKind.SDK_LOAD,
                        "Could not create the CarLife optimized-code directory",
                    )
                }
            }
            classLoader = DexClassLoader(
                sdkFile.absolutePath,
                optimizedDirectory.absolutePath,
                null,
                activity.classLoader,
            )
            val engineClass = classLoader.loadClass(ENGINE_CLASS)
            val features = linkedMapOf<String, Int>(
                "USB_MTU" to 16_384,
                "I_FRAME_INTERVAL" to 300,
                "CONNECT_TYPE" to transport.sdkConnectType,
            )
            val configs = linkedMapOf<String, Any>(
                "CONFIG_LOG_LEVEL" to 3,
                "CONFIG_USE_ASYNC_USB_MODE" to true,
                "VEHICLE_PROTOCOL_VERSION" to 4,
                "CONFIG_CONTENT_ENCRYPTION" to false,
                "CONFIG_BLUETOOTH_AUDIO" to false,
                "CONFIG_USE_BT_VOICE" to false,
                "CONFIG_SAVE_AUDIO_FILE" to false,
                "CONFIG_SAVE_VIDEO_FILE" to false,
                "MUSIC_MODULE_SDK" to true,
                "NAV_MODULE_SDK" to true,
                "VR_MODULE_SDK" to true,
            )
            engine = engineClass.getConstructor(
                Context::class.java,
                String::class.java,
                String::class.java,
                Map::class.java,
                Class::class.java,
                Map::class.java,
            ).newInstance(
                sdkContext,
                OEM_CHANNEL,
                NON_DEVICE_CUID,
                LinkedHashMap(features),
                activity.javaClass,
                LinkedHashMap(configs),
            )
            setSdkSingleton(engine)
            configureDisplay(engine)

            messageInterface = classLoader.loadClass(MESSAGE_LISTENER_INTERFACE)
            messageProxy = Proxy.newProxyInstance(
                classLoader,
                arrayOf(messageInterface),
                ::handleMessageListener,
            )
            engine.javaClass.getMethod("B", messageInterface).invoke(engine, messageProxy)

            progressHandler = requireNotNull(
                engine.javaClass.findField("J").get(engine),
            )
            @Suppress("UNCHECKED_CAST")
            progressSet = progressHandler.javaClass.findField("f")
                .get(progressHandler) as MutableSet<Any>
            val progressInterface = classLoader.loadClass(PROGRESS_LISTENER_INTERFACE)
            progressProxy = Proxy.newProxyInstance(
                classLoader,
                arrayOf(progressInterface),
                ::handleProgressListener,
            )
            synchronized(progressHandler) {
                progressSet.add(progressProxy)
            }

            val viewClass = classLoader.loadClass(PROJECTION_VIEW_CLASS)
            projectionView = viewClass.getConstructor(
                Context::class.java,
                AttributeSet::class.java,
            ).newInstance(activity, null) as View
        } catch (error: Throwable) {
            cleanupAfterFailedInitialization()
            throw mapLoadFailure(error)
        }
    }

    override fun start() {
        if (closed.get()) return
        if (transport == CarLifeTransport.WIFI_DIRECT) return
        try {
            val manager = engine.javaClass.findField("G").get(engine)
            manager.javaClass.getMethod("k").invoke(manager)
        } catch (error: Throwable) {
            listener.onRuntimeFailure(error.unwrapReflection())
        }
    }

    override fun attachWireless(phoneIp: String) {
        check(transport == CarLifeTransport.WIFI_DIRECT) {
            "Wireless IP attachment requires the CarLife Type 9 transport"
        }
        if (closed.get() || !wirelessAttached.compareAndSet(false, true)) return
        try {
            val manager = engine.javaClass.findField("G").get(engine)
            @Suppress("UNCHECKED_CAST")
            val transports = manager.javaClass.findField("f1200f").get(manager) as List<Any>
            val instantTransport = transports.singleOrNull {
                it.javaClass.name == INSTANT_TRANSPORT_CLASS
            } ?: throw CarLifeSdkException(
                CarLifeFailureKind.SDK_LOAD,
                "CarLife Type 9 transport is unavailable",
            )
            val channelTransport = instantTransport.javaClass.getMethod("h")
                .invoke(instantTransport)
            channelTransport.javaClass.getMethod("d", String::class.java)
                .invoke(channelTransport, phoneIp)
            instantTransport.javaClass.getMethod("c").invoke(instantTransport)
        } catch (error: Throwable) {
            wirelessAttached.set(false)
            throw error.unwrapReflection()
        }
    }

    override fun onResume() {
        (projectionView as? GLSurfaceView)?.onResume()
    }

    override fun onPause() {
        (projectionView as? GLSurfaceView)?.onPause()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { (projectionView as? GLSurfaceView)?.onPause() }
        runCatching {
            synchronized(progressHandler) {
                progressSet.remove(progressProxy)
            }
        }
        runCatching {
            engine.javaClass.getMethod("l0", messageInterface).invoke(engine, messageProxy)
        }
        runCatching {
            val viewListeners = engine.javaClass.findField("I").get(engine)
            @Suppress("UNCHECKED_CAST")
            synchronized(engine) {
                (viewListeners as? MutableSet<Any>)?.remove(projectionView)
            }
        }
        runCatching {
            engine.javaClass.getMethod("D0", android.view.Surface::class.java)
                .invoke(engine, null)
        }
        runCatching {
            engine.javaClass.getMethod("l", Boolean::class.javaPrimitiveType)
                .invoke(engine, false)
        }
        runCatching { engine.javaClass.getMethod("c").invoke(engine) }
        if (transport == CarLifeTransport.WIFI_DIRECT) {
            unregisterType9Receiver()
        }
        shutdownExecutor("u")
        shutdownExecutor("v")
        clearSdkSingleton(engine)
    }

    private fun configureDisplay(engine: Any) {
        val metrics = activity.resources.displayMetrics
        val width = maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtMost(1920)
        val height = minOf(metrics.widthPixels, metrics.heightPixels).coerceAtMost(1080)
        val displaySpecClass = classLoader.loadClass(DISPLAY_SPEC_CLASS)
        val displaySpec = displaySpecClass.getConstructor(
            Context::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        ).newInstance(activity.applicationContext, width, height, 30)
        engine.javaClass.getMethod("v0", displaySpecClass).invoke(engine, displaySpec)
    }

    private fun handleMessageListener(
        proxy: Any,
        method: Method,
        arguments: Array<out Any?>?,
    ): Any? {
        objectMethod(proxy, method, arguments)?.let { return it }
        try {
            when (method.name) {
                "onConnectionAttached" -> listener.onAttached()
                "onConnectionReattached" -> listener.onReattached()
                "onConnectionEstablished" -> listener.onEstablished()
                "onConnectionDetached" -> listener.onDetached()
                "onConnectionAuthenFailed" -> listener.onAuthenticationFailed()
                "onConnectionVersionNotSupprt" -> listener.onVersionUnsupported()
                "a0" -> inspectIncomingMessage(arguments?.getOrNull(1))
            }
        } catch (error: Throwable) {
            listener.onRuntimeFailure(error.unwrapReflection())
        }
        return defaultReturn(method.returnType)
    }

    private fun handleProgressListener(
        proxy: Any,
        method: Method,
        arguments: Array<out Any?>?,
    ): Any? {
        objectMethod(proxy, method, arguments)?.let { return it }
        if (method.name == "o") {
            (arguments?.firstOrNull() as? Number)?.toInt()?.let(listener::onProgress)
        }
        return defaultReturn(method.returnType)
    }

    private fun inspectIncomingMessage(message: Any?) {
        if (message == null) return
        val serviceType = message.javaClass.getMethod("m").invoke(message) as Int
        when (serviceType) {
            CONNECT_EXCEPTION_SERVICE -> {
                val payload = message.javaClass.getMethod("k").invoke(message) ?: return
                val exceptionType = payload.javaClass.getMethod("getExceptionType")
                    .invoke(payload) as Int
                listener.onConnectException(exceptionType)
            }
            VIDEO_DATA_SERVICE -> {
                if (firstVideoPacket.compareAndSet(false, true)) {
                    listener.onFirstVideoPacket()
                }
            }
        }
    }

    private fun shutdownExecutor(fieldName: String) {
        runCatching {
            (engine.javaClass.findField(fieldName).get(engine) as? ExecutorService)?.shutdownNow()
        }
    }

    private fun unregisterType9Receiver() {
        runCatching {
            val manager = engine.javaClass.findField("G").get(engine)
            @Suppress("UNCHECKED_CAST")
            val transports = manager.javaClass.findField("f1200f").get(manager) as List<Any>
            val instantTransport = transports.single {
                it.javaClass.name == INSTANT_TRANSPORT_CLASS
            }
            val lazyBootstrap = instantTransport.javaClass.findField("f1249d")
                .get(instantTransport)
            val bootstrap = lazyBootstrap.javaClass.getMethod("getValue")
                .invoke(lazyBootstrap)
            val receiver = bootstrap.javaClass.findField("f1233c")
                .get(bootstrap) as BroadcastReceiver
            activity.applicationContext.unregisterReceiver(receiver)
        }
    }

    private fun cleanupAfterFailedInitialization() {
        if (::progressHandler.isInitialized && ::progressSet.isInitialized &&
            ::progressProxy.isInitialized
        ) {
            runCatching {
                synchronized(progressHandler) {
                    progressSet.remove(progressProxy)
                }
            }
        }
        if (::engine.isInitialized && ::messageInterface.isInitialized &&
            ::messageProxy.isInitialized
        ) {
            runCatching {
                engine.javaClass.getMethod("l0", messageInterface)
                    .invoke(engine, messageProxy)
            }
        }
        if (::engine.isInitialized) {
            runCatching {
                engine.javaClass.getMethod("l", Boolean::class.javaPrimitiveType)
                    .invoke(engine, false)
            }
            runCatching { engine.javaClass.getMethod("c").invoke(engine) }
            if (transport == CarLifeTransport.WIFI_DIRECT) {
                unregisterType9Receiver()
            }
            shutdownExecutor("u")
            shutdownExecutor("v")
            if (::classLoader.isInitialized) clearSdkSingleton(engine)
        }
    }

    private fun setSdkSingleton(value: Any) {
        val singletonClass = classLoader.loadClass(SINGLETON_CLASS)
        singletonClass.findField("a").set(null, value)
    }

    private fun clearSdkSingleton(value: Any) {
        runCatching {
            val singletonClass = classLoader.loadClass(SINGLETON_CLASS)
            val field = singletonClass.findField("a")
            if (field.get(null) === value) field.set(null, null)
        }
    }

    private fun mapLoadFailure(error: Throwable): CarLifeSdkException {
        val unwrapped = error.unwrapReflection()
        if (unwrapped is CarLifeSdkException) return unwrapped
        return CarLifeSdkException(
            CarLifeFailureKind.SDK_LOAD,
            "CarLife SDK could not be initialized: ${unwrapped.javaClass.simpleName}",
            unwrapped,
        )
    }

    private fun objectMethod(
        proxy: Any,
        method: Method,
        arguments: Array<out Any?>?,
    ): Any? = when (method.name) {
        "equals" -> proxy === arguments?.firstOrNull()
        "hashCode" -> System.identityHashCode(proxy)
        "toString" -> "GeekPlayCarLifeProxy(${method.declaringClass.simpleName})"
        else -> null
    }

    private fun defaultReturn(type: Class<*>): Any? = when (type) {
        Boolean::class.javaPrimitiveType -> false
        Byte::class.javaPrimitiveType -> 0.toByte()
        Short::class.javaPrimitiveType -> 0.toShort()
        Int::class.javaPrimitiveType -> 0
        Long::class.javaPrimitiveType -> 0L
        Float::class.javaPrimitiveType -> 0f
        Double::class.javaPrimitiveType -> 0.0
        Char::class.javaPrimitiveType -> '\u0000'
        else -> null
    }

    private fun Class<*>.findField(name: String): Field {
        var current: Class<*>? = this
        while (current != null) {
            try {
                return current.getDeclaredField(name).apply { isAccessible = true }
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        throw NoSuchFieldException("$name on $this")
    }

    private fun Throwable.unwrapReflection(): Throwable {
        var current = this
        while (current is InvocationTargetException && current.targetException != null) {
            current = current.targetException
        }
        return current
    }

    companion object {
        private const val OEM_CHANNEL = "20352101"
        private const val NON_DEVICE_CUID = "12345678"
        private const val CONNECT_EXCEPTION_SERVICE = 65591
        private const val VIDEO_DATA_SERVICE = 131073

        private const val ENGINE_CLASS =
            "d.b.a.a.p.h"
        private const val SINGLETON_CLASS =
            "d.b.a.a.p.b"
        private const val MESSAGE_LISTENER_INTERFACE =
            "d.b.a.a.o.i.b"
        private const val PROGRESS_LISTENER_INTERFACE =
            "d.b.a.a.p.d"
        private const val DISPLAY_SPEC_CLASS =
            "d.b.a.a.q.e.a"
        private const val PROJECTION_VIEW_CLASS =
            "com.baidu.carlife.sdk.receiver.view.RemoteDisplayGLView"
        private const val INSTANT_TRANSPORT_CLASS =
            "d.b.a.a.p.o.e.b"
    }
}
