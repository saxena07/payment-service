package com.example.payment_service.service;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.payment_service.bloomfilter.BloomFilter;
import com.example.payment_service.entity.Payment;
import com.example.payment_service.entity.PaymentStatus;
import com.example.payment_service.exception.PaymentConflictException;
import com.example.payment_service.repository.PaymentRepository;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class PaymentService {

	// Deliberately not @Transactional: no DB connection may be held during the gateway call.
	private final PaymentRepository repository;
	private final PaymentGateway gateway;
	private final BloomFilter bloomFilter;
	private final BloomFilterMetrics metrics;
	private final TransactionTemplate transaction;

	public PaymentService(PaymentRepository repository, PaymentGateway gateway, BloomFilter bloomFilter,
			BloomFilterMetrics metrics, PlatformTransactionManager transactionManager) {
		this.repository = repository;
		this.gateway = gateway;
		this.bloomFilter = bloomFilter;
		this.metrics = metrics;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	/**
	 * @return the new payment ({@code replayed = false}) or, for a repeat of an earlier request with the
	 *         same ID and body, the stored payment ({@code replayed = true})
	 * @throws PaymentConflictException if the ID was used with a different body, or is still in progress
	 */
	public PaymentResult processPayment(String transactionId, BigDecimal amount, String currency) {
		if (bloomFilter.mightContain(transactionId)) {
			metrics.lookupPerformed();
			Optional<Payment> existing = repository.findByTransactionId(transactionId);
			if (existing.isPresent()) {
				return replay(existing.get(), amount, currency);
			}
			metrics.falsePositive();
		} else {
			metrics.lookupSkipped();
		}
		return processNew(transactionId, amount, currency);
	}

	public Optional<Payment> findPayment(String transactionId) {
		return repository.findByTransactionId(transactionId);
	}

	private PaymentResult processNew(String transactionId, BigDecimal amount, String currency) {
		Payment pending;
		try {
			pending = claim(transactionId, amount, currency);
		} catch (DataIntegrityViolationException e) {
			if (!isDuplicateTransactionId(e)) {
				throw e;
			}
			// Another request inserted this ID first (a race, or the filter was not warmed up yet).
			bloomFilter.add(transactionId);
			Payment winner = repository.findByTransactionId(transactionId).orElseThrow(() -> e);
			return replay(winner, amount, currency);
		}

		boolean approved = charge(pending);
		return new PaymentResult(complete(pending.getId(), approved), false);
	}

	private Payment claim(String transactionId, BigDecimal amount, String currency) {
		return transaction.execute(status -> {
			Payment saved = repository.saveAndFlush(Payment.pending(transactionId, amount, currency));
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					bloomFilter.add(transactionId);
				}
			});
			return saved;
		});
	}

	private boolean charge(Payment payment) {
		try {
			return gateway.charge(payment.getTransactionId(), payment.getAmount(), payment.getCurrency());
		} catch (RuntimeException e) {
			log.warn("Gateway call failed for {}; marking the payment FAILED", payment.getTransactionId(), e);
			return false;
		}
	}

	private Payment complete(Long paymentId, boolean approved) {
		return transaction.execute(status -> {
			Payment payment = repository.findById(paymentId).orElseThrow();
			if (approved) {
				payment.markSuccess();
			} else {
				payment.markFailed();
			}
			return repository.saveAndFlush(payment);
		});
	}

	private PaymentResult replay(Payment existing, BigDecimal amount, String currency) {
		metrics.duplicateBlocked();
		if (!existing.matchesRequest(amount, currency)) {
			throw PaymentConflictException.differentRequest(existing.getTransactionId());
		}
		if (existing.getStatus() == PaymentStatus.PENDING) {
			throw PaymentConflictException.inProgress(existing.getTransactionId());
		}
		return new PaymentResult(existing, true);
	}

	/** True only for a violation of the transaction_id unique constraint, not other integrity errors. */
	private static boolean isDuplicateTransactionId(DataIntegrityViolationException e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			String message = t.getMessage();
			if (message != null && message.toLowerCase(Locale.ROOT).contains(Payment.UNIQUE_TRANSACTION_ID)) {
				return true;
			}
		}
		return false;
	}
}
