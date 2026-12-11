package com.example.payment_service.bloomfilter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// Fixed inputs, so the measured rates are the same on every run. Each row of the README's
// over-capacity table is printed as "OVER-CAPACITY | ..." in the test output.
@Tag("slow")
class BloomFilterAccuracyTest {

	private static final int N = 1_000_000;
	private static final int PROBES = 1_000_000;

	@Test
	@DisplayName("Measured FP rate at capacity is within 1.5x of the 1% target")
	void falsePositiveRateAtCapacity() {
		BloomFilter filter = BloomFilter.optimal(N, 0.01);
		addIds(filter, (long) N);

		double measured = measureFalsePositiveRate(filter);

		assertThat(measured).isBetween(0.01 / 1.5, 0.01 * 1.5);
	}

	@DisplayName("Over capacity: measured FP rate matches the formula, with no false negatives")
	@ParameterizedTest(name = "{0} x n")
	@ValueSource(doubles = {0.5, 1.0, 1.5, 2.0, 3.0, 5.0})
	void overCapacity(double multipleOfCapacity) {
		BloomFilter filter = BloomFilter.optimal(N, 0.01);
		long inserted = (long) (multipleOfCapacity * N);
		addIds(filter, inserted);

		double measured = measureFalsePositiveRate(filter);
		double predicted = BloomFilterMath.falsePositiveRate(filter.bitSize(), inserted, filter.hashCount());
		System.out.printf("OVER-CAPACITY | %.1f x n | %,d | predicted %.2f%% | measured %.2f%% | fill %.3f%n",
				multipleOfCapacity, inserted, 100 * predicted, 100 * measured, filter.fillRatio());

		assertThat(measured).isCloseTo(predicted, within(Math.max(0.1 * predicted, 0.0002)));
		for (long i = 0; i < inserted; i += 997) {
			assertThat(filter.mightContain("ID-" + i)).isTrue();
		}
	}

	@Test
	@DisplayName("At twice capacity the FP rate is about 15.7%")
	void twiceCapacity() {
		BloomFilter filter = BloomFilter.optimal(N, 0.01);
		addIds(filter, 2L * N);

		assertThat(measureFalsePositiveRate(filter)).isCloseTo(0.157, within(0.01));
	}

	private static void addIds(BloomFilter filter, long count) {
		for (long i = 0; i < count; i++) {
			filter.add("ID-" + i);
		}
	}

	private static double measureFalsePositiveRate(BloomFilter filter) {
		int falsePositives = 0;
		for (int i = 0; i < PROBES; i++) {
			if (filter.mightContain("PROBE-" + i)) {
				falsePositives++;
			}
		}
		return (double) falsePositives / PROBES;
	}
}
