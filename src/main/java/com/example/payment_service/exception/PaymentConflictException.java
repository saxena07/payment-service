package com.example.payment_service.exception;

import lombok.Getter;

@Getter
public class PaymentConflictException extends RuntimeException {

	public enum Reason {
		DIFFERENT_REQUEST,
		IN_PROGRESS
	}

	private final String transactionId;
	private final Reason reason;

	private PaymentConflictException(String transactionId, Reason reason, String message) {
		super(message);
		this.transactionId = transactionId;
		this.reason = reason;
	}

	public static PaymentConflictException differentRequest(String transactionId) {
		return new PaymentConflictException(transactionId, Reason.DIFFERENT_REQUEST,
				"Transaction ID " + transactionId + " was already used with a different amount or currency");
	}

	public static PaymentConflictException inProgress(String transactionId) {
		return new PaymentConflictException(transactionId, Reason.IN_PROGRESS,
				"Payment " + transactionId + " is still being processed; retry later");
	}
}
