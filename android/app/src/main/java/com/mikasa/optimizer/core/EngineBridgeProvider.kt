package com.mikasa.optimizer.core

import android.content.Context

object EngineBridgeProvider {
    @Volatile
    private var bridge: MikasaEngineBridge? = null

    @Volatile
    private var lastError: String? = null

    fun get(context: Context): MikasaEngineBridge = bridge ?: synchronized(this) {
        bridge ?: loadBridge(context.applicationContext).also { bridge = it }
    }

    fun lastLoadError(): String? = lastError

    /**
     * Replace this in the future with the UniFFI-generated adapter.
     * The UI must keep depending only on MikasaEngineBridge.
     */
    fun install(engineBridge: MikasaEngineBridge) {
        bridge = engineBridge
    }

    private fun loadBridge(context: Context): MikasaEngineBridge {
        val native = MikasaFfiEngineBridge.create(context)
        val delegate = native.fold(
            onSuccess = { it },
            onFailure = { error ->
                lastError = error.message ?: error::class.java.simpleName
                CoreNotReadyEngineBridge()
            },
        )
        return PlatformNetworkEngineBridge(delegate, context)
    }
}
