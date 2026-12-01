package com.qrpublic.apartment.apiGateway.gatewayConfig;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.codec.ServerCodecConfigurer;
import org.springframework.web.reactive.config.WebFluxConfigurer;

@Configuration
public class WebFluxConfig implements WebFluxConfigurer {

    // Base64 expands the allowed product media payload by roughly one third.
    private static final int MAX_IN_MEMORY_BUFFER_SIZE = 20 * 1024 * 1024; // 20 MB

    @Override
    public void configureHttpMessageCodecs(ServerCodecConfigurer configurer) {
        configurer.defaultCodecs().maxInMemorySize(MAX_IN_MEMORY_BUFFER_SIZE);
    }
}
