package com.checkout.payment.gateway.bank;

import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.PaymentRequest;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.net.SocketTimeoutException;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

@Component
public class BankClient {

  private final RestTemplate http;
  private final ObjectMapper json;

  public BankClient(RestTemplate http, ObjectMapper json) {
    this.http = http;
    this.json = json;
  }

  public PaymentStatus authorize(PaymentRequest payment) {
    try {
      // The simulator can return JSON without an application/json content type.
      ResponseEntity<String> response =
          http.postForEntity("/payments", BankRequest.from(payment), String.class);
      if (response.getStatusCode() != HttpStatus.OK || response.getBody() == null) {
        throw new BankException(BankException.Failure.INVALID_RESPONSE);
      }
      JsonNode decision = json.readTree(response.getBody()).path("authorized");
      if (!decision.isBoolean()) {
        throw new BankException(BankException.Failure.INVALID_RESPONSE);
      }
      return decision.booleanValue() ? PaymentStatus.AUTHORIZED : PaymentStatus.DECLINED;
    } catch (ResourceAccessException ex) {
      throw new BankException(ex.getRootCause() instanceof SocketTimeoutException
          ? BankException.Failure.TIMEOUT : BankException.Failure.UNAVAILABLE);
    } catch (HttpServerErrorException ex) {
      throw new BankException(BankException.Failure.UNAVAILABLE);
    } catch (RestClientException | JsonProcessingException ex) {
      // Bank error bodies and parser exceptions may contain sensitive input.
      throw new BankException(BankException.Failure.INVALID_RESPONSE);
    }
  }

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  private record BankRequest(String cardNumber, String expiryDate, String currency,
                             long amount, String cvv) {

    static BankRequest from(PaymentRequest payment) {
      String expiry = String.format(Locale.ROOT, "%02d/%04d",
          payment.expiryMonth(), payment.expiryYear());
      return new BankRequest(payment.cardNumber(), expiry, payment.currency(),
          payment.amount(), payment.cvv());
    }

    @Override
    public String toString() {
      return "BankRequest[redacted]";
    }
  }
}
