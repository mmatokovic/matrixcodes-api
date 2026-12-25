package dev.mmatokovic.matrixcodesapi.codec

import com.google.zxing.BarcodeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import java.util.Locale

/** Explicit ZXing MultiFormatWriter/MultiFormatReader capabilities, not all barcode standards. */
enum class CodeFormat(
    val zxing: BarcodeFormat,
    val writable: Boolean,
) {
    QR_CODE(BarcodeFormat.QR_CODE, true),
    DATA_MATRIX(BarcodeFormat.DATA_MATRIX, true),
    AZTEC(BarcodeFormat.AZTEC, true),
    PDF_417(BarcodeFormat.PDF_417, true),
    CODE_128(BarcodeFormat.CODE_128, true),
    CODE_39(BarcodeFormat.CODE_39, true),
    CODE_93(BarcodeFormat.CODE_93, true),
    CODABAR(BarcodeFormat.CODABAR, true),
    EAN_8(BarcodeFormat.EAN_8, true),
    EAN_13(BarcodeFormat.EAN_13, true),
    UPC_A(BarcodeFormat.UPC_A, true),
    UPC_E(BarcodeFormat.UPC_E, true),
    ITF(BarcodeFormat.ITF, true),
    MAXICODE(BarcodeFormat.MAXICODE, false),
    RSS_14(BarcodeFormat.RSS_14, false),
    RSS_EXPANDED(BarcodeFormat.RSS_EXPANDED, false),
    ;

    val value get() = name.lowercase(Locale.ROOT).replace("_", "")

    companion object {
        fun parse(value: String): CodeFormat {
            val normalized = value.lowercase(Locale.ROOT).replace("_", "").replace("-", "")
            return entries.firstOrNull { it.value == normalized }
                ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported barcode format")
        }

        fun fromZxing(value: BarcodeFormat): CodeFormat = entries.first { it.zxing == value }
    }
}

data class FormatCapability(
    val format: String,
    val generate: Boolean,
    val decode: Boolean = true,
)
