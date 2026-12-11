package com.example.payment_service.service;

import java.math.BigDecimal;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class FakePaymentGateway implements PaymentGateway {

	private final Duration delay;
	private final BigDecimal declineAbove;

	public FakePaymentGateway(
			@Value("${payment.gateway.delay:0ms}") Duration delay,
			@Value("${payment.gateway.decline-above:100000.00}") BigDecimal declineAbove) {
		this.delay = delay;
		this.declineAbove = declineAbove;
	}

	@Override
	public boolean charge(String transactionId, BigDecimal amount, String currency) {
		if (!delay.isZero()) {
			try {
				Thread.sleep(delay.toMillis());
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("Interrupted while charging " + transactionId, e);
			}
		}
		return amount.compareTo(declineAbove) <= 0;
	}
}
