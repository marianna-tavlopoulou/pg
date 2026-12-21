package com.marianna.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.marianna.gateway.domain.Currency;
import com.marianna.gateway.domain.InvalidStateTransitionException;
import com.marianna.gateway.domain.PaymentMethod;
import com.marianna.gateway.domain.PaymentOrder;
import com.marianna.gateway.dto.PaymentRequest;
import com.marianna.gateway.dto.PaymentResponse;
import com.marianna.gateway.port.PaymentRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.ProblemDetail;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Database errors that request validation normally prevents, forced through the real adapter and Postgres by
 * rewriting the order on its way to the repository. They must not come back as "duplicate idempotency key" (409), and
 * no response may carry SQL or constraint details.
 */
class PaymentErrorResponseIT extends BaseIntegrationTest {

    @SpyBean
    PaymentRepository paymentRepository;

    @Test
    @DisplayName("Value too long for its column (Postgres 22001) returns a generic 500, not 409")
    void valueTooLongIsNotADuplicate() throws Exception {
        String marker = "rewrite-to-long-description";
        rewriteOrdersWithDescription(marker, order -> withDescription(order, "d".repeat(501)));

        MvcResult result = createPaymentRaw(request(marker), UUID.randomUUID().toString());

        assertGenericServerError(result);
    }

    @Test
    @DisplayName("Primary-key clash (also SQLState 23505) returns a generic 500, not 409")
    void primaryKeyClashIsNotADuplicate() throws Exception {
        PaymentResponse existing =
                createPayment(request("Order #1"), UUID.randomUUID().toString());
        String marker = "rewrite-to-existing-id";
        rewriteOrdersWithDescription(marker, order -> withId(order, existing.id()));

        MvcResult result = createPaymentRaw(request(marker), UUID.randomUUID().toString());

        assertGenericServerError(result);
    }

    @ParameterizedTest
    @MethodSource("internalExceptions")
    @DisplayName("Internal exception reaching the controller returns a generic 500, not a 4xx")
    void internalExceptionIsAServerError(RuntimeException exception) throws Exception {
        String marker = "throw-from-save-and-flush";
        doThrow(exception)
                .when(paymentRepository)
                .saveAndFlush(argThat(order -> order != null && marker.equals(order.description())));

        MvcResult result = createPaymentRaw(request(marker), UUID.randomUUID().toString());

        assertGenericServerError(result);
        assertThat(result.getResponse().getContentAsString()).doesNotContain(exception.getMessage());
    }

    static Stream<RuntimeException> internalExceptions() {
        return Stream.of(
                new IllegalStateException("internal state detail"),
                new IllegalArgumentException("internal argument detail"),
                new InvalidStateTransitionException("internal transition detail"));
    }

    @Test
    @DisplayName("Duplicate key whose original payment can't be read returns a generic 500 without retry advice")
    void unreadableOriginalIsAServerError() throws Exception {
        MvcResult result = submitDuplicateWithUnreadableOriginal();

        assertGenericServerError(result);
        assertThat(result.getResponse().getContentAsString()).doesNotContain("Retry the request");
    }

    @Test
    @DisplayName("Duplicate key whose original payment can't be read is logged once, at error")
    void unreadableOriginalIsLoggedOnce() throws Exception {
        Logger appLogger = (Logger) LoggerFactory.getLogger("com.marianna.gateway");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        appLogger.addAppender(appender);
        try {
            submitDuplicateWithUnreadableOriginal();
        } finally {
            appLogger.detachAppender(appender);
        }

        // MockMvc handles the request on this thread; the filter keeps out the background outbox poller.
        String requestThread = Thread.currentThread().getName();
        assertThat(List.copyOf(appender.list))
                .filteredOn(event -> event.getThreadName().equals(requestThread) && event.getLevel() == Level.ERROR)
                .hasSize(1);
    }

    private MvcResult submitDuplicateWithUnreadableOriginal() throws Exception {
        String key = UUID.randomUUID().toString();
        createPayment(request("Order #1"), key);
        doReturn(Optional.empty()).when(paymentRepository).findByIdempotencyKey(key);

        return createPaymentRaw(request("Order #1"), key);
    }

    private void rewriteOrdersWithDescription(String marker, UnaryOperator<PaymentOrder> rewrite) {
        // The rewritten order no longer carries the marker, so the nested call reaches the real adapter.
        doAnswer(invocation -> paymentRepository.saveAndFlush(rewrite.apply(invocation.getArgument(0))))
                .when(paymentRepository)
                .saveAndFlush(argThat(order -> order != null && marker.equals(order.description())));
    }

    private void assertGenericServerError(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(500);
        ProblemDetail problem = problem(result);
        assertThat(problem.getTitle()).isEqualTo("Internal Server Error");
        assertThat(problem.getDetail()).isEqualTo("An unexpected error occurred.");
        assertNoRawExceptionText(result);
    }

    private static void assertNoRawExceptionText(MvcResult result) throws Exception {
        assertThat(result.getResponse().getContentAsString())
                .doesNotContainIgnoringCase("payment_orders")
                .doesNotContainIgnoringCase("sql")
                .doesNotContainIgnoringCase("constraint")
                .doesNotContainIgnoringCase("value too long")
                .doesNotContainIgnoringCase("duplicate key value")
                .doesNotContain("Exception");
    }

    private ProblemDetail problem(MvcResult result) throws Exception {
        return objectMapper.readValue(result.getResponse().getContentAsString(), ProblemDetail.class);
    }

    private static PaymentRequest request(String description) {
        return new PaymentRequest(
                UUID.randomUUID(), new BigDecimal("100"), Currency.EUR, PaymentMethod.CARD, description);
    }

    private static PaymentOrder withDescription(PaymentOrder o, String description) {
        return new PaymentOrder(
                o.id(),
                o.customerId(),
                o.merchantId(),
                o.amount(),
                o.currency(),
                o.method(),
                o.status(),
                o.idempotencyKey(),
                description,
                o.createdAt(),
                o.updatedAt(),
                o.version());
    }

    private static PaymentOrder withId(PaymentOrder o, UUID id) {
        return new PaymentOrder(
                id,
                o.customerId(),
                o.merchantId(),
                o.amount(),
                o.currency(),
                o.method(),
                o.status(),
                o.idempotencyKey(),
                "Order #1",
                o.createdAt(),
                o.updatedAt(),
                o.version());
    }
}
