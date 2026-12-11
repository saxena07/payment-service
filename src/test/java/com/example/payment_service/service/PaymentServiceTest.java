package com.example.payment_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import com.example.payment_service.bloomfilter.BloomFilter;
import com.example.payment_service.entity.Payment;
import com.example.payment_service.entity.PaymentStatus;
import com.example.payment_service.exception.PaymentConflictException;
import com.example.payment_service.repository.PaymentRepository;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

	private static final BigDecimal AMOUNT = new BigDecimal("1500.00");
	private static final String CURRENCY = "INR";

	@Mock
	private PaymentRepository repository;

	@Mock
	private PaymentGateway gateway;

	private BloomFilter bloomFilter;
	private BloomFilterMetrics metrics;
	private PaymentService service;

	@BeforeEach
	void setUp() {
		bloomFilter = BloomFilter.optimal(10_000, 0.01);
		metrics = new BloomFilterMetrics();
		service = new PaymentService(repository, gateway, bloomFilter, metrics, new NoOpTransactionManager());
	}

	@Test
	@DisplayName("New ID: the filter skips the DB lookup, the gateway is charged once, the ID enters the filter")
	void newPaymentSkipsLookup() {
		stubSuccessfulInsert();
		when(gateway.charge("TXN-1", AMOUNT, CURRENCY)).thenReturn(true);

		PaymentResult result = service.processPayment("TXN-1", AMOUNT, CURRENCY);

		assertThat(result.replayed()).isFalse();
		assertThat(result.payment().getStatus()).isEqualTo(PaymentStatus.SUCCESS);
		verify(repository, never()).findByTransactionId(anyString());
		verify(gateway, times(1)).charge("TXN-1", AMOUNT, CURRENCY);
		assertThat(bloomFilter.mightContain("TXN-1")).isTrue();
		assertThat(metrics.lookupsSkipped()).isEqualTo(1);
		assertThat(metrics.lookupsPerformed()).isZero();
	}

	@Test
	@DisplayName("Duplicate payment rejected: the same request again returns the original result, no new charge")
	void duplicateIsReplayed() {
		Payment existing = completed("TXN-1", AMOUNT, PaymentStatus.SUCCESS);
		bloomFilter.add("TXN-1");
		when(repository.findByTransactionId("TXN-1")).thenReturn(Optional.of(existing));

		PaymentResult result = service.processPayment("TXN-1", new BigDecimal("1500"), "INR");

		assertThat(result.replayed()).isTrue();
		assertThat(result.payment()).isSameAs(existing);
		verify(repository, never()).saveAndFlush(any());
		verify(gateway, never()).charge(any(), any(), any());
		assertThat(metrics.lookupsPerformed()).isEqualTo(1);
		assertThat(metrics.duplicatesBlocked()).isEqualTo(1);
	}

	@Test
	@DisplayName("Same ID with a different amount is a 409 conflict")
	void differentBodyIsConflict() {
		bloomFilter.add("TXN-1");
		when(repository.findByTransactionId("TXN-1"))
				.thenReturn(Optional.of(completed("TXN-1", AMOUNT, PaymentStatus.SUCCESS)));

		assertThatThrownBy(() -> service.processPayment("TXN-1", new BigDecimal("99.99"), CURRENCY))
				.isInstanceOf(PaymentConflictException.class)
				.extracting("reason").isEqualTo(PaymentConflictException.Reason.DIFFERENT_REQUEST);
		verify(gateway, never()).charge(any(), any(), any());
	}

	@Test
	@DisplayName("Same ID while the first request is still PENDING is a 409 in progress")
	void pendingIsInProgress() {
		bloomFilter.add("TXN-1");
		when(repository.findByTransactionId("TXN-1"))
				.thenReturn(Optional.of(Payment.pending("TXN-1", AMOUNT, CURRENCY)));

		assertThatThrownBy(() -> service.processPayment("TXN-1", AMOUNT, CURRENCY))
				.isInstanceOf(PaymentConflictException.class)
				.extracting("reason").isEqualTo(PaymentConflictException.Reason.IN_PROGRESS);
	}

	@Test
	@DisplayName("False positive: filter says maybe, DB has no row, the payment is processed as new")
	void falsePositiveIsProcessedAsNew() {
		bloomFilter.add("TXN-GHOST");
		when(repository.findByTransactionId("TXN-GHOST")).thenReturn(Optional.empty());
		stubSuccessfulInsert();
		when(gateway.charge(any(), any(), any())).thenReturn(true);

		PaymentResult result = service.processPayment("TXN-GHOST", AMOUNT, CURRENCY);

		assertThat(result.replayed()).isFalse();
		assertThat(result.payment().getStatus()).isEqualTo(PaymentStatus.SUCCESS);
		assertThat(metrics.falsePositives()).isEqualTo(1);
	}

	@Test
	@DisplayName("Race loser: the unique constraint rejects the insert, the winner's result is replayed")
	void duplicateKeyFallsBackToReplay() {
		Payment winner = completed("TXN-1", AMOUNT, PaymentStatus.SUCCESS);
		when(repository.saveAndFlush(any())).thenThrow(duplicateKey());
		when(repository.findByTransactionId("TXN-1")).thenReturn(Optional.of(winner));

		PaymentResult result = service.processPayment("TXN-1", AMOUNT, CURRENCY);

		assertThat(result.replayed()).isTrue();
		assertThat(result.payment()).isSameAs(winner);
		verify(gateway, never()).charge(any(), any(), any());
		assertThat(bloomFilter.mightContain("TXN-1")).as("filter catches up with the existing row").isTrue();
	}

	@Test
	@DisplayName("A failed insert that is not a duplicate is rethrown and never adds the ID to the filter")
	void otherIntegrityErrorIsRethrown() {
		when(repository.saveAndFlush(any()))
				.thenThrow(new DataIntegrityViolationException("NULL not allowed for column \"CURRENCY\""));

		assertThatThrownBy(() -> service.processPayment("TXN-1", AMOUNT, CURRENCY))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThat(bloomFilter.mightContain("TXN-1")).isFalse();
		verify(gateway, never()).charge(any(), any(), any());
	}

	@Test
	@DisplayName("Gateway decline: the payment is FAILED, and the ID is still in the filter because its row exists")
	void gatewayDeclineMarksFailed() {
		stubSuccessfulInsert();
		when(gateway.charge(any(), any(), any())).thenReturn(false);

		PaymentResult result = service.processPayment("TXN-1", AMOUNT, CURRENCY);

		assertThat(result.payment().getStatus()).isEqualTo(PaymentStatus.FAILED);
		assertThat(bloomFilter.mightContain("TXN-1")).isTrue();
	}

	@Test
	@DisplayName("Gateway exception: the payment is FAILED instead of left PENDING")
	void gatewayExceptionMarksFailed() {
		stubSuccessfulInsert();
		when(gateway.charge(any(), any(), any())).thenThrow(new IllegalStateException("timeout"));

		PaymentResult result = service.processPayment("TXN-1", AMOUNT, CURRENCY);

		assertThat(result.payment().getStatus()).isEqualTo(PaymentStatus.FAILED);
	}

	@Test
	@DisplayName("Retrying a FAILED ID replays the FAILED result; the gateway is not charged again")
	void failedPaymentIsFinal() {
		bloomFilter.add("TXN-1");
		when(repository.findByTransactionId("TXN-1"))
				.thenReturn(Optional.of(completed("TXN-1", AMOUNT, PaymentStatus.FAILED)));

		PaymentResult result = service.processPayment("TXN-1", AMOUNT, CURRENCY);

		assertThat(result.replayed()).isTrue();
		assertThat(result.payment().getStatus()).isEqualTo(PaymentStatus.FAILED);
		verify(gateway, never()).charge(any(), any(), any());
	}

	/** saveAndFlush returns its argument, and findById returns that same (unsaved, id = null) payment. */
	private void stubSuccessfulInsert() {
		Payment[] saved = new Payment[1];
		when(repository.saveAndFlush(any())).thenAnswer(invocation -> {
			saved[0] = invocation.getArgument(0);
			return saved[0];
		});
		when(repository.findById(any())).thenAnswer(invocation -> Optional.ofNullable(saved[0]));
	}

	private static Payment completed(String transactionId, BigDecimal amount, PaymentStatus status) {
		Payment payment = Payment.pending(transactionId, amount, CURRENCY);
		if (status == PaymentStatus.SUCCESS) {
			payment.markSuccess();
		} else {
			payment.markFailed();
		}
		return payment;
	}

	private static DataIntegrityViolationException duplicateKey() {
		return new DataIntegrityViolationException("Unique index or primary key violation: \"PUBLIC."
				+ Payment.UNIQUE_TRANSACTION_ID.toUpperCase() + " ON PUBLIC.PAYMENTS(TRANSACTION_ID)\"");
	}

	/**
	 * Runs TransactionTemplate callbacks without a database but with real transaction synchronization,
	 * so afterCommit hooks fire exactly as in production.
	 */
	private static final class NoOpTransactionManager extends AbstractPlatformTransactionManager {

		@Override
		protected Object doGetTransaction() {
			return new Object();
		}

		@Override
		protected void doBegin(Object transaction, TransactionDefinition definition) {
		}

		@Override
		protected void doCommit(DefaultTransactionStatus status) {
		}

		@Override
		protected void doRollback(DefaultTransactionStatus status) {
		}
	}
}
