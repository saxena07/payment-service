package com.example.payment_service.entity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "payments", uniqueConstraints = @UniqueConstraint(
		name = Payment.UNIQUE_TRANSACTION_ID, columnNames = "transaction_id"))
public class Payment {

	/**
	 * Name of the unique constraint on transaction_id: the final guard against duplicate payments.
	 * The service matches on this name to tell a duplicate apart from other constraint violations.
	 */
	public static final String UNIQUE_TRANSACTION_ID = "uk_payments_transaction_id";

	public static final int TRANSACTION_ID_MAX_LENGTH = 64;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "transaction_id", nullable = false, updatable = false, length = TRANSACTION_ID_MAX_LENGTH)
	private String transactionId;

	@Column(nullable = false, updatable = false, precision = 19, scale = 2)
	private BigDecimal amount;

	@Column(nullable = false, updatable = false, length = 3)
	private String currency;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 16)
	private PaymentStatus status;

	@Column(name = "request_hash", nullable = false, updatable = false, length = 64)
	private String requestHash;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@Version
	private long version;

	private Payment(String transactionId, BigDecimal amount, String currency) {
		this.transactionId = transactionId;
		this.amount = normalizeAmount(amount);
		this.currency = normalizeCurrency(currency);
		this.status = PaymentStatus.PENDING;
		this.requestHash = requestHashOf(amount, currency);
		this.createdAt = Instant.now();
		this.updatedAt = this.createdAt;
	}

	/**
	 * Creates a new payment in PENDING status, the state used to claim a transaction ID
	 * before the gateway is called.
	 *
	 * @param amount must have at most 2 decimal places
	 */
	public static Payment pending(String transactionId, BigDecimal amount, String currency) {
		if (transactionId == null || transactionId.isBlank()) {
			throw new IllegalArgumentException("transactionId must not be blank");
		}
		if (amount == null || currency == null) {
			throw new IllegalArgumentException("amount and currency must not be null");
		}
		return new Payment(transactionId, amount, currency);
	}

	/**
	 * SHA-256 (hex) of the request body, used to tell a replay (same ID, same body) from a conflicting
	 * reuse of the same ID (same ID, different body).
	 */
	public static String requestHashOf(BigDecimal amount, String currency) {
		String canonical = normalizeAmount(amount).toPlainString() + "|" + normalizeCurrency(currency);
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 is required on every Java platform", e);
		}
	}

	/** Whether a new request with this body is a replay of this payment. */
	public boolean matchesRequest(BigDecimal amount, String currency) {
		return requestHash.equals(requestHashOf(amount, currency));
	}

	public void markSuccess() {
		transitionTo(PaymentStatus.SUCCESS);
	}

	public void markFailed() {
		transitionTo(PaymentStatus.FAILED);
	}

	private void transitionTo(PaymentStatus next) {
		if (status != PaymentStatus.PENDING) {
			throw new IllegalStateException("Payment " + transactionId + " is already " + status);
		}
		this.status = next;
		this.updatedAt = Instant.now();
	}

	/** Scale 2; throws if the amount has more than 2 decimal places instead of silently rounding. */
	private static BigDecimal normalizeAmount(BigDecimal amount) {
		return amount.setScale(2, RoundingMode.UNNECESSARY);
	}

	private static String normalizeCurrency(String currency) {
		return currency.trim().toUpperCase(Locale.ROOT);
	}
}
