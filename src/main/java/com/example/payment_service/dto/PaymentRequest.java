package com.example.payment_service.dto;

import java.math.BigDecimal;

import com.example.payment_service.entity.Payment;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PaymentRequest(

		@NotBlank
		@Size(max = Payment.TRANSACTION_ID_MAX_LENGTH)
		@Pattern(regexp = "[A-Za-z0-9._:-]+", message = "may contain only letters, digits, '.', '_', ':' and '-'")
		String transactionId,

		@NotNull
		@DecimalMin(value = "0.01")
		@Digits(integer = 17, fraction = 2)
		BigDecimal amount,

		@NotNull
		@Pattern(regexp = "[A-Z]{3}", message = "must be a 3-letter ISO 4217 code in upper case, such as INR")
		String currency) {
}
