package dev.mmatokovic.matrixcodesapi.codec

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

data class GenerateRequest(
    val data: String,
    val format: String = "qrcode",
    val size: String = "400x400",
    val type: String = "png",
    val qrVersion: Int? = null,
    val qrErrorCorrection: String? = null,
)

data class DecodeResponse(
    val data: String,
    val format: String,
)

data class GeneratedImage(
    val bytes: ByteArray,
    val contentType: MediaType,
)

data class ResolvedCode(
    val format: String,
    val size: String,
    val type: String,
)

@Service
class BarcodeCodec {
    companion object {
        const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
        const val MAX_INPUT_SIDE = 4096
        const val MAX_INPUT_PIXELS = 4_000_000L
        const val MIN_OUTPUT_SIDE = 64
        const val MAX_OUTPUT_SIDE = 2048
        const val MAX_DATA_LENGTH = 8192
    }

    private val slots = Semaphore(4)

    fun capabilities(): List<FormatCapability> =
        CodeFormat.entries.map {
            FormatCapability(it.value, it.writable)
        }

    // ImageIO and ZXing are CPU-bound. Never run them on the Netty event loop.
    private suspend fun <T> process(block: () -> T): T {
        if (!slots.tryAcquire()) {
            throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Image processing capacity is busy")
        }
        try {
            return withContext(Dispatchers.Default) { block() }
        } finally {
            slots.release()
        }
    }

    suspend fun validate(request: GenerateRequest): ResolvedCode =
        process {
            val spec = resolve(request)
            encode(request, spec)
            ResolvedCode(spec.format.value, "${spec.width}x${spec.height}", spec.type)
        }

    suspend fun generate(request: GenerateRequest): GeneratedImage =
        process {
            val spec = resolve(request)
            val matrix = encode(request, spec)
            val image = BufferedImage(spec.width, spec.height, BufferedImage.TYPE_BYTE_BINARY)
            val graphics = image.createGraphics()
            try {
                graphics.color = Color.WHITE
                graphics.fillRect(0, 0, image.width, image.height)
            } finally {
                graphics.dispose()
            }
            val left = (image.width - matrix.width) / 2
            val top = (image.height - matrix.height) / 2
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    if (matrix[x, y]) image.setRGB(left + x, top + y, Color.BLACK.rgb)
                }
            }
            ByteArrayOutputStream().use { output ->
                check(ImageIO.write(image, spec.type, output)) { "Configured image writer unavailable" }
                GeneratedImage(output.toByteArray(), if (spec.type == "png") MediaType.IMAGE_PNG else MediaType.IMAGE_GIF)
            }
        }

    suspend fun decode(
        bytes: ByteArray,
        mediaType: MediaType,
        format: String?,
    ): DecodeResponse =
        process {
            if (bytes.isEmpty()) bad("Image must not be empty")
            if (bytes.size > MAX_IMAGE_BYTES) tooLarge("Image exceeds 4 MiB")
            val expected =
                when {
                    MediaType.IMAGE_PNG.isCompatibleWith(mediaType) -> "png"
                    MediaType.IMAGE_JPEG.isCompatibleWith(mediaType) -> "jpeg"
                    MediaType.IMAGE_GIF.isCompatibleWith(mediaType) -> "gif"
                    else -> throw ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Use PNG, JPEG or GIF")
                }
            val possibleFormats = format?.let { listOf(CodeFormat.parse(it)) } ?: CodeFormat.entries
            val image = readImage(bytes, expected)
            val rgb = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
            val graphics = rgb.createGraphics()
            try {
                graphics.color = Color.WHITE
                graphics.fillRect(0, 0, image.width, image.height)
                graphics.drawImage(image, 0, 0, null)
            } finally {
                graphics.dispose()
            }
            val source = RGBLuminanceSource(rgb.width, rgb.height, rgb.getRGB(0, 0, rgb.width, rgb.height, null, 0, rgb.width))
            val hints =
                mapOf(
                    DecodeHintType.TRY_HARDER to true,
                    DecodeHintType.POSSIBLE_FORMATS to possibleFormats.map { it.zxing },
                    DecodeHintType.ALSO_INVERTED to true,
                    // ITF permits even lengths starting at 2; ZXing's default list is more restrictive.
                    DecodeHintType.ALLOWED_LENGTHS to (2..80 step 2).toList().toIntArray(),
                )
            val result =
                try {
                    MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source)), hints)
                } catch (_: ReaderException) {
                    throw ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "No supported barcode found")
                }
            val actual = CodeFormat.fromZxing(result.barcodeFormat)
            if (actual !in possibleFormats) {
                throw ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "No barcode of the requested format found")
            }
            DecodeResponse(result.text, actual.value)
        }

    private fun readImage(
        bytes: ByteArray,
        expected: String,
    ): BufferedImage {
        try {
            MemoryCacheImageInputStream(ByteArrayInputStream(bytes)).use { input ->
                val readers = ImageIO.getImageReaders(input)
                if (!readers.hasNext()) bad("Invalid or unsupported image")
                val reader = readers.next()
                try {
                    if (reader.formatName.lowercase(Locale.ROOT) != expected) {
                        throw ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Image content does not match Content-Type")
                    }
                    reader.setInput(input, true, true)
                    val width = reader.getWidth(0)
                    val height = reader.getHeight(0)
                    if (width <= 0 || height <= 0) bad("Invalid image dimensions")
                    if (width > MAX_INPUT_SIDE || height > MAX_INPUT_SIDE || width.toLong() * height > MAX_INPUT_PIXELS) {
                        tooLarge("Image dimensions exceed allowed limits")
                    }
                    return reader.read(0)
                } finally {
                    reader.dispose()
                }
            }
        } catch (_: IOException) {
            bad("Invalid or truncated image")
        }
    }

    private data class Spec(
        val format: CodeFormat,
        val width: Int,
        val height: Int,
        val type: String,
    )

    private fun resolve(request: GenerateRequest): Spec {
        if (request.data.isEmpty() || request.data.length > MAX_DATA_LENGTH) {
            bad("Data must contain 1..8192 characters")
        }
        val format = CodeFormat.parse(request.format)
        if (!format.writable) bad("Requested format supports decoding only")
        // Extended Code 39 shares the same symbol type and cannot be auto-distinguished by the reader.
        if (format == CodeFormat.CODE_39 && request.data.any { it !in "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-. $/+%" }) {
            bad("Code 39 supports the standard alphabet only")
        }
        val size =
            Regex("([0-9]{2,4})[xX]([0-9]{2,4})").matchEntire(request.size)
                ?: bad("Size must use WIDTHxHEIGHT")
        val (w, h) = size.destructured
        val width = w.toInt()
        val height = h.toInt()
        if (width !in MIN_OUTPUT_SIDE..MAX_OUTPUT_SIDE || height !in MIN_OUTPUT_SIDE..MAX_OUTPUT_SIDE ||
            width.toLong() * height > MAX_INPUT_PIXELS
        ) {
            bad("Image dimensions must be 64..2048 pixels and at most 4 million pixels total")
        }
        val type = request.type.lowercase(Locale.ROOT)
        if (type !in setOf("png", "gif")) bad("Output type must be png or gif")
        if (format != CodeFormat.QR_CODE && (request.qrVersion != null || request.qrErrorCorrection != null)) {
            bad("QR options are only available for qrcode")
        }
        if (request.qrVersion != null && request.qrVersion !in 1..40) bad("QR version must be 1..40")
        if (request.qrErrorCorrection != null && request.qrErrorCorrection.uppercase(Locale.ROOT) !in setOf("L", "M", "Q", "H")) {
            bad("QR error correction must be L, M, Q or H")
        }
        return Spec(format, width, height, type)
    }

    private fun encode(
        request: GenerateRequest,
        spec: Spec,
    ): BitMatrix {
        val hints = mutableMapOf<EncodeHintType, Any>()
        when (spec.format) {
            CodeFormat.QR_CODE -> {
                hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
                request.qrVersion?.let { hints[EncodeHintType.QR_VERSION] = it }
                request.qrErrorCorrection?.let {
                    hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.valueOf(it.uppercase(Locale.ROOT))
                }
            }

            CodeFormat.DATA_MATRIX -> {
                hints[EncodeHintType.DATA_MATRIX_COMPACT] = true
                hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
            }

            CodeFormat.AZTEC, CodeFormat.PDF_417 -> {
                hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
            }

            else -> {
                // ZXing's one-dimensional margin is the combined left/right space in modules.
                // UPC-E needs a longer quiet zone than its default writer supplies.
                hints[EncodeHintType.MARGIN] = 24
            }
        }
        return try {
            // Data Matrix and Aztec writers do not consistently add a quiet zone.
            val matrix =
                if (spec.format in setOf(CodeFormat.DATA_MATRIX, CodeFormat.AZTEC)) {
                    val modules = MultiFormatWriter().encode(request.data, spec.format.zxing, 0, 0, hints)
                    scaleMatrixWithQuietZone(modules, spec)
                } else {
                    MultiFormatWriter().encode(request.data, spec.format.zxing, spec.width, spec.height, hints)
                }
            if (matrix.width > spec.width || matrix.height > spec.height) {
                bad("Requested image size is too small for this code")
            }
            matrix
        } catch (_: IllegalArgumentException) {
            bad("Data cannot be encoded in the requested format and size")
        } catch (_: WriterException) {
            bad("Data cannot be encoded in the requested format and size")
        }
    }

    private fun scaleMatrixWithQuietZone(
        modules: BitMatrix,
        spec: Spec,
    ): BitMatrix {
        val scale = minOf(spec.width / (modules.width + 2), spec.height / (modules.height + 2))
        if (scale < 1) bad("Requested image size is too small for this code")
        val output = BitMatrix((modules.width + 2) * scale, (modules.height + 2) * scale)
        for (y in 0 until modules.height) {
            for (x in 0 until modules.width) {
                if (modules[x, y]) output.setRegion((x + 1) * scale, (y + 1) * scale, scale, scale)
            }
        }
        return output
    }

    private fun bad(message: String): Nothing = throw ResponseStatusException(HttpStatus.BAD_REQUEST, message)

    private fun tooLarge(message: String): Nothing = throw ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, message)
}
