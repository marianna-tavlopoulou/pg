package com.marianna.gateway.dto;

import com.marianna.gateway.domain.Currency;
import com.marianna.gateway.domain.PaymentMethod;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

// Limits match the payment_orders columns (amount NUMERIC(19,4), description VARCHAR(500)), so bad input is a 400
// here instead of a database error, or a silently rounded amount, later.
public record PaymentRequest(
        @NotNull UUID customerId,

        @NotNull @DecimalMin("0.01") @Digits(integer = 15, fraction = 4)
        BigDecimal amount,

        @NotNull Currency currency,
        @NotNull PaymentMethod method,
        @NotBlank @Size(max = 500) String description) {}
