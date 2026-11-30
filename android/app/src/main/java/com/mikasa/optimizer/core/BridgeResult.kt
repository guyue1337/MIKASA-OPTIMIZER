package com.mikasa.optimizer.core

sealed interface BridgeResult<out T> {
    data class Success<T>(val value: T) : BridgeResult<T>

    data class Unavailable(
        val message: String = CORE_NOT_READY_MESSAGE,
    ) : BridgeResult<Nothing>

    data class Failure(
        val code: String,
        val message: String,
    ) : BridgeResult<Nothing>
}

const val CORE_NOT_READY_MESSAGE = "核心未就绪：等待 UniFFI Kotlin binding 接入"

inline fun <T> BridgeResult<T>.onSuccess(block: (T) -> Unit): BridgeResult<T> {
    if (this is BridgeResult.Success) block(value)
    return this
}

fun BridgeResult<*>.displayMessage(): String? = when (this) {
    is BridgeResult.Success -> null
    is BridgeResult.Unavailable -> message
    is BridgeResult.Failure -> "$code：$message"
}
