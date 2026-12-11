package com.example.payment_service.dto;

public record BloomCheckResponse(String transactionId, boolean mightContain, Meaning meaning) {

	public enum Meaning {
		DEFINITELY_ABSENT,
		POSSIBLY_PRESENT
	}

	public static BloomCheckResponse of(String transactionId, boolean mightContain) {
		return new BloomCheckResponse(transactionId, mightContain,
				mightContain ? Meaning.POSSIBLY_PRESENT : Meaning.DEFINITELY_ABSENT);
	}
}
