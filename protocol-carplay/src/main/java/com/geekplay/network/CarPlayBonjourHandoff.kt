package com.geekplay.network

/** One display handoff per CarPlay session; the next publisher must wait for the old one. */
internal class CarPlayBonjourHandoff {
    private var retiring: Thread? = null

    @Synchronized
    fun retire(close: () -> Unit) {
        awaitClosed()
        retiring = Thread(close, "carplay-bonjour-close").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun awaitClosed() {
        val worker = retiring ?: return
        var interrupted = false
        try {
            while (true) {
                try {
                    worker.join()
                    retiring = null
                    return
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }
}
