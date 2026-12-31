package com.checkout.payment.gateway.configuration;

import static com.checkout.payment.gateway.controller.RequestLoggingFilter.REQUEST_ID_HEADER;
import static com.checkout.payment.gateway.controller.RequestLoggingFilter.REQUEST_ID_KEY;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import io.swagger.v3.core.util.Yaml;
import io.swagger.v3.oas.models.OpenAPI;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.boot.autoconfigure.validation.ValidationConfigurationCustomizer;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.web.client.RestTemplate;

@Configuration
public class ApplicationConfiguration {

  @Bean
  RestTemplate bankRestTemplate(RestTemplateBuilder builder,
      @Value("${bank.base-url}") String baseUrl,
      @Value("${bank.connect-timeout}") Duration connectTimeout,
      @Value("${bank.read-timeout}") Duration readTimeout) {
    return builder.rootUri(baseUrl)
        .setConnectTimeout(connectTimeout)
        .setReadTimeout(readTimeout)
        .additionalInterceptors((request, body, execution) -> {
          String requestId = MDC.get(REQUEST_ID_KEY);
          if (requestId != null) {
            request.getHeaders().set(REQUEST_ID_HEADER, requestId);
          }
          return execution.execute(request, body);
        })
        .build();
  }

  @Bean
  OpenAPI paymentContract(@Value("classpath:openapi.yaml") Resource contract) throws IOException {
    try (var input = contract.getInputStream()) {
      return Yaml.mapper().readValue(input, OpenAPI.class);
    }
  }

  @Bean
  ValidationConfigurationCustomizer validationDefaults() {
    return config -> config.clockProvider(Clock::systemUTC);
  }

  @Bean
  Jackson2ObjectMapperBuilderCustomizer strictJson() {
    // Reject fractional amounts and numeric card data before Jackson can lose precision or zeros.
    return builder -> builder
        .featuresToDisable(DeserializationFeature.ACCEPT_FLOAT_AS_INT,
            MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .featuresToEnable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
            DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
            DeserializationFeature.FAIL_ON_IGNORED_PROPERTIES,
            JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .postConfigurer(mapper -> mapper.coercionConfigFor(LogicalType.Textual)
            .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
  }
}
