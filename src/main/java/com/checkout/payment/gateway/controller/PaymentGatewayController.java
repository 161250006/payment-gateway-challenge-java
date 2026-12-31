package com.checkout.payment.gateway.controller;

import static com.checkout.payment.gateway.exception.PaymentLookupException.Failure.INVALID_ID;
import static com.checkout.payment.gateway.exception.PaymentLookupException.Failure.NOT_FOUND;

import com.checkout.payment.gateway.api.PaymentsApi;
import com.checkout.payment.gateway.exception.PaymentLookupException;
import com.checkout.payment.gateway.model.Payment;
import com.checkout.payment.gateway.model.PaymentRequest;
import com.checkout.payment.gateway.service.PaymentGatewayService;
import io.swagger.v3.oas.annotations.Hidden;
import java.net.URI;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

// Springdoc serves the YAML contract directly. Skip rediscovery of these handlers.
@Hidden
@RestController
public class PaymentGatewayController implements PaymentsApi {

  private static final Pattern PAYMENT_ID =
      Pattern.compile("(?i)[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}");

  private final PaymentGatewayService service;

  public PaymentGatewayController(PaymentGatewayService service) {
    this.service = service;
  }

  @Override
  public ResponseEntity<Payment> createPayment(PaymentRequest request) {
    Payment payment = service.processPayment(request);
    return ResponseEntity.created(URI.create("/payments/" + payment.id())).body(payment);
  }

  @Override
  public ResponseEntity<Payment> getPayment(String id) {
    // UUID.fromString alone accepts shortened groups such as 1-1-1-1-1.
    if (!PAYMENT_ID.matcher(id).matches()) {
      throw new PaymentLookupException(INVALID_ID);
    }
    Payment payment = service.getPaymentById(UUID.fromString(id))
        .orElseThrow(() -> new PaymentLookupException(NOT_FOUND));
    return ResponseEntity.ok(payment);
  }

  // Retain the starter's singular path outside the public merchant contract.
  @GetMapping(path = "/payment/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Payment> getLegacyPayment(@PathVariable String id) {
    return getPayment(id);
  }
}
