package com.pixelbridge.wear.ble

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.ArrayDeque

/**
 * Serializes BluetoothGatt operations so strictly one request is in-flight at a time.
 * Concurrent GATT writes/reads are the #1 cause of Android GATT Error 133 disconnects.
 */
class GattCommandQueue(
    private val tag: String = "GattCommandQueue",
    private val timeoutMs: Long = 6_000L
) {
    data class Command(
        val name: String,
        val action: () -> Boolean
    )

    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Command>()
    private var pending: Command? = null

    private val timeoutRunnable = Runnable {
        val timedOut = pending
        if (timedOut != null) {
            Log.w(tag, "GATT command timed out: ${timedOut.name}")
            pending = null
            advance()
        }
    }

    @Synchronized
    fun enqueue(name: String, action: () -> Boolean) {
        queue.addLast(Command(name, action))
        if (pending == null) {
            advance()
        }
    }

    @Synchronized
    fun completed(nameHint: String? = null) {
        handler.removeCallbacks(timeoutRunnable)
        if (pending != null) {
            if (nameHint != null) {
                Log.d(tag, "GATT command completed: $nameHint")
            }
            pending = null
            advance()
        }
    }

    @Synchronized
    fun clear() {
        handler.removeCallbacks(timeoutRunnable)
        queue.clear()
        pending = null
    }

    @Synchronized
    private fun advance() {
        val next = queue.pollFirst() ?: return
        pending = next
        handler.postDelayed(timeoutRunnable, timeoutMs)
        handler.post {
            if (pending !== next) return@post
            val started = try {
                next.action()
            } catch (t: Throwable) {
                Log.e(tag, "Exception executing GATT command ${next.name}", t)
                false
            }
            if (!started) {
                Log.w(tag, "GATT command failed to start: ${next.name}")
                completed(next.name)
            }
        }
    }
}
