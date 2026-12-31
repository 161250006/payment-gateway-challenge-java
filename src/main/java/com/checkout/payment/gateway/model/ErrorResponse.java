package com.checkout.payment.gateway.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ErrorResponse(String status, String message, Map<String, String> errors) {

  public ErrorResponse(String status, String message) {
    this(status, message, Map.of());
  }
}
