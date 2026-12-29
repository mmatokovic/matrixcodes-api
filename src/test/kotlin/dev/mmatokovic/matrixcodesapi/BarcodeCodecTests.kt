package dev.mmatokovic.matrixcodesapi

import dev.mmatokovic.matrixcodesapi.codec.BarcodeCodec
import dev.mmatokovic.matrixcodesapi.codec.GenerateRequest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.server.ResponseStatusException
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class BarcodeCodecTests {
    companion object {
        @JvmStatic
        fun allQrVersions() = (1..40).toList()
    }

    private val codec = BarcodeCodec()

    @ParameterizedTest
    @CsvSource(
        "qrcode,Čokolada 123,Čokolada 123",
        "datamatrix,TEST123,TEST123",
        "aztec,TEST123,TEST123",
        "pdf417,TEST123,TEST123",
        "code128,Test123,Test123",
        "code39,TEST123,TEST123",
        "code93,TEST123,TEST123",
        "codabar,A1234B,1234",
        "ean8,1234567,12345670",
        "ean13,5901234123457,5901234123457",
        "upca,036000291452,036000291452",
        "upce,0123456,01234565",
        "itf,123456,123456",
        "itf,1234,1234",
    )
    fun roundTrip(
        format: String,
        data: String,
        expected: String,
    ) = runBlocking {
        val generated = codec.generate(GenerateRequest(data, format, "600x400"))
        assertEquals(MediaType.IMAGE_PNG, generated.contentType)
        val image = ImageIO.read(ByteArrayInputStream(generated.bytes))
        assertEquals(600, image.width)
        assertEquals(400, image.height)
        val decoded = codec.decode(generated.bytes, generated.contentType, format)
        assertEquals(expected, decoded.data)
        assertEquals(format, decoded.format)
    }

    @ParameterizedTest
    @MethodSource("allQrVersions")
    fun qrVersions(version: Int) =
        runBlocking {
            val generated = codec.generate(GenerateRequest("Pantrio", qrVersion = version, size = "600x600"))
            assertEquals("Pantrio", codec.decode(generated.bytes, generated.contentType, "qrcode").data)
        }

    @Test
    fun gifAndAutoDetect() =
        runBlocking {
            val generated = codec.generate(GenerateRequest("Pantrio", type = "gif"))
            assertEquals(MediaType.IMAGE_GIF, generated.contentType)
            assertEquals("Pantrio", codec.decode(generated.bytes, generated.contentType, null).data)
        }

    @Test
    fun independentlyDecodeReadOnlyFormats() =
        runBlocking {
            val samples =
                listOf(
                    Triple("maxicode", "[)>\u001e01\u001d96123450000\u001d222\u001d111\u001dMODE4", "maxicode.png"),
                    Triple("rss14", "00821935106427", "rss14.png"),
                    Triple("rssexpanded", "(01)90012345678908(3922)795", "rssexpanded.png"),
                )
            for ((format, expected, file) in samples) {
                val bytes = requireNotNull(javaClass.getResourceAsStream("/barcodes/$file")).use { it.readBytes() }
                val decoded = codec.decode(bytes, MediaType.IMAGE_PNG, format)
                assertEquals(expected, decoded.data)
                assertEquals(format, decoded.format)
            }
        }

    @Test
    fun capabilities() {
        val capabilities = codec.capabilities()
        assertEquals(16, capabilities.size)
        assertEquals(13, capabilities.count { it.generate })
        assertEquals(setOf("maxicode", "rss14", "rssexpanded"), capabilities.filterNot { it.generate }.map { it.format }.toSet())
    }

    @Test
    fun rejectsInvalidContentAndOptions() {
        val invalid =
            listOf(
                GenerateRequest(""),
                GenerateRequest("x", format = "maxicode"),
                GenerateRequest("x", format = "unknown"),
                GenerateRequest("x", size = "9999x9999"),
                GenerateRequest("x", type = "tiff"),
                GenerateRequest("x", qrVersion = 41),
                GenerateRequest("x", qrErrorCorrection = "Z"),
                GenerateRequest("x", format = "code128", qrVersion = 1),
                GenerateRequest("invalid", format = "ean13"),
                GenerateRequest("lowercase", format = "code39"),
            )
        invalid.forEach { request ->
            val ex =
                assertThrows(ResponseStatusException::class.java) {
                    runBlocking { codec.generate(request) }
                }
            assertEquals(HttpStatus.BAD_REQUEST, ex.statusCode)
        }
    }

    @Test
    fun rejectsOversizedAndInvalidImages() {
        val large = BufferedImage(4097, 1, BufferedImage.TYPE_BYTE_BINARY)
        val bytes = ByteArrayOutputStream().also { ImageIO.write(large, "png", it) }.toByteArray()
        val oversized =
            assertThrows(ResponseStatusException::class.java) {
                runBlocking { codec.decode(bytes, MediaType.IMAGE_PNG, null) }
            }
        assertEquals(413, oversized.statusCode.value())
        val invalid =
            assertThrows(ResponseStatusException::class.java) {
                runBlocking { codec.decode(byteArrayOf(1, 2, 3), MediaType.IMAGE_PNG, null) }
            }
        assertEquals(HttpStatus.BAD_REQUEST, invalid.statusCode)
    }

    @Test
    fun blankImageIsNotBarcode() {
        val blank = BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB)
        val graphics = blank.createGraphics()
        graphics.color = Color.WHITE
        graphics.fillRect(0, 0, 100, 100)
        graphics.dispose()
        val bytes = ByteArrayOutputStream().also { ImageIO.write(blank, "png", it) }.toByteArray()
        val error =
            assertThrows(ResponseStatusException::class.java) {
                runBlocking { codec.decode(bytes, MediaType.IMAGE_PNG, null) }
            }
        assertEquals(422, error.statusCode.value())
    }
}
