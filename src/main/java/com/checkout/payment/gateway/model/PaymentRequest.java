package com.checkout.payment.gateway.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.time.YearMonth;

public record PaymentRequest(
    @NotNull(message = "is required")
    @Pattern(regexp = "[0-9]{14,19}", message = "must contain 14 to 19 digits")
    String cardNumber,

    @NotNull(message = "is required")
    @Min(value = 1, message = "must be between 1 and 12")
    @Max(value = 12, message = "must be between 1 and 12")
    Integer expiryMonth,

    @NotNull(message = "is required")
    @Min(value = 1000, message = "must have four digits")
    @Max(value = 9999, message = "must have four digits")
    Integer expiryYear,

    @NotNull(message = "is required")
    @Pattern(regexp = "USD|GBP|EUR", message = "must be USD, GBP or EUR")
    String currency,

    @NotNull(message = "is required")
    @Positive(message = "must be greater than zero")
    Long amount,

    @NotNull(message = "is required")
    @Pattern(regexp = "[0-9]{3,4}", message = "must contain 3 or 4 digits")
    String cvv
) {

  @JsonIgnore
  @Future(message = "must be after the current month")
  public YearMonth getExpiryDate() {
    // Leave missing and out-of-range components to the field constraints.
    if (expiryMonth == null || expiryMonth < 1 || expiryMonth > 12
        || expiryYear == null || expiryYear < 1000 || expiryYear > 9999) {
      return null;
    }
    return YearMonth.of(expiryYear, expiryMonth);
  }

  @Override
  public String toString() {
    return "PaymentRequest[redacted]";
  }
}
