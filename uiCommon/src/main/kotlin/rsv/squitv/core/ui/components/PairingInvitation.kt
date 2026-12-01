package rsv.squitv.core.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import rsv.squitv.data.pairing.PairingQr

@Suppress("DEPRECATION")
@Composable
fun PairingInvitation(link: String, copyLabel: String = "Copiar link", copiedLabel: String = "Link copiado",
    qrDescription: String = "QR code do login pela rede local") {
    val qr = remember(link) { PairingQr(link) }
    val clipboard = LocalClipboardManager.current
    var copied by remember(link) { mutableStateOf(false) }
    Canvas(Modifier.size(176.dp).semantics { contentDescription = qrDescription }) {
        drawRect(Color.White)
        val module = floor(size.minDimension / qr.size).coerceAtLeast(1f)
        val xOffset = floor((size.width - module * qr.size) / 2f)
        val yOffset = floor((size.height - module * qr.size) / 2f)
        for (y in 0 until qr.size) {
            for (x in 0 until qr.size) {
                if (qr[x, y]) drawRect(Color.Black, Offset(xOffset + x * module, yOffset + y * module),
                    Size(module, module))
            }
        }
    }
    TextButton(onClick = {
        clipboard.setText(AnnotatedString(link))
        copied = true
    }) { Text(if (copied) copiedLabel else copyLabel) }
}
