package com.tankxu.aethertv

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream

/** 手机遥控地址的二维码：手机相机扫一下就能打开 */
object Qr {
    fun bitmap(text: String, moduleSize: Int = 8): Bitmap {
        // 宽高传 0 得到每个码点 1 像素的最小矩阵，再自己按整数倍放大，边缘不会糊
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
        val size = m.width * moduleSize
        val pixels = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) {
            pixels[y * size + x] = if (m[x / moduleSize, y / moduleSize]) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    fun dataUrl(text: String): String {
        val out = ByteArrayOutputStream()
        bitmap(text).compress(Bitmap.CompressFormat.PNG, 100, out)
        return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
