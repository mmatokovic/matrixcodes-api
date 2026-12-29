package dev.mmatokovic.matrixcodesapi

import dev.mmatokovic.matrixcodesapi.codec.BarcodeCodec
import dev.mmatokovic.matrixcodesapi.codec.GenerateRequest
import dev.mmatokovic.matrixcodesapi.codec.SVG_MEDIA_TYPE
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.http.MediaType
import org.w3c.dom.Element
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

class SvgBarcodeTests {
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
    )
    fun vectorAndRasterPreserveIdenticalGeometry(
        format: String,
        data: String,
        expected: String,
    ) = runBlocking {
        val request = GenerateRequest(data, format, "600x400")
        val svg = codec.generate(request.copy(type = "svg"))
        assertEquals(SVG_MEDIA_TYPE, svg.contentType.toString())
        val vector = rasterizeSvg(svg.bytes)
        assertEquals(600, vector.width)
        assertEquals(400, vector.height)
        val raster = ImageIO.read(ByteArrayInputStream(codec.generate(request).bytes))
        assertArrayEquals(
            raster.getRGB(0, 0, raster.width, raster.height, null, 0, raster.width),
            vector.getRGB(0, 0, vector.width, vector.height, null, 0, vector.width),
        )
        val png = ByteArrayOutputStream().also { ImageIO.write(vector, "png", it) }.toByteArray()
        val decoded = codec.decode(png, MediaType.IMAGE_PNG, format)
        assertEquals(expected, decoded.data)
        assertEquals(format, decoded.format)
    }

    @Test
    fun qrVectorRetainsFourModuleQuietZoneAndNoPayloadMarkup() =
        runBlocking {
            val code = codec.generate(GenerateRequest("Hello", size = "400x400", type = "svg", qrVersion = 1))
            val root = parseSvg(code.bytes)
            val black = rectangles(root).drop(1)
            // Version 1 has 21 modules plus four quiet-zone modules on every side (13px/module here).
            val quiet = 4 * (400 / 29)
            assertTrue(black.minOf { it.number("x") } >= quiet)
            assertTrue(black.minOf { it.number("y") } >= quiet)
            assertTrue(black.maxOf { it.number("x") + it.number("width") } <= 400 - quiet)
            assertTrue(black.maxOf { it.number("y") + it.number("height") } <= 400 - quiet)

            val payload = "<script>alert(1)</script><foreignObject>barcode</foreignObject>"
            val svg = codec.generate(GenerateRequest(payload, type = "svg"))
            val xml = svg.bytes.toString(Charsets.UTF_8)
            assertFalse(xml.contains(payload))
            assertFalse(xml.contains("<script"))
            assertFalse(xml.contains("<foreignObject"))
            val vector = rasterizeSvg(svg.bytes)
            val png = ByteArrayOutputStream().also { ImageIO.write(vector, "png", it) }.toByteArray()
            assertEquals(payload, codec.decode(png, MediaType.IMAGE_PNG, "qrcode").data)
        }

    private fun parseSvg(bytes: ByteArray): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        val root = factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
        assertEquals("http://www.w3.org/2000/svg", root.namespaceURI)
        assertEquals("svg", root.localName)
        assertEquals("crispEdges", root.getAttribute("shape-rendering"))
        val elements = root.getElementsByTagName("*")
        for (i in 0 until elements.length) {
            assertTrue(elements.item(i).localName in setOf("g", "rect"))
        }
        return root
    }

    private fun rectangles(root: Element): List<Element> {
        val elements = root.getElementsByTagNameNS(root.namespaceURI, "rect")
        return (0 until elements.length).map { elements.item(it) as Element }
    }

    private fun rasterizeSvg(bytes: ByteArray): BufferedImage {
        val root = parseSvg(bytes)
        val width = root.number("width")
        val height = root.number("height")
        assertEquals("0 0 $width $height", root.getAttribute("viewBox"))
        val image = BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY)
        val rects = rectangles(root)
        assertTrue(rects.size > 1)
        assertEquals("#ffffff", rects.first().getAttribute("fill"))
        assertEquals(0, rects.first().number("x"))
        assertEquals(0, rects.first().number("y"))
        assertEquals(width, rects.first().number("width"))
        assertEquals(height, rects.first().number("height"))
        val graphics = image.createGraphics()
        try {
            for ((index, rect) in rects.withIndex()) {
                val x = rect.number("x")
                val y = rect.number("y")
                val w = rect.number("width")
                val h = rect.number("height")
                assertTrue(x >= 0 && y >= 0 && w > 0 && h > 0 && x + w <= width && y + h <= height)
                if (index > 0) {
                    assertEquals("#000000", (rect.parentNode as Element).getAttribute("fill"))
                }
                graphics.color = if (index == 0) Color.WHITE else Color.BLACK
                graphics.fillRect(x, y, w, h)
            }
        } finally {
            graphics.dispose()
        }
        return image
    }

    private fun Element.number(attribute: String): Int = getAttribute(attribute).toInt()
}
