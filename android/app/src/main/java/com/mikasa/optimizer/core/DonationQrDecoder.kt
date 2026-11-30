package com.mikasa.optimizer.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.mikasa.optimizer.BuildConfig
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Decrypts the creator's payment QR assets with the same envelope used by the
 * Windows client: "MKSQ1" + 12-byte nonce + AES-256-GCM ciphertext, with
 * "mikasa-donation:<kind>" as AAD.
 *
 * The key is injected at build time from MIKASA_DONATE_KEY and is never stored
 * in the repository. If the key or a valid asset is missing, the UI reports the
 * real reason instead of showing a placeholder QR.
 */
object DonationQrDecoder {
    private const val MAGIC = "MKSQ1"
    private const val NONCE_LENGTH = 12
    private const val TAG_BITS = 128

    enum class Kind(val assetName: String, val label: String) {
        WECHAT("wechat", "微信支付"),
        ALIPAY("alipay", "支付宝"),
    }

    fun decode(context: Context, kind: Kind): Result<Bitmap> = runCatching {
        val keyText = BuildConfig.MIKASA_DONATE_KEY.trim()
        require(keyText.isNotEmpty()) {
            "源码公开版未附带收款码，请使用作者发布的正式安装包"
        }

        val key = Base64.decode(keyText, Base64.DEFAULT)
        require(key.size == 32) { "打赏码密钥长度无效" }

        val payload = context.assets
            .open("donation/${kind.assetName}.bin")
            .use { it.readBytes() }
        require(payload.size >= MAGIC.length + NONCE_LENGTH + 16) {
            "打赏码数据损坏或版本不兼容"
        }
        require(
            String(payload, 0, MAGIC.length, Charsets.US_ASCII) == MAGIC,
        ) {
            "打赏码数据损坏或版本不兼容"
        }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_BITS, payload, MAGIC.length, NONCE_LENGTH),
        )
        cipher.updateAAD("mikasa-donation:${kind.assetName}".toByteArray(Charsets.UTF_8))

        val plain = cipher.doFinal(
            payload,
            MAGIC.length + NONCE_LENGTH,
            payload.size - MAGIC.length - NONCE_LENGTH,
        )
        require(
            plain.size >= 8 &&
                plain[0] == 0x89.toByte() &&
                plain[1] == 'P'.code.toByte() &&
                plain[2] == 'N'.code.toByte() &&
                plain[3] == 'G'.code.toByte(),
        ) {
            "打赏码解密结果不是有效图片"
        }

        requireNotNull(BitmapFactory.decodeByteArray(plain, 0, plain.size)) {
            "打赏码图片解析失败"
        }
    }
}
