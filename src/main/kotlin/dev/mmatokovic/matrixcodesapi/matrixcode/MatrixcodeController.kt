package dev.mmatokovic.matrixcodesapi.matrixcode

import dev.mmatokovic.matrixcodesapi.codec.asResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.UUID

@RestController
@RequestMapping(value = ["/v1/matrixcode", "/v1/matrixcodes"])
class MatrixcodeController(
    private val service: MatrixcodeService,
) {
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    suspend fun list(
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") limit: Int,
    ) = service.list(page, limit)

    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE])
    suspend fun create(
        @RequestBody request: MatrixcodeRequest,
    ): ResponseEntity<Void> {
        val saved = service.create(request)
        return ResponseEntity.created(URI.create(saved.url.toString())).build()
    }

    @GetMapping("/{id}", produces = [MediaType.APPLICATION_JSON_VALUE])
    suspend fun find(
        @PathVariable id: UUID,
    ) = service.find(id)

    @GetMapping("/{id}/image")
    suspend fun image(
        @PathVariable id: UUID,
    ): ResponseEntity<ByteArray> = service.image(id).asResponse()

    @PatchMapping("/{id}", consumes = [MediaType.APPLICATION_JSON_VALUE])
    suspend fun update(
        @PathVariable id: UUID,
        @RequestBody request: MatrixcodePatch,
    ): ResponseEntity<Void> {
        service.update(id, request)
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping("/{id}")
    suspend fun delete(
        @PathVariable id: UUID,
    ): ResponseEntity<Void> {
        service.delete(id)
        return ResponseEntity.noContent().build()
    }
}
