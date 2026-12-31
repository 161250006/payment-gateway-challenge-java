package com.checkout.payment.gateway.service;

import com.checkout.payment.gateway.bank.BankClient;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.Payment;
import com.checkout.payment.gateway.model.PaymentRequest;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class PaymentGatewayService {

  private static final Logger LOG = LoggerFactory.getLogger(PaymentGatewayService.class);

  private final PaymentsRepository payments;
  private final BankClient bank;
  private final MeterRegistry metrics;

  public PaymentGatewayService(PaymentsRepository payments, BankClient bank,
      MeterRegistry metrics) {
    this.payments = payments;
    this.bank = bank;
    this.metrics = metrics;
  }

  public Payment processPayment(PaymentRequest request) {
    PaymentStatus status = bank.authorize(request);
    Payment payment = Payment.from(request, status);
    payments.add(payment);
    metrics.counter("payments.decisions", "status", status.getName()).increment();
    LOG.info("Payment recorded paymentId={} status={}", payment.id(), status.getName());
    return payment;
  }

  public Optional<Payment> getPaymentById(UUID id) {
    return payments.get(id);
  }
}
