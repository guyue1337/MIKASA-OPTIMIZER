package com.mikasa.optimizer.core

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Opens the decoded payment payload directly in WeChat / Alipay so the donor
 * does not have to scan the app's own screen with a second device.
 */
object PaymentAppLauncher {
    fun openWeChatHome(context: Context): Result<Unit> = runCatching {
        val intent = context.packageManager
            .getLaunchIntentForPackage("com.tencent.mm")
            ?: error("未安装微信")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun open(
        context: Context,
        kind: DonationQrDecoder.Kind,
        payload: String?,
    ): Result<Unit> = runCatching {
        val packageName = when (kind) {
            DonationQrDecoder.Kind.WECHAT -> "com.tencent.mm"
            DonationQrDecoder.Kind.ALIPAY -> "com.eg.android.AlipayGphone"
        }
        val candidates = buildList<Pair<String, String?>> {
            when (kind) {
                DonationQrDecoder.Kind.WECHAT -> {
                    when {
                        payload.isNullOrBlank() -> Unit
                        payload.startsWith("weixin://", ignoreCase = true) ||
                            payload.startsWith("wxp://", ignoreCase = true) ->
                            add(payload to packageName)
                        else -> Unit
                    }
                }
                DonationQrDecoder.Kind.ALIPAY -> {
                    when {
                        payload.isNullOrBlank() -> Unit
                        payload.startsWith("http://", ignoreCase = true) ||
                            payload.startsWith("https://", ignoreCase = true) -> {
                            add(
                                "alipays://platformapi/startapp?saId=10000007&qrcode=${
                                    Uri.encode(payload)
                                }" to packageName,
                            )
                            add(
                                "alipays://platformapi/startapp?appId=20000067&url=${
                                    Uri.encode(payload)
                                }" to packageName,
                            )
                            add(payload to packageName)
                            add(payload to null)
                        }
                        else -> add(payload to packageName)
                    }
                }
            }
        }
        var lastError: Exception? = null
        for ((uri, targetPackage) in candidates) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (targetPackage != null) {
                        setPackage(targetPackage)
                    }
                }
                if (intent.resolveActivity(context.packageManager) == null) {
                    lastError = IllegalStateException("未找到可处理该链接的应用")
                    continue
                }
                context.startActivity(intent)
                return@runCatching
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw IllegalStateException(
            when (kind) {
                DonationQrDecoder.Kind.WECHAT ->
                    "微信个人收款码不支持从外部直接跳转"
                DonationQrDecoder.Kind.ALIPAY ->
                    "未安装支付宝，或系统未允许打开收款页"
            },
            lastError,
        )
    }
}
