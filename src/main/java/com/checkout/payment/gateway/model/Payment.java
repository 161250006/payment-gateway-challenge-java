package com.checkout.payment.gateway.model;

import com.checkout.payment.gateway.enums.PaymentStatus;
import java.util.UUID;

public record Payment(
    UUID id,
    PaymentStatus status,
    String cardNumberLastFour,
    int expiryMonth,
    int expiryYear,
    String currency,
    long amount
) {

  public static Payment from(PaymentRequest request, PaymentStatus status) {
    String number = request.cardNumber();
    return new Payment(UUID.randomUUID(), status, number.substring(number.length() - 4),
        request.expiryMonth(), request.expiryYear(), request.currency(), request.amount());
  }
}
