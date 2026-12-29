package dev.mmatokovic.matrixcodesapi

import dev.mmatokovic.matrixcodesapi.codec.GenerateRequest
import dev.mmatokovic.matrixcodesapi.matrixcode.MatrixcodeRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.reactive.server.WebTestClient
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@Testcontainers
class MatrixcodesApiApplicationTests(
    @Autowired private val client: WebTestClient,
) {
    companion object {
        @Container
        @JvmField
        val postgres = PostgreSQLContainer("postgres:16.16")

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.r2dbc.url") {
                "r2dbc:postgresql://${postgres.host}:${postgres.firstMappedPort}/${postgres.databaseName}"
            }
            registry.add("spring.r2dbc.username", postgres::getUsername)
            registry.add("spring.r2dbc.password", postgres::getPassword)
        }
    }

    @Test
    fun securityHeadersAreAppliedToSuccessAndErrorResponses() {
        client
            .get()
            .uri("/v1/matrixcodes/formats")
            .exchange()
            .expectStatus()
            .isOk
            .expectHeader()
            .valueEquals("Cache-Control", "no-store")
            .expectHeader()
            .valueEquals("X-Content-Type-Options", "nosniff")
        client
            .get()
            .uri("/v1/matrixcodes/not-a-uuid")
            .exchange()
            .expectStatus()
            .isBadRequest
            .expectHeader()
            .valueEquals("Cache-Control", "no-store")
            .expectHeader()
            .valueEquals("X-Content-Type-Options", "nosniff")
    }

    @Test
    fun statelessRoundTrip() {
        val png =
            client
                .post()
                .uri("/v1/matrixcodes/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(GenerateRequest("Hello world"))
                .exchange()
                .expectStatus()
                .isOk
                .expectHeader()
                .contentType(MediaType.IMAGE_PNG)
                .expectHeader()
                .valueEquals("Cache-Control", "no-store")
                .expectHeader()
                .valueEquals("X-Content-Type-Options", "nosniff")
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
            .isEqualTo("Hello world")
            .jsonPath("$.format")
            .isEqualTo("qrcode")
    }

    @Test
    fun persistedCodeLifecycleAndAliases() {
        val created =
            client
                .post()
                .uri("/v1/matrixcode")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(MatrixcodeRequest("Pantrio", "300x300", "qrcode", "png"))
                .exchange()
                .expectStatus()
                .isCreated
                .returnResult(Void::class.java)
                .responseHeaders.location
        assertNotNull(created)
        val path = created.toString().replace("/matrixcode/", "/matrixcodes/")
        client
            .get()
            .uri(path)
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.data")
            .isEqualTo("Pantrio")
            .jsonPath("$.created_at")
            .exists()
            .jsonPath("$.modified_at")
            .exists()
        client
            .get()
            .uri("$path/image")
            .exchange()
            .expectStatus()
            .isOk
            .expectHeader()
            .contentType(MediaType.IMAGE_PNG)
        client
            .patch()
            .uri(path)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(mapOf("data" to "Updated"))
            .exchange()
            .expectStatus()
            .isNoContent
        client
            .get()
            .uri(path)
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.data")
            .isEqualTo("Updated")
            .jsonPath("$.format")
            .isEqualTo("qrcode")
        client
            .get()
            .uri("/v1/matrixcodes?limit=1")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$[0].data")
            .isEqualTo("Updated")
        client
            .delete()
            .uri(path)
            .exchange()
            .expectStatus()
            .isNoContent
        client
            .get()
            .uri(path)
            .exchange()
            .expectStatus()
            .isNotFound
        client
            .delete()
            .uri(path)
            .exchange()
            .expectStatus()
            .isNotFound
    }

    @Test
    fun concurrentDeletesReportExactlyOneSuccess() {
        val path =
            client
                .post()
                .uri("/v1/matrixcodes")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(MatrixcodeRequest("Concurrent delete"))
                .exchange()
                .expectStatus()
                .isCreated
                .returnResult(Void::class.java)
                .responseHeaders.location!!
                .path
        val barrier = CyclicBarrier(2)
        val delete =
            Callable {
                barrier.await(10, TimeUnit.SECONDS)
                client
                    .delete()
                    .uri(path)
                    .exchange()
                    .returnResult(Void::class.java)
                    .status
                    .value()
            }
        Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            val statuses = executor.invokeAll(listOf(delete, delete)).map { it.get() }.sorted()
            assertEquals(listOf(204, 404), statuses)
        }
    }

    @Test
    fun invalidRequestsAreClientErrors() {
        client
            .post()
            .uri("/v1/matrixcodes/generate")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(mapOf("data" to "bad", "format" to "ean13"))
            .exchange()
            .expectStatus()
            .isBadRequest
        client
            .post()
            .uri("/v1/matrixcodes/decode")
            .contentType(MediaType.TEXT_PLAIN)
            .bodyValue("not an image")
            .exchange()
            .expectStatus()
            .isEqualTo(415)
        client
            .post()
            .uri("/v1/matrixcodes/decode")
            .contentType(MediaType.IMAGE_PNG)
            .bodyValue(ByteArray(4 * 1024 * 1024 + 1))
            .exchange()
            .expectStatus()
            .isEqualTo(413)
        client
            .get()
            .uri("/v1/matrixcodes/not-a-uuid")
            .exchange()
            .expectStatus()
            .isBadRequest
        client
            .get()
            .uri("/v1/matrixcodes?limit=0")
            .exchange()
            .expectStatus()
            .isBadRequest
        client
            .get()
            .uri("/v1/matrixcodes/formats")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$[?(@.format == 'maxicode' && @.generate == false)]")
            .isNotEmpty
        client
            .get()
            .uri("/v1/matrixcodes/openapi.yaml")
            .exchange()
            .expectStatus()
            .isOk
    }

    @Test
    fun onlyHealthAndProbesAreExposed() {
        for (path in listOf("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")) {
            client
                .get()
                .uri(path)
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("UP")
                .jsonPath("$.components")
                .doesNotExist()
                .jsonPath("$.details")
                .doesNotExist()
        }
        for (path in listOf("/actuator/env", "/actuator/loggers", "/actuator/metrics", "/actuator")) {
            client
                .get()
                .uri(path)
                .exchange()
                .expectStatus()
                .isNotFound
        }
    }

    @Test
    fun storedSvgIsRendered() {
        val location =
            client
                .post()
                .uri("/v1/matrixcodes")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(MatrixcodeRequest("printable", "300x300", "qrcode", "svg"))
                .exchange()
                .expectStatus()
                .isCreated
                .returnResult(Void::class.java)
                .responseHeaders.location!!
        try {
            client
                .get()
                .uri(location.toString())
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo("svg")
            client
                .get()
                .uri("$location/image")
                .exchange()
                .expectStatus()
                .isOk
                .expectHeader()
                .contentType("image/svg+xml")
                .expectHeader()
                .valueEquals("Cache-Control", "no-store")
                .expectHeader()
                .valueEquals("X-Content-Type-Options", "nosniff")
        } finally {
            client
                .delete()
                .uri(location.toString())
                .exchange()
                .expectStatus()
                .isNoContent
        }
    }
}
