package com.checkout.payment.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.checkout.payment.gateway.bank.BankClient;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.Payment;
import com.checkout.payment.gateway.model.PaymentRequest;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class PaymentGatewayServiceTest {

  @Test
  void concurrentAttemptsKeepIndependentIdsAmountsAndDecisions() throws Exception {
    BankClient bank = mock(BankClient.class);
    when(bank.authorize(any())).thenAnswer(call -> {
      PaymentRequest request = call.getArgument(0);
      return request.currency().equals("GBP") ? PaymentStatus.AUTHORIZED : PaymentStatus.DECLINED;
    });
    var workers = Executors.newFixedThreadPool(6);
    var metrics = new SimpleMeterRegistry();
    try {
      var service = new PaymentGatewayService(new PaymentsRepository(), bank, metrics);
      var jobs = IntStream.rangeClosed(1, 36)
          .<Callable<Payment>>mapToObj(amount -> () -> service.processPayment(
              new PaymentRequest("2222405343240007", 4, 2099,
                  amount % 2 == 0 ? "GBP" : "EUR", (long) amount, "012")))
          .toList();

      var results = workers.invokeAll(jobs, 10, TimeUnit.SECONDS);
      var ids = new HashSet<UUID>();
      for (int i = 0; i < results.size(); i++) {
        Payment payment = results.get(i).get();
        assertThat(ids.add(payment.id())).isTrue();
        assertThat(payment.amount()).isEqualTo(i + 1);
        assertThat(payment.status()).isEqualTo(
            payment.amount() % 2 == 0 ? PaymentStatus.AUTHORIZED : PaymentStatus.DECLINED);
        assertThat(service.getPaymentById(payment.id())).contains(payment);
      }
      verify(bank, times(jobs.size())).authorize(any());
      for (PaymentStatus status : PaymentStatus.values()) {
        assertThat(metrics.get("payments.decisions").tag("status", status.getName())
            .counter().count()).isEqualTo(18);
      }
    } finally {
      workers.shutdownNow();
      metrics.close();
    }
  }
}
