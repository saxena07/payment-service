package com.example.payment_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.example.payment_service.entity.Payment;
import com.example.payment_service.entity.PaymentStatus;
import com.example.payment_service.exception.PaymentConflictException;
import com.example.payment_service.repository.PaymentRepository;

// Not @Transactional: every thread must commit for real so the unique constraint is what decides.
@SpringBootTest(properties = {
		"spring.datasource.url=jdbc:h2:mem:concurrency;DB_CLOSE_DELAY=-1",
		"payment.gateway.delay=20ms"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PaymentConcurrencyTest {

	private static final int THREADS = 100;
	private static final BigDecimal AMOUNT = new BigDecimal("250.00");

	@Autowired
	private PaymentService service;

	@Autowired
	private PaymentRepository repository;

	@MockitoSpyBean
	private PaymentGateway gateway;

	private ExecutorService pool;

	@BeforeAll
	void startPool() {
		pool = Executors.newFixedThreadPool(THREADS);
	}

	@AfterAll
	void stopPool() {
		pool.shutdownNow();
	}

	@RepeatedTest(20)
	@DisplayName("Concurrent requests stay unique: 100 threads, same ID, exactly one payment and one charge")
	void sameIdConcurrently(RepetitionInfo repetition) throws Exception {
		String transactionId = "RACE-" + repetition.getCurrentRepetition();

		Map<String, Integer> outcomes = runAtOnce(() -> {
			try {
				PaymentResult result = service.processPayment(transactionId, AMOUNT, "INR");
				return (result.replayed() ? "replayed " : "created ") + result.payment().getStatus();
			} catch (PaymentConflictException e) {
				return "409 " + e.getReason();
			}
		});

		assertThat(outcomes.get("created SUCCESS")).as("outcomes %s", outcomes).isEqualTo(1);
		assertThat(outcomes.keySet()).as("outcomes %s", outcomes)
				.allMatch(o -> o.equals("created SUCCESS") || o.equals("replayed SUCCESS") || o.equals("409 IN_PROGRESS"));
		assertThat(rowsWith(transactionId)).isEqualTo(1);
		verify(gateway, times(1)).charge(eq(transactionId), any(), any());
	}

	@Test
	@DisplayName("100 threads with 100 different IDs: every payment succeeds")
	void differentIdsConcurrently() throws Exception {
		int[] counter = {0};
		Map<String, Integer> outcomes = runAtOnce(() -> {
			String transactionId;
			synchronized (counter) {
				transactionId = "DISTINCT-" + counter[0]++;
			}
			PaymentResult result = service.processPayment(transactionId, AMOUNT, "INR");
			return (result.replayed() ? "replayed " : "created ") + result.payment().getStatus();
		});

		assertThat(outcomes).containsExactly(Map.entry("created SUCCESS", THREADS));
		assertThat(repository.findAll().stream().filter(p -> p.getTransactionId().startsWith("DISTINCT-")))
				.hasSize(THREADS)
				.allMatch(p -> p.getStatus() == PaymentStatus.SUCCESS);
	}

	/** Releases all tasks at the same instant through a start latch and counts their outcomes. */
	private Map<String, Integer> runAtOnce(Callable<String> task) throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		List<Future<String>> futures = new ArrayList<>();
		for (int i = 0; i < THREADS; i++) {
			futures.add(pool.submit(() -> {
				start.await();
				return task.call();
			}));
		}
		start.countDown();

		Map<String, Integer> outcomes = new TreeMap<>();
		for (Future<String> future : futures) {
			outcomes.merge(future.get(30, TimeUnit.SECONDS), 1, Integer::sum);
		}
		return outcomes;
	}

	private long rowsWith(String transactionId) {
		return repository.findAll().stream().map(Payment::getTransactionId).filter(transactionId::equals).count();
	}
}
