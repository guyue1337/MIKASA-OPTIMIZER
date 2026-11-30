package com.mikasa.optimizer.core

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DonationLauncher {
    suspend fun openDirect(context: Context): Result<DonationQrDecoder.Kind> =
        withContext(Dispatchers.IO) {
            val installed = DonationQrDecoder.Kind.entries
                .filter { isInstalled(context, it) }
            val order = buildList {
                if (DonationQrDecoder.Kind.ALIPAY in installed) {
                    add(DonationQrDecoder.Kind.ALIPAY)
                }
                if (DonationQrDecoder.Kind.WECHAT in installed) {
                    add(DonationQrDecoder.Kind.WECHAT)
                }
            }
            var lastError: Throwable? = null
            for (kind in order) {
                val qr = try {
                    DonationQrDecoder.decode(context, kind).getOrThrow()
                } catch (error: Throwable) {
                    lastError = error
                    continue
                }
                val payload = QrPayloadDecoder.decode(qr)
                val opened = PaymentAppLauncher.open(context, kind, payload)
                if (opened.isSuccess) {
                    return@withContext Result.success(kind)
                }
                lastError = opened.exceptionOrNull()
            }
            Result.failure(
                IllegalStateException(
                    lastError?.message ?: "未找到可用的支付宝或微信客户端",
                    lastError,
                ),
            )
        }

    private fun isInstalled(
        context: Context,
        kind: DonationQrDecoder.Kind,
    ): Boolean {
        val packageName = when (kind) {
            DonationQrDecoder.Kind.WECHAT -> "com.tencent.mm"
            DonationQrDecoder.Kind.ALIPAY -> "com.eg.android.AlipayGphone"
        }
        return try {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
