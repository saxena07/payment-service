package com.example.payment_service.exception;

import lombok.Getter;

@Getter
public class PaymentNotFoundException extends RuntimeException {

	private final String transactionId;

	public PaymentNotFoundException(String transactionId) {
		super("No payment found for transaction ID " + transactionId);
		this.transactionId = transactionId;
	}
}
