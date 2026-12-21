package com.marianna.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.marianna.gateway.domain.Currency;
import com.marianna.gateway.domain.PaymentMethod;
import com.marianna.gateway.domain.PaymentStatus;
import com.marianna.gateway.dto.PaymentRequest;
import com.marianna.gateway.dto.PaymentResponse;
import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.test.web.servlet.MvcResult;

@ExtendWith(OutputCaptureExtension.class)
class PaymentControllerIT extends BaseIntegrationTest {

    private static PaymentRequest request(String amount, String description) {
        return new PaymentRequest(
                UUID.randomUUID(), new BigDecimal(amount), Currency.EUR, PaymentMethod.CARD, description);
    }

    private ProblemDetail problem(MvcResult result) throws Exception {
        return objectMapper.readValue(result.getResponse().getContentAsString(), ProblemDetail.class);
    }

    @Test
    @DisplayName("Description of 500 chars is accepted")
    void shouldAcceptDescriptionAtColumnLimit() throws Exception {
        MvcResult result = createPaymentRaw(
                request("100", "d".repeat(500)), UUID.randomUUID().toString());

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    @DisplayName("Description over 500 chars returns 400, not a 409 from the database")
    void shouldRejectDescriptionOverColumnLimit() throws Exception {
        MvcResult result = assertBadRequest(
                request("100", "d".repeat(501)), UUID.randomUUID().toString());

        assertThat(problem(result).getDetail()).contains("description");
    }

    @Test
    @DisplayName("Idempotency-Key of 255 chars is accepted")
    void shouldAcceptIdempotencyKeyAtColumnLimit() throws Exception {
        MvcResult result = createPaymentRaw(request("100", "Order #1"), randomKey(255));

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    @DisplayName("Idempotency-Key over 255 chars returns 400, not a 409 from the database")
    void shouldRejectIdempotencyKeyOverColumnLimit() throws Exception {
        MvcResult result = assertBadRequest(request("100", "Order #1"), randomKey(256));

        assertThat(problem(result).getDetail()).contains("Idempotency-Key");
    }

    @Test
    @DisplayName("Blank Idempotency-Key returns 400")
    void shouldRejectBlankIdempotencyKey() throws Exception {
        MvcResult result = assertBadRequest(request("100", "Order #1"), "   ");

        assertThat(problem(result).getDetail()).contains("Idempotency-Key");
    }

    @Test
    @DisplayName("Amount with 4 decimals is stored exactly")
    void shouldStoreAmountWithFourDecimalsExactly() throws Exception {
        PaymentResponse created =
                createPayment(request("10.1234", "Order #1"), UUID.randomUUID().toString());

        assertThat(getPayment(created.id().toString()).amount()).isEqualByComparingTo("10.1234");
    }

    @Test
    @DisplayName("Amount with 5 decimals returns 400 instead of being rounded")
    void shouldRejectAmountWithMoreThanFourDecimals() throws Exception {
        MvcResult result = assertBadRequest(
                request("10.00001", "Order #1"), UUID.randomUUID().toString());

        assertThat(problem(result).getDetail()).contains("amount");
    }

    @Test
    @DisplayName("Amount with more than 15 integer digits returns 400")
    void shouldRejectAmountWithMoreThanFifteenIntegerDigits() throws Exception {
        assertBadRequest(
                request("1234567890123456", "Order #1"), UUID.randomUUID().toString());
    }

    @Test
    @DisplayName("Validation errors list the failing fields as Validation Failed problems")
    void shouldReturnValidationProblemWithoutExceptionText() throws Exception {
        MvcResult result = assertBadRequest(
                request("10.00001", "d".repeat(501)), UUID.randomUUID().toString());

        ProblemDetail problem = problem(result);
        assertThat(problem.getTitle()).isEqualTo("Validation Failed");
        assertThat(problem.getDetail()).contains("amount", "description").doesNotContain("Exception");
    }

    private static String randomKey(int length) {
        return UUID.randomUUID().toString().concat("k".repeat(length)).substring(0, length);
    }

    @Test
    @DisplayName("Valid payment completes successfully and returns 201")
    void shouldCompleteValidPayment() throws Exception {

        PaymentRequest request = new PaymentRequest(
                UUID.randomUUID(), new BigDecimal(1500), Currency.EUR, PaymentMethod.CARD, "Order #1");

        PaymentResponse response = createPayment(request, UUID.randomUUID().toString());
        assertThat(response.amount()).isEqualByComparingTo(new BigDecimal(1500));
        assertThat(response.currency()).isEqualTo(Currency.EUR);
        assertThat(response.id()).isNotNull();
        assertThat(response.status()).isEqualTo(PaymentStatus.COMPLETED);
    }

    @Test
    @DisplayName("Should retrieve existing payment")
    void shouldRetrieveExistingPayment() throws Exception {
        PaymentRequest request = new PaymentRequest(
                UUID.randomUUID(), new BigDecimal(1500), Currency.EUR, PaymentMethod.CARD, "Order #1");
        String idempotencyKey = UUID.randomUUID().toString();

        PaymentResponse response = createPayment(request, idempotencyKey);
        assertThat(response.amount()).isEqualByComparingTo(new BigDecimal(1500));
        assertThat(response.currency()).isEqualTo(Currency.EUR);
        assertThat(response.id()).isNotNull();
        assertThat(response.status()).isEqualTo(PaymentStatus.COMPLETED);

        PaymentResponse response2 = getPayment(response.id().toString());
        assertThat(response2.amount()).isEqualByComparingTo(response.amount());
        assertThat(response2.currency()).isEqualTo(Currency.EUR);
        assertThat(response2.id()).isEqualTo(response.id());
        assertThat(response2.status()).isEqualTo(PaymentStatus.COMPLETED);
    }

    @Test
    @DisplayName("Send payment with  same Idempotency-Key twice, second response should be identical, still 201")
    void shouldReturnIdenticalPayment() throws Exception {

        PaymentRequest request = new PaymentRequest(
                UUID.randomUUID(), new BigDecimal(1500), Currency.EUR, PaymentMethod.CARD, "Order #1");
        String idempotencyKey = UUID.randomUUID().toString();

        PaymentResponse response = createPayment(request, idempotencyKey);
        assertThat(response.amount()).isEqualByComparingTo(new BigDecimal(1500));
        assertThat(response.currency()).isEqualTo(Currency.EUR);
        assertThat(response.id()).isNotNull();
        assertThat(response.status()).isEqualTo(PaymentStatus.COMPLETED);

        PaymentResponse response2 = createPayment(request, idempotencyKey);
        assertThat(response2.amount()).isEqualByComparingTo(response.amount());
        assertThat(response2.id()).isEqualTo(response.id());
        assertThat(response2.status()).isEqualTo(response.status());
        assertThat(response2.currency()).isEqualTo(response.currency());
        assertThat(response2.createdAt().truncatedTo(ChronoUnit.MILLIS))
                .isEqualTo(response.createdAt().truncatedTo(ChronoUnit.MILLIS));
        assertThat(response2.method()).isEqualTo(response.method());
    }

    @Test
    @DisplayName("Missing Idempotency-Key should return 400")
    void shouldReturn400WhenIdempotencyKeyMissing() throws Exception {
        PaymentRequest request = new PaymentRequest(
                UUID.randomUUID(), new BigDecimal(1500), Currency.EUR, PaymentMethod.CARD, "Order #1");

        mockMvc.perform(post("/api/v1/payments")
                        .header("Authorization", "Bearer " + authToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andReturn();
    }

    @Test
    @DisplayName("Unknown currency should return 400")
    void shouldRejectUnknownCurrency() throws Exception {
        String body =
                objectMapper.writeValueAsString(request("100", "Order #1")).replace("\"EUR\"", "\"XXX\"");
        assertThat(body).contains("\"XXX\"");

        mockMvc.perform(post("/api/v1/payments")
                        .header("Authorization", "Bearer " + authToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Amount zero should return 400")
    void shouldRejectZeroAmount() throws Exception {
        PaymentRequest request =
                new PaymentRequest(UUID.randomUUID(), new BigDecimal(0), Currency.EUR, PaymentMethod.CARD, "Order #1");

        assertBadRequest(request, UUID.randomUUID().toString());
    }

    @Test
    @DisplayName("Negative amount should return 400")
    void shouldRejectNegativeAmount() throws Exception {
        PaymentRequest request = new PaymentRequest(
                UUID.randomUUID(), new BigDecimal(-10), Currency.EUR, PaymentMethod.CARD, "Order #1");

        assertBadRequest(request, UUID.randomUUID().toString());
    }

    @Test
    @DisplayName("Missing customerId should return 400")
    void shouldRejectNullCustomerId() throws Exception {
        PaymentRequest request =
                new PaymentRequest(null, new BigDecimal(10), Currency.EUR, PaymentMethod.CARD, "Order #1");

        assertBadRequest(request, UUID.randomUUID().toString());
    }

    @Test
    @DisplayName("Payments with amount 15000 → status DECLINED")
    void shouldDeclinePaymentWithVeryHighAmount() throws Exception {

        PaymentRequest request = new PaymentRequest(
                UUID.randomUUID(), new BigDecimal("15000"), Currency.EUR, PaymentMethod.CARD, "Order #1");

        PaymentResponse response = createPayment(request, UUID.randomUUID().toString());
        assertThat(response.amount()).isEqualByComparingTo(new BigDecimal("15000"));
        assertThat(response.currency()).isEqualTo(Currency.EUR);
        assertThat(response.id()).isNotNull();
        assertThat(response.status()).isEqualTo(PaymentStatus.DECLINED);
    }

    @Test
    @DisplayName("Search payment with non existant id should return 404")
    void shouldReturn404WhenSearchingForNonExistantId(CapturedOutput output) throws Exception {
        UUID id = UUID.randomUUID();

        MvcResult mvcResult = mockMvc.perform(get("/api/v1/payments/{id}", id)
                        .header("Authorization", "Bearer " + authToken())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andReturn();

        // A client error, so warn without a stack trace, not error.
        assertThat(output.getOut().lines().filter(line -> line.contains(id.toString())))
                .isNotEmpty()
                .allMatch(line -> line.contains("WARN"));
    }

    @Test
    @DisplayName("Search payment with existant id but invalid merchant id should return 404")
    void shouldReturn404WhenSearchingForExistantIdWithInvalidMerchantId() throws Exception {

        PaymentRequest request = new PaymentRequest(
                UUID.randomUUID(), new BigDecimal(1500), Currency.EUR, PaymentMethod.CARD, "Order #1");
        PaymentResponse response = createPayment(request, UUID.randomUUID().toString());

        MvcResult mvcResult = mockMvc.perform(get("/api/v1/payments/{id}", response.id())
                        .with(user(UUID.randomUUID().toString()))
                        // .header("Authorization", "Bearer " + authToken())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andReturn();
    }

    @Test
    @DisplayName("Missing JWT should return 401")
    void shouldReturn401WhenTokenMissing() throws Exception {
        PaymentRequest request = new PaymentRequest(
                UUID.randomUUID(), new BigDecimal(1500), Currency.EUR, PaymentMethod.CARD, "Order #1");

        MvcResult mvcResult = mockMvc.perform(post("/api/v1/payments")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andReturn();
    }

    @Test
    @DisplayName("Invalid JWT should return 401")
    void shouldReturn401WhenTokenInvalid() throws Exception {
        PaymentRequest request = new PaymentRequest(
                UUID.randomUUID(), new BigDecimal(1500), Currency.EUR, PaymentMethod.CARD, "Order #1");

        MvcResult mvcResult = mockMvc.perform(post("/api/v1/payments")
                        .header("Authorization", "Bearer invalidToken")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andReturn();
    }
}
