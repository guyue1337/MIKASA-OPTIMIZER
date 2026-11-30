package com.mikasa.optimizer.core

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Adds the Android host network probe on top of any engine bridge.
 *
 * Public-IP / carrier detection is a platform capability and does not need the
 * native scan executor, so it keeps working even when libmikasa_ffi.so could not
 * be loaded. The delegate owns every other core operation unchanged.
 */
class PlatformNetworkEngineBridge(
    private val delegate: MikasaEngineBridge,
    context: Context,
) : MikasaEngineBridge by delegate {

    private val appContext = context.applicationContext

    @Volatile
    private var cachedNetwork: NetworkInfo? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    override suspend fun detectNetwork(force: Boolean): BridgeResult<NetworkInfo> =
        withContext(Dispatchers.IO) {
            val now = SystemClock.elapsedRealtime()
            val cached = cachedNetwork
            if (!force && cached != null && now - cachedAtMs < CACHE_TTL_MS) {
                return@withContext BridgeResult.Success(cached)
            }

            runCatching { AndroidNetworkDetector.detect(appContext) }
                .fold(
                    onSuccess = { info ->
                        cachedNetwork = info
                        cachedAtMs = now
                        BridgeResult.Success(info)
                    },
                    onFailure = { error ->
                        BridgeResult.Failure(
                            code = "NETWORK_DETECT_FAILED",
                            message = error.message ?: "网络检测失败，请检查网络或代理",
                        )
                    },
                )
        }

    private companion object {
        const val CACHE_TTL_MS = 60_000L
    }
}
