package dev.mmatokovic.matrixcodesapi.codec

import org.springframework.core.io.ClassPathResource
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping(value = ["/v1/matrixcodes", "/v1/matrixcode"])
class BarcodeController(
    private val codec: BarcodeCodec,
) {
    @GetMapping("/formats", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun formats() = codec.capabilities()

    @PostMapping(
        "/generate",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.IMAGE_PNG_VALUE, MediaType.IMAGE_GIF_VALUE],
    )
    suspend fun generate(
        @RequestBody request: GenerateRequest,
    ): ResponseEntity<ByteArray> = codec.generate(request).asResponse()

    @PostMapping(
        "/decode",
        consumes = [MediaType.IMAGE_PNG_VALUE, MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_GIF_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    suspend fun decode(
        @RequestBody image: ByteArray,
        @RequestHeader("Content-Type") contentType: MediaType,
        @RequestParam(required = false) format: String?,
    ) = codec.decode(image, contentType, format)

    @GetMapping("/openapi.yaml", produces = ["application/yaml"])
    fun spec() = ClassPathResource("spec/openapi.yaml")
}

fun GeneratedImage.asResponse(): ResponseEntity<ByteArray> =
    ResponseEntity
        .ok()
        .contentType(contentType)
        .cacheControl(CacheControl.noStore())
        .header("X-Content-Type-Options", "nosniff")
        .body(bytes)
