package com.example.eslschrijver.design

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.oned.Code128Writer
import com.google.zxing.oned.EAN13Writer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** QR-codes en streepjescodes, met een vakje of streep per pixel. */
object Codes {
    const val QR = 0
    const val CODE_128 = 1
    const val EAN = 2

    private val cache = object : LinkedHashMap<Pair<Int, String>, BitMatrix?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int, String>, BitMatrix?>) = size > 12
    }

    /** null als deze inhoud niet in dit soort code past. */
    @Synchronized
    fun matrix(kind: Int, text: String): BitMatrix? {
        val key = kind to text
        if (key !in cache) cache[key] = create(kind, text)
        return cache[key]
    }

    private fun create(kind: Int, text: String): BitMatrix? = try {
        when {
            text.isEmpty() -> null
            kind == CODE_128 -> Code128Writer().encode(text, BarcodeFormat.CODE_128, 0, 1)
            kind == EAN -> EAN13Writer().encode(text.trim(), BarcodeFormat.EAN_13, 0, 1)
            else -> {
                val hints = mutableMapOf<EncodeHintType, Any>(
                    EncodeHintType.MARGIN to 2, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L,
                )
                if (text.any { it.code > 0xFF }) hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
                QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
            }
        }
    } catch (_: WriterException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Inhoud waarmee een telefoon na het scannen verbinding maakt met wifi. */
    fun wifi(name: String, password: String): String {
        fun escape(s: String) = s.replace(Regex("([\\\\;,:\"])"), "\\\\$1")
        return if (password.isEmpty()) "WIFI:T:nopass;S:${escape(name)};;"
        else "WIFI:T:WPA;S:${escape(name)};P:${escape(password)};;"
    }
}
