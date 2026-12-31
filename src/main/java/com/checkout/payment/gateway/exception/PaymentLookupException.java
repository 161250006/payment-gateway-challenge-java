package com.checkout.payment.gateway.exception;

public class PaymentLookupException extends RuntimeException {

  public enum Failure {
    INVALID_ID, NOT_FOUND
  }

  private final Failure failure;

  public PaymentLookupException(Failure failure) {
    super(failure.name());
    this.failure = failure;
  }

  public Failure failure() {
    return failure;
  }
}
