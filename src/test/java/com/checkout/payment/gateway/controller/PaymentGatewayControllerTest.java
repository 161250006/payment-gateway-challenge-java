package com.checkout.payment.gateway.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.core.util.Yaml;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.test.web.client.match.MockRestRequestMatchers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.client.RestTemplate;

@Tag("integration")
@SpringBootTest(properties = "bank.base-url=http://bank.test")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class PaymentGatewayControllerTest {

  private static final String REQUEST = """
      {"cardNumber":"2222405343240007","expiryMonth":4,"expiryYear":2099,
       "currency":"GBP","amount":1050,"cvv":"0123"}
      """;
  private static final String BANK_URL = "http://bank.test/payments";

  @Autowired
  private MockMvc mvc;
  @Autowired
  private ObjectMapper json;
  @Autowired
  private RestTemplate http;
  @Autowired
  private MeterRegistry metrics;
  @SpyBean
  private PaymentsRepository payments;

  private MockRestServiceServer bank;

  @BeforeEach
  void setUpBank() {
    // Any call without an explicit expectation fails the test, including retries.
    bank = MockRestServiceServer.bindTo(http).build();
  }

  @AfterEach
  void verifyBank() {
    bank.verify();
  }

  @ParameterizedTest
  @CsvSource({"true, Authorized", "false, Declined"})
  void recordsTheBankDecisionAndReturnsTheSameMaskedPaymentOnRead(
      boolean authorized, String expected) throws Exception {
    var counter = metrics.counter("payments.decisions", "status", expected);
    double previous = counter.count();
    bank.expect(requestTo(BANK_URL))
        .andExpect(method(HttpMethod.POST))
        .andExpect(MockRestRequestMatchers.content().contentTypeCompatibleWith(APPLICATION_JSON))
        .andExpect(MockRestRequestMatchers.content().json("""
            {"card_number":"2222405343240007","expiry_date":"04/2099",
             "currency":"GBP","amount":1050,"cvv":"0123"}
            """, true))
        .andRespond(withSuccess("""
            {"authorized":%s,"authorization_code":"bank-only"}
            """.formatted(authorized), APPLICATION_JSON));

    var response = submit(REQUEST).andExpect(status().isCreated())
        .andExpect(header().exists("X-Request-Id"))
        .andExpect(header().string("Cache-Control", "no-store"))
        .andReturn().getResponse();
    String body = response.getContentAsString();
    UUID id = UUID.fromString(json.readTree(body).required("id").asText());
    assertThat(response.getHeader("Location")).isEqualTo("/payments/" + id);
    assertThat(json.readTree(body)).isEqualTo(json.readTree("""
        {"id":"%s","status":"%s","cardNumberLastFour":"0007","expiryMonth":4,
         "expiryYear":2099,"currency":"GBP","amount":1050}
        """.formatted(id, expected)));
    assertThat(counter.count()).isEqualTo(previous + 1);

    for (String path : new String[]{"/payments/", "/payment/"}) {
      mvc.perform(get(path + id)).andExpect(status().isOk())
          .andExpect(content().json(body, true));
    }
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void correlatesTheResponseBankCallAndLogUsingAGatewayGeneratedId(CapturedOutput output)
      throws Exception {
    var bankRequestId = new AtomicReference<String>();
    bank.expect(requestTo(BANK_URL))
        .andExpect(request -> bankRequestId.set(request.getHeaders().getFirst("X-Request-Id")))
        .andRespond(withSuccess("{\"authorized\":true}", APPLICATION_JSON));
    var response = mvc.perform(post("/payments").contentType(APPLICATION_JSON)
            .header("X-Request-Id", "untrusted-input").content(REQUEST))
        .andExpect(status().isCreated()).andReturn().getResponse();
    String requestId = response.getHeader("X-Request-Id");
    assertThat(UUID.fromString(requestId).toString()).isEqualTo(bankRequestId.get());
    assertThat(output.getAll()).contains("requestId=" + requestId)
        .doesNotContain("untrusted-input", "2222405343240007");
    mvc.perform(get(response.getHeader("Location"))).andExpect(status().isOk())
        .andExpect(header().exists("X-Request-Id"))
        .andExpect(header().string("X-Request-Id", not(requestId)))
        .andExpect(header().string("Cache-Control", "no-store"));
  }

  @Test
  void rejectsUnsupportedContentTypesBeforeProcessing() throws Exception {
    mvc.perform(post("/payments").contentType("text/plain").content(REQUEST))
        .andExpect(status().isUnsupportedMediaType())
        .andExpect(header().string("Accept", "application/json"))
        .andExpect(header().exists("X-Request-Id"))
        .andExpect(content().json("""
            {"status":"Rejected","message":"Use Content-Type application/json"}
            """, true));
    verifyNoInteractions(payments);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/v3/api-docs", "/v3/api-docs.yaml"})
  void publishesTheMerchantContractUsedForCodeGeneration(String endpoint) throws Exception {
    var yaml = Yaml.mapper();
    try (var source = getClass().getResourceAsStream("/openapi.yaml")) {
      byte[] response = mvc.perform(get(endpoint)).andExpect(status().isOk())
          .andReturn().getResponse().getContentAsByteArray();
      var published = endpoint.endsWith(".yaml") ? yaml.readTree(response) : json.readTree(response);
      assertThat(published).isEqualTo(yaml.readTree(source));
    }
  }

  @Test
  void documentsPaymentDecisionsAndErrorsWithoutExposingSecretsInTheResponseSchema()
      throws Exception {
    mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
        .andExpect(jsonPath("$.paths['/payments'].post.responses['201'].headers.Location").exists())
        .andExpect(jsonPath("$.paths['/payments'].post.responses['415']").exists())
        .andExpect(jsonPath("$.paths['/payments'].post.responses['503'].headers.X-Request-Id")
            .exists())
        .andExpect(jsonPath("$.paths['/payments/{id}'].get.responses['200'].headers.Cache-Control")
            .exists())
        .andExpect(jsonPath("$.paths['/payments/{id}'].get.responses['404']").exists())
        .andExpect(jsonPath("$.components.schemas.Payment.properties.cardNumberLastFour").exists())
        .andExpect(jsonPath("$.components.schemas.Payment.properties.cardNumber").doesNotExist())
        .andExpect(jsonPath("$.components.schemas.Payment.properties.cvv").doesNotExist());
  }

  @Test
  void returnsNotFoundForAnUnknownPayment() throws Exception {
    mvc.perform(get("/payment/" + UUID.randomUUID())).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Payment not found"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"not-a-uuid", "1-1-1-1-1", " ", "e311ff1f-a799-473f-884a-f6e821c69a1g"})
  void rejectsMalformedIdsBeforeLookup(String id) throws Exception {
    mvc.perform(get("/payments/{id}", id)).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value("InvalidId"));
    verifyNoInteractions(payments);
  }

  @Test
  void rejectsUnknownAndConflictingPropertyNames() throws Exception {
    rejected(REQUEST.replace("}", ",\"card_number\":\"2222405343240008\"}"));
    rejected(REQUEST.replace("}", ",\"expiryDate\":\"04/2099\"}"));
  }

  @Test
  void reportsEveryMissingFieldInEnglish() throws Exception {
    rejected("{}").andExpect(content().json("""
        {"errors":{"cardNumber":"is required","expiryMonth":"is required",
         "expiryYear":"is required","currency":"is required",
         "amount":"is required","cvv":"is required"}}
        """));
  }

  @ParameterizedTest
  @CsvSource({
      "cardNumber, 1234567890123", "cardNumber, 12345678901234567890",
      "cardNumber, 1234567890123a", "cardNumber, '2222 4053 4324 0007'",
      "expiryMonth, 0", "expiryMonth, 13", "expiryYear, 10000", "expiryYear, 2000",
      "currency, JPY", "currency, usd", "currency, EU",
      "amount, 0", "amount, -100", "cvv, 12", "cvv, 12345", "cvv, 12x"
  })
  void rejectsInvalidFieldsLocally(String field, String value) throws Exception {
    ObjectNode input = (ObjectNode) json.readTree(REQUEST);
    if (input.get(field).isNumber()) {
      input.put(field, Integer.parseInt(value));
    } else {
      input.put(field, value);
    }
    String error = field.equals("expiryYear") && value.equals("2000") ? "expiryDate" : field;
    rejected(input.toString()).andExpect(jsonPath("$.errors." + error).isString());
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "1.5", "1.0", "1e2", "\"100\"", "true", "null", "9223372036854775808", "2,\"amount\":1"
  })
  void rejectsInvalidAmountsAndDuplicateKeys(String value) throws Exception {
    rejected(REQUEST.replace("1050", value));
  }

  @Test
  void rejectsMalformedBodiesAndNumericCardData() throws Exception {
    rejected("{");
    rejected("null");
    rejected(REQUEST + "{}");
    rejected(REQUEST.replace("\"0123\"", "123"));
    rejected(REQUEST.replace("\"2222405343240007\"", "2222405343240007"));
    rejected(REQUEST.replace("\"expiryMonth\":4", "\"expiryMonth\":4.1"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "{}", "null", "not json", "{\"authorized\":\"false\"}",
      "{\"authorized\":null}", "{\"authorized\":0}", "{\"authorized\":true} {}"})
  void ignoresMissingOrAmbiguousBankDecisions(String response) throws Exception {
    failsWithoutRecording(withSuccess(response, APPLICATION_JSON), 502, "BankError");
  }

  @Test
  void rejectsUnexpectedSuccessCodesEvenWithAnAuthorizationFlag() throws Exception {
    failsWithoutRecording(withStatus(HttpStatus.CREATED).body("{\"authorized\":true}"),
        502, "BankError");
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void neverEchoesOrLogsSensitiveInputOrBankErrors(CapturedOutput output) throws Exception {
    var response = rejected(REQUEST.replace("0123", "secret-cvv")).andReturn().getResponse();
    failsWithoutRecording(withStatus(HttpStatus.BAD_REQUEST).body("private bank response"),
        502, "BankError");
    assertThat(output.getAll()).contains(response.getHeader("X-Request-Id"))
        .doesNotContain("2222405343240007", "secret-cvv", "private bank response");
    assertThat(response.getContentAsString()).doesNotContain("secret-cvv", "2222405343240007");
  }

  @Test
  void differentiatesBankOutageConnectionFailureAndTimeout() throws Exception {
    failsWithoutRecording(withStatus(HttpStatus.SERVICE_UNAVAILABLE), 503, "BankUnavailable");
    bank.reset();
    failsWithoutRecording(withException(new ConnectException()), 503, "BankUnavailable");
    bank.reset();
    failsWithoutRecording(withException(new SocketTimeoutException()), 504, "BankTimeout");
  }

  private ResultActions submit(String body) throws Exception {
    return mvc.perform(post("/payments").contentType(APPLICATION_JSON).content(body));
  }

  private ResultActions rejected(String body) throws Exception {
    ResultActions result = submit(body).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value("Rejected"))
        .andExpect(jsonPath("$.id").doesNotExist());
    verifyNoInteractions(payments);
    return result;
  }

  private void failsWithoutRecording(ResponseCreator response, int httpStatus, String error)
      throws Exception {
    bank.expect(requestTo(BANK_URL)).andRespond(response);
    submit(REQUEST).andExpect(status().is(httpStatus))
        .andExpect(jsonPath("$.status").value(error))
        .andExpect(jsonPath("$.id").doesNotExist())
        .andExpect(content().string(not(containsString("private bank response"))));
    verifyNoInteractions(payments);
  }
}
