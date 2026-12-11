package com.example.payment_service.bloomfilter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BloomFilterConcurrencyTest {

	private static final int THREADS = 16;
	private static final int IDS_PER_THREAD = 100_000;

	@Test
	@DisplayName("16 threads adding 100,000 IDs each at once: zero false negatives (no lost updates)")
	void concurrentAddsLoseNothing() throws Exception {
		BloomFilter filter = BloomFilter.optimal((long) THREADS * IDS_PER_THREAD, 0.01);
		ExecutorService pool = Executors.newFixedThreadPool(THREADS);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<?>> futures = new ArrayList<>();

		try {
			for (int t = 0; t < THREADS; t++) {
				int thread = t;
				futures.add(pool.submit(() -> {
					start.await();
					for (int i = 0; i < IDS_PER_THREAD; i++) {
						filter.add("T" + thread + "-" + i);
					}
					return null;
				}));
			}
			start.countDown();
			for (Future<?> future : futures) {
				future.get(60, TimeUnit.SECONDS);
			}
		} finally {
			pool.shutdownNow();
		}

		long missing = 0;
		for (int t = 0; t < THREADS; t++) {
			for (int i = 0; i < IDS_PER_THREAD; i++) {
				if (!filter.mightContain("T" + t + "-" + i)) {
					missing++;
				}
			}
		}
		assertThat(missing).as("IDs lost to a race").isZero();
	}

	@Test
	@DisplayName("Concurrent adds of the same IDs set each bit once (set-bit counter stays exact)")
	void setBitCounterIsExactUnderContention() throws Exception {
		BloomFilter concurrent = new BloomFilter(10_000, 5);
		BloomFilter sequential = new BloomFilter(10_000, 5);
		for (int i = 0; i < 2_000; i++) {
			sequential.add("SAME-" + i);
		}

		ExecutorService pool = Executors.newFixedThreadPool(THREADS);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<?>> futures = new ArrayList<>();
		try {
			for (int t = 0; t < THREADS; t++) {
				futures.add(pool.submit(() -> {
					start.await();
					for (int i = 0; i < 2_000; i++) {
						concurrent.add("SAME-" + i);
					}
					return null;
				}));
			}
			start.countDown();
			for (Future<?> future : futures) {
				future.get(60, TimeUnit.SECONDS);
			}
		} finally {
			pool.shutdownNow();
		}

		assertThat(concurrent.fillRatio()).isEqualTo(sequential.fillRatio());
	}
}
