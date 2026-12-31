package com.checkout.payment.gateway.model;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PaymentRequestTest {

  private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
  private static final Clock DECEMBER =
      Clock.fixed(Instant.parse("2030-12-01T00:00:00Z"), ZoneOffset.UTC);
  private final Validator validator = FACTORY.usingContext().clockProvider(() -> DECEMBER)
      .getValidator();

  @AfterAll
  static void closeFactory() {
    FACTORY.close();
  }

  @ParameterizedTest
  @CsvSource({"11, 2030, false", "12, 2030, false", "1, 2031, true", "12, 2031, true"})
  void requiresAFutureMonthAcrossYearBoundary(int month, int year, boolean valid) {
    var request = new PaymentRequest("12345678901234", month, year, "USD", 1L, "001");
    assertThat(validator.validate(request).isEmpty()).isEqualTo(valid);
  }

  @Test
  void acceptsMaximumCardAndCvvLengthsAndLargeAmounts() {
    var request = new PaymentRequest("0001234567890123456", 12, 2031, "EUR",
        Long.MAX_VALUE, "0009");
    assertThat(validator.validate(request)).isEmpty();
    assertThat(request.toString()).doesNotContain(request.cardNumber(), request.cvv());
  }
}
