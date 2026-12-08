package com.example.bluetooth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * FIFO serial operation queue for BLE GATT client & server operations.
 * Guarantees only one GATT operation executes at a time and waits for its callback
 * (or a bounded timeout) before proceeding to the next operation.
 */
class GattOperationQueue(
    private val onLog: (BluetoothLogLevel, String) -> Unit
) {
    private data class QueuedOperation(
        val name: String,
        val action: () -> Boolean,
        val completion: CompletableDeferred<Boolean>
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val channel = Channel<QueuedOperation>(Channel.UNLIMITED)

    @Volatile
    private var activeCallbackSignal: CompletableDeferred<Boolean>? = null

    init {
        scope.launch {
            for (op in channel) {
                val callbackSignal = CompletableDeferred<Boolean>()
                activeCallbackSignal = callbackSignal

                val initiated = try {
                    op.action()
                } catch (e: SecurityException) {
                    onLog(BluetoothLogLevel.ERROR, "GATT op '${op.name}' permission error: ${e.message}")
                    false
                } catch (e: Exception) {
                    onLog(BluetoothLogLevel.ERROR, "GATT op '${op.name}' failed: ${e.message}")
                    false
                }

                val result = if (!initiated) {
                    activeCallbackSignal = null
                    false
                } else {
                    val completed = withTimeoutOrNull(2500L) {
                        callbackSignal.await()
                    }
                    activeCallbackSignal = null
                    if (completed == null) {
                        onLog(BluetoothLogLevel.WARN, "GATT op '${op.name}' timed out waiting for callback")
                        false
                    } else {
                        completed
                    }
                }
                op.completion.complete(result)
            }
        }
    }

    suspend fun enqueue(name: String, action: () -> Boolean): Boolean {
        val completion = CompletableDeferred<Boolean>()
        channel.send(QueuedOperation(name, action, completion))
        return completion.await()
    }

    fun onOperationCompleted(success: Boolean = true) {
        activeCallbackSignal?.complete(success)
    }

    fun cancelPending() {
        activeCallbackSignal?.complete(false)
        activeCallbackSignal = null
        while (true) {
            val pending = channel.tryReceive().getOrNull() ?: break
            pending.completion.complete(false)
        }
    }
}
