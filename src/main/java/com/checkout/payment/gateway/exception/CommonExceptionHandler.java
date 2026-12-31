package com.checkout.payment.gateway.exception;

import com.checkout.payment.gateway.bank.BankException;
import com.checkout.payment.gateway.model.ErrorResponse;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class CommonExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(CommonExceptionHandler.class);

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<ErrorResponse> invalidFields(MethodArgumentNotValidException ex) {
    Map<String, String> errors = new TreeMap<>();
    ex.getBindingResult().getFieldErrors().forEach(error ->
        errors.putIfAbsent(error.getField(), error.getDefaultMessage()));
    return ResponseEntity.badRequest()
        .body(new ErrorResponse("Rejected", "Payment validation failed", errors));
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<ErrorResponse> invalidBody() {
    return ResponseEntity.badRequest()
        .body(new ErrorResponse("Rejected", "Invalid JSON, unknown field or incorrect field type"));
  }

  @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
  public ResponseEntity<ErrorResponse> unsupportedMediaType() {
    return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
        .header("Accept", MediaType.APPLICATION_JSON_VALUE)
        .body(new ErrorResponse("Rejected", "Use Content-Type application/json"));
  }

  @ExceptionHandler(PaymentLookupException.class)
  public ResponseEntity<ErrorResponse> lookupFailure(PaymentLookupException ex) {
    return switch (ex.failure()) {
      case INVALID_ID -> ResponseEntity.badRequest()
          .body(new ErrorResponse("InvalidId", "Payment ID must be a UUID"));
      case NOT_FOUND -> ResponseEntity.status(HttpStatus.NOT_FOUND)
          .body(new ErrorResponse("NotFound", "Payment not found"));
    };
  }

  @ExceptionHandler(BankException.class)
  public ResponseEntity<ErrorResponse> bankFailure(BankException ex) {
    LOG.warn("No bank decision reason={}", ex.failure());
    return switch (ex.failure()) {
      case UNAVAILABLE -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(new ErrorResponse("BankUnavailable", "The acquiring bank is unavailable"));
      case TIMEOUT -> ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
          .body(new ErrorResponse("BankTimeout", "The bank did not respond in time"));
      case INVALID_RESPONSE -> ResponseEntity.status(HttpStatus.BAD_GATEWAY)
          .body(new ErrorResponse("BankError", "Invalid response from the acquiring bank"));
    };
  }
}
