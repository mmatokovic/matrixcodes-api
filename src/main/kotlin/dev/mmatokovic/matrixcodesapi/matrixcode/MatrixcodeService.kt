package dev.mmatokovic.matrixcodesapi.matrixcode

import dev.mmatokovic.matrixcodesapi.codec.BarcodeCodec
import dev.mmatokovic.matrixcodesapi.codec.GenerateRequest
import dev.mmatokovic.matrixcodesapi.codec.GeneratedImage
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import java.net.URI
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@Service
@Profile("!stateless")
class MatrixcodeService(
    private val repository: MatrixcodeRepository,
    private val codec: BarcodeCodec,
) {
    suspend fun list(
        page: Int,
        limit: Int,
    ): List<MatrixcodeResponse> {
        if (page < 0 || limit !in 1..100) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "page must be non-negative and limit 1..100")
        }
        return repository.listPage(limit, page.toLong() * limit).map { it.response() }.toList()
    }

    suspend fun create(request: MatrixcodeRequest): MatrixcodeResponse {
        val candidate = normalized(request)
        return repository.save(candidate).response()
    }

    suspend fun find(id: UUID): MatrixcodeResponse = get(id).response()

    suspend fun image(id: UUID): GeneratedImage =
        get(id).let {
            codec.generate(GenerateRequest(it.data, it.format ?: "qrcode", it.size ?: "200x200", it.type ?: "gif"))
        }

    suspend fun update(
        id: UUID,
        patch: MatrixcodePatch,
    ) {
        val existing = get(id)
        val candidate =
            normalized(
                MatrixcodeRequest(
                    patch.data ?: existing.data,
                    patch.size ?: existing.size,
                    patch.format ?: existing.format,
                    patch.type ?: existing.type,
                ),
            )
        repository.save(candidate.copy(id = id, createdAt = existing.createdAt))
    }

    suspend fun delete(id: UUID) {
        if (repository.deleteExisting(id) == 0) {
            throw ResponseStatusException(HttpStatus.NOT_FOUND, "Matrix code not found")
        }
    }

    private suspend fun get(id: UUID): Matrixcode =
        repository.findById(id)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Matrix code not found")

    private suspend fun normalized(request: MatrixcodeRequest): Matrixcode {
        if (request.data.length > 4000) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Stored data may contain at most 4000 characters")
        }
        val spec =
            GenerateRequest(
                request.data,
                request.format ?: "qrcode",
                request.size ?: "200x200",
                request.type ?: "gif",
            )
        val resolved = codec.validate(spec)
        val now = LocalDateTime.now(ZoneOffset.UTC)
        return Matrixcode(
            data = request.data,
            size = resolved.size,
            format = resolved.format,
            type = resolved.type,
            createdAt = now,
            modifiedAt = now,
        )
    }

    private fun Matrixcode.response(): MatrixcodeResponse {
        val key = requireNotNull(id)
        return MatrixcodeResponse(key, data, URI.create("/v1/matrixcode/$key"), size, format, type, createdAt, modifiedAt)
    }
}
