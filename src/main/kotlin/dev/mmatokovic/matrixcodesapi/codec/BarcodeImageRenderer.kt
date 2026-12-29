package dev.mmatokovic.matrixcodesapi.codec

import com.google.zxing.common.BitMatrix
import org.springframework.http.MediaType
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

const val SVG_MEDIA_TYPE = "image/svg+xml"

internal object BarcodeImageRenderer {
    fun render(
        matrix: BitMatrix,
        width: Int,
        height: Int,
        type: String,
    ): GeneratedImage =
        if (type == "svg") {
            renderSvg(matrix, width, height)
        } else {
            renderRaster(matrix, width, height, type)
        }

    private fun renderRaster(
        matrix: BitMatrix,
        width: Int,
        height: Int,
        type: String,
    ): GeneratedImage {
        val image = BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY)
        val graphics = image.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, width, height)
        } finally {
            graphics.dispose()
        }
        val left = (width - matrix.width) / 2
        val top = (height - matrix.height) / 2
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix[x, y]) image.setRGB(left + x, top + y, Color.BLACK.rgb)
            }
        }
        return ByteArrayOutputStream().use { output ->
            check(ImageIO.write(image, type, output)) { "Configured image writer unavailable" }
            GeneratedImage(output.toByteArray(), if (type == "png") MediaType.IMAGE_PNG else MediaType.IMAGE_GIF)
        }
    }

    private fun renderSvg(
        matrix: BitMatrix,
        width: Int,
        height: Int,
    ): GeneratedImage {
        val left = (width - matrix.width) / 2
        val top = (height - matrix.height) / 2
        // Numbers are derived only from the encoded matrix. Never insert the barcode text as XML.
        val svg =
            buildString {
                appendLine("""<svg xmlns="http://www.w3.org/2000/svg" width="$width" height="$height" """)
                appendLine("""viewBox="0 0 $width $height" shape-rendering="crispEdges">""")
                appendLine("""<rect x="0" y="0" width="$width" height="$height" fill="#ffffff"/>""")
                appendLine("""<g fill="#000000">""")
                // Merge identical rows and contiguous black runs; tall 1D bars stay compact vectors.
                var y = 0
                while (y < matrix.height) {
                    val row = matrix.getRow(y, null)
                    var bottom = y + 1
                    while (bottom < matrix.height && matrix.getRow(bottom, null) == row) {
                        bottom++
                    }
                    var x = row.getNextSet(0)
                    while (x < matrix.width) {
                        val end = row.getNextUnset(x)
                        appendLine(
                            """<rect x="${left + x}" y="${top + y}" width="${end - x}" height="${bottom - y}"/>""",
                        )
                        x = row.getNextSet(end)
                    }
                    y = bottom
                }
                appendLine("</g></svg>")
            }
        return GeneratedImage(svg.toByteArray(Charsets.UTF_8), MediaType.parseMediaType(SVG_MEDIA_TYPE))
    }
}
