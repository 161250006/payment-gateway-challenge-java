package com.checkout.payment.gateway.model;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.core.util.Yaml;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PaymentContractTest {

  @ParameterizedTest
  @ValueSource(classes = {PaymentRequest.class, Payment.class, ErrorResponse.class})
  void handWrittenRecordsMatchTheContractFields(Class<?> model) throws IOException {
    try (var contract = getClass().getResourceAsStream("/openapi.yaml")) {
      var yaml = Yaml.mapper();
      var schema = yaml.readTree(contract).at("/components/schemas/" + model.getSimpleName());
      var names = Arrays.stream(model.getRecordComponents()).map(RecordComponent::getName).toList();
      assertThat(schema.path("properties").fieldNames()).toIterable()
          .containsExactlyInAnyOrderElementsOf(names);
      var required = model == ErrorResponse.class ? List.of("status", "message") : names;
      assertThat(yaml.treeToValue(schema.path("required"), String[].class))
          .containsExactlyInAnyOrderElementsOf(required);
    }
  }
}
