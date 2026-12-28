package dev.mmatokovic.matrixcodesapi

import org.springframework.http.CacheControl
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import reactor.core.publisher.Mono

@Component
class SecurityHeadersFilter : WebFilter {
    override fun filter(
        exchange: ServerWebExchange,
        chain: WebFilterChain,
    ): Mono<Void> {
        exchange.response.beforeCommit {
            exchange.response.headers.cacheControl = CacheControl.noStore().headerValue
            exchange.response.headers.set("X-Content-Type-Options", "nosniff")
            Mono.empty()
        }
        return chain.filter(exchange)
    }
}
