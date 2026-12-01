package rsv.squitv.data.pairing

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

class PairingQr(link: String) {
    private val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 1, 1)
    val size: Int get() = matrix.width

    operator fun get(x: Int, y: Int): Boolean = matrix[x, y]
}
