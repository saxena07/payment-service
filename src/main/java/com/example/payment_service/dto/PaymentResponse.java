package com.example.payment_service.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.example.payment_service.entity.Payment;
import com.example.payment_service.entity.PaymentStatus;

public record PaymentResponse(
		String transactionId,
		BigDecimal amount,
		String currency,
		PaymentStatus status,
		Instant createdAt,
		Instant updatedAt) {

	public static PaymentResponse from(Payment payment) {
		return new PaymentResponse(
				payment.getTransactionId(),
				payment.getAmount(),
				payment.getCurrency(),
				payment.getStatus(),
				payment.getCreatedAt(),
				payment.getUpdatedAt());
	}
}
