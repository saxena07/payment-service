package com.example.payment_service.service;

import java.math.BigDecimal;

public interface PaymentGateway {

	/**
	 * Charges a payment.
	 *
	 * @param transactionId also passed as the gateway's idempotency key, so a retried call after a crash
	 *                      cannot charge twice
	 * @return {@code true} if the payment was approved, {@code false} if it was declined
	 */
	boolean charge(String transactionId, BigDecimal amount, String currency);
}
