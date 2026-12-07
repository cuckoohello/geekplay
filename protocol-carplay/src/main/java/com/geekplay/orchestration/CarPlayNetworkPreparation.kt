package com.geekplay.orchestration

import com.geekplay.platform.android.network.HeadUnitNetworkLease
import com.geekplay.platform.android.network.HeadUnitNetworkException
import com.geekplay.platform.android.network.HeadUnitNetworkFailureReason
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch

/** Owns a network acquisition while RFCOMM is connecting, including late results on cancellation. */
internal class CarPlayNetworkPreparation(
    acquire: () -> HeadUnitNetworkLease,
) : Closeable {
    private val lock = Any()
    private val finished = CountDownLatch(1)
    private var cancelled = false
    private var lease: HeadUnitNetworkLease? = null
    private var failure: Throwable? = null
    private var releaseFailure: IOException? = null
    private val worker = Thread(
        {
            try {
                val acquired = acquire()
                val discard = synchronized(lock) {
                    if (cancelled) true else {
                        lease = acquired
                        false
                    }
                }
                if (discard) release(acquired)
            } catch (error: Throwable) {
                synchronized(lock) {
                    failure = error
                    if (error is HeadUnitNetworkException && error.reason == HeadUnitNetworkFailureReason.RELEASE_FAILED) {
                        releaseFailure = error
                    }
                }
            } finally {
                finished.countDown()
            }
        },
        "carplay-network-prepare",
    ).apply {
        isDaemon = true
        start()
    }

    /** Transfers ownership to the controller exactly once. */
    fun await(): HeadUnitNetworkLease {
        finished.await()
        return synchronized(lock) {
            if (cancelled) throw IOException("Wireless network preparation cancelled")
            failure?.let { throw it }
            checkNotNull(lease) { "Wireless network lease already claimed" }.also { lease = null }
        }
    }

    /** Called off-main; does not return until an in-flight backend has disposed its late result. */
    @Synchronized
    override fun close() {
        val unclaimed = synchronized(lock) {
            cancelled = true
            lease.also { lease = null }
        }
        if (finished.count != 0L) worker.interrupt()
        if (unclaimed != null) release(unclaimed)
        var interrupted = false
        while (true) {
            try {
                finished.await()
                break
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
        synchronized(lock) { releaseFailure }?.let { throw it }
    }

    private fun release(acquired: HeadUnitNetworkLease) {
        val error = try {
            val outcome = acquired.close()
            if (outcome.completed) null else IOException(
                outcome.failures.joinToString { "${it.resource}: ${it.detail}" },
            )
        } catch (error: Exception) {
            IOException("Could not release pending wireless network", error)
        }
        if (error != null) synchronized(lock) { releaseFailure = error }
    }
}
