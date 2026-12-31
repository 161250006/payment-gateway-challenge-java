package com.checkout.payment.gateway.bank;

public class BankException extends RuntimeException {

  public enum Failure {
    UNAVAILABLE, TIMEOUT, INVALID_RESPONSE
  }

  private final Failure failure;

  public BankException(Failure failure) {
    super(failure.name());
    this.failure = failure;
  }

  public Failure failure() {
    return failure;
  }
}
