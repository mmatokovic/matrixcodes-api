# Matrixcodes API

Kotlin / Spring Boot reactive REST API for encoding and decoding 1D barcodes and 2D matrix codes. Images are generated on demand; stateless encode/decode requests are not persisted. PostgreSQL stores only resources explicitly created through the CRUD endpoints.

## Run locally

Requires Java 21. Docker is needed for PostgreSQL and integration tests. The default application mode retains PostgreSQL-backed CRUD.

```sh
docker compose up -d --wait
./gradlew bootRun
```

API: http://127.0.0.1:8081/v1/matrixcodes. [OpenAPI contract](src/main/resources/spec/openapi.yaml), also served as `GET /v1/matrixcodes/openapi.yaml`.

Database connection settings: `DB_URL`, `DB_HOST`, `DB_PORT`, `DB_USERNAME`, `DB_PASSWORD`. The Compose database is intentionally PostgreSQL 16 latest patch and loopback-only: existing PostgreSQL 16 data does not require a major-version upgrade. Defaults are for local development only. No sample data is inserted on startup. The HTTP listener binds to `127.0.0.1` by default. To expose it intentionally, set `SERVER_ADDRESS` (for example `0.0.0.0`) only after configuring authentication, authorization, TLS, rate limits and secrets; this project is not an anonymously writable production service. An optional `PORT` overrides port 8081.

### Run without PostgreSQL

The explicit `stateless` Spring profile disables R2DBC auto-configuration, repository creation and schema initialization. Generation, decoding, format discovery and the OpenAPI contract continue to work; stored-resource endpoints return HTTP 503 with an explanatory problem response.

```sh
SPRING_PROFILES_ACTIVE=stateless ./gradlew bootRun
```

### Run as a Docker container

Build the image from source; the runtime contains only the JRE and packaged application, runs as a non-root user and defaults to `stateless,prod` (no database, ECS JSON logs). The container listens on all its interfaces, so publish the host port explicitly to loopback:

```sh
docker build -t matrixcodes-api:local .
docker run --rm -p 127.0.0.1:8081:8081 matrixcodes-api:local
```

To use human-readable logs inside the container set `SPRING_PROFILES_ACTIVE=stateless`. To enable persistence instead, override with `SPRING_PROFILES_ACTIVE=prod` and provide an accessible PostgreSQL `DB_URL`, `DB_USERNAME` and `DB_PASSWORD`. The existing Compose file remains a database-only local development helper. The image is built and smoke-tested in CI; it is not automatically published.

## Examples

```sh
# Generate a QR code (no persistence)
curl -f -o qr.png -H 'Content-Type: application/json' \
  -d '{"data":"Hello world","format":"qrcode","size":"400x400","type":"png"}' \
  http://127.0.0.1:8081/v1/matrixcodes/generate

# Generate a print-ready vector barcode
curl -f -o ean.svg -H 'Content-Type: application/json' \
  -d '{"data":"5901234123457","format":"ean13","size":"600x240","type":"svg"}' \
  http://127.0.0.1:8081/v1/matrixcodes/generate

# Decode an image (raw image body; optional ?format=qrcode)
curl -f -H 'Content-Type: image/png' --data-binary @qr.png \
  http://127.0.0.1:8081/v1/matrixcodes/decode

# Discover supported formats
curl -f http://127.0.0.1:8081/v1/matrixcodes/formats

# Generate a retail barcode
curl -f -o ean.png -H 'Content-Type: application/json' \
  -d '{"data":"5901234123457","format":"ean13","size":"400x160","type":"png"}' \
  http://127.0.0.1:8081/v1/matrixcodes/generate

# Create stored metadata; Location points to the resource
curl -fi -H 'Content-Type: application/json' \
  -d '{"data":"Milk","format":"qrcode","size":"300x300","type":"png"}' \
  http://127.0.0.1:8081/v1/matrixcodes
```

The decode response contains `data` and canonical `format`. Retail symbologies may append / validate a checksum; Codabar start/stop characters are omitted by the reader. Without a format filter, equivalent UPC-A/EAN-13 symbols may be identified according to the reader's conventions. The decoder returns a single supported symbol from the first image frame. MaxiCode requires a tightly cropped, unrotated image. Code 39 uses its standard alphabet, not the ambiguous extended ASCII interpretation.

| Group | Generate and decode | Decode only |
|---|---|---|
| 2D | QR Code, Data Matrix (ECC 200), Aztec, PDF417 | MaxiCode |
| 1D | Code 128, Code 39, Code 93, Codabar, EAN-8, EAN-13, UPC-A, UPC-E, ITF | GS1 DataBar (RSS-14 / RSS Expanded) |

Standard QR versions 1–40 and error correction levels L/M/Q/H are selectable using optional `qrVersion` and `qrErrorCorrection` in stateless generation. The encoder chooses a fitting standard QR version otherwise. Format-specific content and capacity rules are enforced by ZXing. The API does **not** claim all variants of every symbology (e.g. Micro QR, rMQR, MicroPDF417, DMRE, postal codes or unsupported proprietary formats). See [ZXing supported formats](https://github.com/zxing/zxing) and the capabilities endpoint. Format aliases are case-insensitive and accept underscores/hyphens (e.g. `QR_CODE` or `qr-code`).

Generate PNG, GIF or SVG (default PNG). SVG preserves the barcode geometry and quiet zones as scalable black vector rectangles on a white background; it does not embed raw payload text or active content. For security, SVG is output only: decode PNG, JPEG or the first frame of GIF. Generated dimensions are exact, from 64–2048 pixels per side, maximum 4 million pixels total. Input images are limited to 4 MiB compressed, 4096 pixels per side and 4 million pixels total. Data length is limited to 8192 UTF-16 code units for stateless encoding (4000 when stored). Image processing is isolated from event-loop threads with four concurrent jobs; requests above processing capacity receive 429. Use sufficiently large and high-contrast images for reliable scanning.

## Stored resources

The legacy singular prefix `/v1/matrixcode` and the documented plural prefix `/v1/matrixcodes` are equivalent.

| Method | Path (relative to prefix) | Purpose |
|---|---|---|
| GET | / | List metadata, `page=0&limit=20` (maximum limit 100) |
| POST | / | Create metadata, return 201 and Location |
| GET | /{id} | Read metadata |
| GET | /{id}/image | Render stored code |
| PATCH | /{id} | Update supplied fields, retain omitted fields |
| DELETE | /{id} | Delete, return 204 or 404 |
| GET | /formats | Supported formats and generation/decoding capabilities |
| POST | /generate | Generate image |
| POST | /decode | Decode image |
| GET | /openapi.yaml | OpenAPI contract |

Existing persisted records and table schema are retained. The timestamp JSON keys are `created_at` and `modified_at` (the original implementation's `modified_At` typo is corrected). New stored resources default to `qrcode`, `200x200` and `gif` for compatibility; SVG is also supported for stored resource rendering. In the stateless profile, resource CRUD and image-by-ID return 503.

## Code conventions and architecture

The project follows the [official Kotlin coding conventions](https://kotlinlang.org/docs/coding-conventions.html). EditorConfig and ktlint enforce a consistent style in Kotlin and Gradle Kotlin DSL files; `./gradlew ktlintFormat` formats and `./gradlew check` verifies it. ktlint is the Kotlin counterpart to Checkstyle; Kotlin data classes, properties and constructor injection remove the need for Lombok.

The single application module is organized by feature: `codec` owns stateless encoding/decoding and format discovery; `matrixcode` owns stored metadata, controller, service and repository. ArchUnit tests keep controllers away from repositories and database drivers and keep codec independent of persistence. Avoid additional modules until independent responsibilities justify them.

All HTTP responses include `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`, in line with the [OWASP REST Security Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/REST_Security_Cheat_Sheet.html#security-headers).

Logging is human-readable locally; with `SPRING_PROFILES_ACTIVE=prod` the built-in Spring Boot ECS formatter emits JSON to stdout. No custom log pipeline or OpenTelemetry dependency is required, and image bodies, barcode contents and request details are not logged. The standard `LOGGING_STRUCTURED_FORMAT_CONSOLE` environment setting can override the format.

Health endpoints are available on the same loopback listener: `/actuator/health`, `/actuator/health/liveness` (application state only) and `/actuator/health/readiness` (application state and R2DBC connection when persistence is enabled; application state only in stateless mode). Only health is accessible, without component names or details; other management endpoints are disabled. The database is deliberately excluded from liveness so a DB outage does not trigger application restarts.

## Build and verification

```sh
./gradlew clean check bootJar
java -jar build/libs/matrixcodes-api-0.1.0-SNAPSHOT.jar
```

The build pins Spring Boot 4.2.1, Kotlin 2.5.0, Gradle 9.9.4 (with distribution checksum) and ZXing 3.6.0; framework dependencies follow the Spring Boot BOM, with SCRAM client/common constrained to security-fixed 3.4 for [CVE-2026-53712](https://github.com/ongres/scram/security/advisories/GHSA-p9jg-fcr6-3mhf) until the R2DBC driver upgrades its transitive dependency. Unit tests cover the 13 writable formats, all 40 standard QR versions, independent upstream fixtures for the three decode-only formats, GIF, SVG scanability and exact geometry for all writable formats, QR quiet zones and invalid input. HTTP integration tests exercise a real application with PostgreSQL via Testcontainers, the no-database stateless profile and persisted resource lifecycle. GitHub Actions runs lint, architecture tests, unit and HTTP integration tests, then generates JaCoCo HTML/XML reports and requires at least 75% line coverage. It packages the jar, scans source and packaged dependencies with Trivy (high/critical findings fail the build), then verifies the documented Compose/bootRun example, loopback binding, health probes, production JSON logging and a non-root stateless Docker container on PRs and main. Coverage reports are available as workflow artifacts or locally under `build/reports/jacoco/test/`. Dependabot tracks Gradle, Docker base image and Actions updates.

[GPL-3.0 license](LICENCE) · [Mislav Matoković](https://github.com/mmatokovic)
