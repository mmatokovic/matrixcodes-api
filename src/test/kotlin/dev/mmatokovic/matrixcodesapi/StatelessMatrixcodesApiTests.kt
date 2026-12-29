package dev.mmatokovic.matrixcodesapi

import dev.mmatokovic.matrixcodesapi.codec.GenerateRequest
import dev.mmatokovic.matrixcodesapi.codec.SVG_MEDIA_TYPE
import dev.mmatokovic.matrixcodesapi.matrixcode.MatrixcodeRepository
import dev.mmatokovic.matrixcodesapi.matrixcode.MatrixcodeService
import io.r2dbc.spi.ConnectionFactory
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient
import org.springframework.context.ApplicationContext
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.reactive.server.WebTestClient

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["spring.r2dbc.url=r2dbc:postgresql://127.0.0.1:1/unreachable"],
)
@ActiveProfiles("stateless")
@AutoConfigureWebTestClient
class StatelessMatrixcodesApiTests(
    @Autowired private val client: WebTestClient,
    @Autowired private val context: ApplicationContext,
) {
    @Test
    fun startsWithoutAnyDatabaseBeansAndCanGenerateDecodeAndDiscoverFormats() {
        assertTrue(context.getBeansOfType(ConnectionFactory::class.java).isEmpty())
        assertTrue(context.getBeansOfType(MatrixcodeRepository::class.java).isEmpty())
        assertTrue(context.getBeansOfType(MatrixcodeService::class.java).isEmpty())
        client
            .get()
            .uri("/actuator/health/readiness")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.status")
            .isEqualTo("UP")
        client
            .get()
            .uri("/v1/matrixcodes/formats")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.length()")
            .isEqualTo(16)
        val png =
            client
                .post()
                .uri("/v1/matrixcodes/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(GenerateRequest("stateless"))
                .exchange()
                .expectStatus()
                .isOk
                .expectHeader()
                .contentType(MediaType.IMAGE_PNG)
                .expectBody(ByteArray::class.java)
                .returnResult()
                .responseBody!!
        client
            .post()
            .uri("/v1/matrixcodes/decode")
            .contentType(MediaType.IMAGE_PNG)
            .bodyValue(png)
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.data")
            .isEqualTo("stateless")
    }

    @Test
    fun storedResourceEndpointsReturnExplicitServiceUnavailable() {
        val id = "550e8400-e29b-41d4-a716-446655440000"
        requireUnavailable(client.get().uri("/v1/matrixcode"))
        requireUnavailable(client.get().uri("/v1/matrixcodes"))
        requireUnavailable(
            client
                .post()
                .uri("/v1/matrixcodes")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(mapOf("data" to "test")),
        )
        requireUnavailable(client.get().uri("/v1/matrixcodes/$id"))
        requireUnavailable(client.get().uri("/v1/matrixcodes/$id/image"))
        requireUnavailable(
            client
                .patch()
                .uri("/v1/matrixcodes/$id")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(mapOf("data" to "changed")),
        )
        requireUnavailable(client.delete().uri("/v1/matrixcodes/$id"))
    }

    @Test
    fun svgIsOfferedOnlyAsOutputAndKeepsSecurityHeaders() {
        val svg =
            client
                .post()
                .uri("/v1/matrixcodes/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.parseMediaType(SVG_MEDIA_TYPE))
                .bodyValue(GenerateRequest("stateless svg", type = "svg"))
                .exchange()
                .expectStatus()
                .isOk
                .expectHeader()
                .contentType(SVG_MEDIA_TYPE)
                .expectHeader()
                .valueEquals("Cache-Control", "no-store")
                .expectHeader()
                .valueEquals("X-Content-Type-Options", "nosniff")
                .expectBody(ByteArray::class.java)
                .returnResult()
                .responseBody!!
        assertTrue(svg.toString(Charsets.UTF_8).startsWith("<svg "))
        client
            .post()
            .uri("/v1/matrixcodes/decode")
            .contentType(MediaType.parseMediaType(SVG_MEDIA_TYPE))
            .bodyValue(svg)
            .exchange()
            .expectStatus()
            .isEqualTo(415)
    }

    private fun requireUnavailable(request: WebTestClient.RequestHeadersSpec<*>) {
        request
            .exchange()
            .expectStatus()
            .isEqualTo(503)
            .expectBody()
            .jsonPath("$.detail")
            .isEqualTo("Stored matrix codes are unavailable in stateless mode")
    }
}
