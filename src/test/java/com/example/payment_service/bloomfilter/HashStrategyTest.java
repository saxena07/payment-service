package com.example.payment_service.bloomfilter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HashStrategyTest {

	/** The production sizing: n = 1,000,000 and p = 0.01 give m = 9,585,059 and k = 7. */
	private static final int M = 9_585_059;
	private static final int K = 7;

	private final HashStrategy strategy = new DoubleHashingStrategy();

	@Test
	@DisplayName("Returns exactly k positions, all within [0, m)")
	void returnsKPositionsInRange() {
		for (int i = 0; i < 10_000; i++) {
			int[] positions = strategy.indexes("TXN-" + i, K, M);

			assertThat(positions).hasSize(K);
			assertThat(Arrays.stream(positions).boxed().toList()).allSatisfy(p -> assertThat(p).isBetween(0, M - 1));
		}
	}

	@Test
	@DisplayName("Same input always gives the same positions")
	void isDeterministic() {
		assertThat(strategy.indexes("TXN-1001", K, M)).isEqualTo(strategy.indexes("TXN-1001", K, M));
	}

	@Test
	@DisplayName("String input is hashed as UTF-8 bytes")
	void stringsUseUtf8() {
		String nonAscii = "TXN-€-ü-日本";

		assertThat(strategy.indexes(nonAscii, K, M))
				.isEqualTo(strategy.indexes(nonAscii.getBytes(StandardCharsets.UTF_8), K, M));
	}

	@Test
	@DisplayName("Empty string is a valid input")
	void emptyStringIsValid() {
		assertThat(strategy.indexes("", K, M)).hasSize(K);
	}

	@DisplayName("No negative index, even for extreme hash values")
	@ParameterizedTest(name = "h1={0}, h2={1}")
	@CsvSource({
			"-2147483648, -2147483648",  // Integer.MIN_VALUE: Math.abs(...) % m would be negative
			"-2147483648, 2147483647",
			"2147483647, 2147483647",
			"-1, -1",
			"-9223372036854775808, -9223372036854775808",  // Long.MIN_VALUE
			"9223372036854775807, 9223372036854775807"     // Long.MAX_VALUE: no overflow either
	})
	void noNegativeIndex(long h1, long h2) {
		int[] positions = DoubleHashingStrategy.indexesFrom(h1, h2, K, M);

		assertThat(Arrays.stream(positions).boxed().toList()).allSatisfy(p -> assertThat(p).isBetween(0, M - 1));
	}

	@DisplayName("Step guard: h2 of 0 or a multiple of m still gives k different positions")
	@ParameterizedTest(name = "h2={0}")
	@CsvSource({"0", "9585059", "-9585059", "28755177"})  // 0, m, -m, 3m
	void stepGuard(long h2) {
		int[] positions = DoubleHashingStrategy.indexesFrom(23, h2, K, M);

		assertThat(Arrays.stream(positions).distinct().count()).isEqualTo(K);
	}

	@Test
	@DisplayName("Worked example from the plan: h1=23, h2=17, m=100")
	void workedExample() {
		assertThat(DoubleHashingStrategy.indexesFrom(23, 17, 7, 100))
				.containsExactly(23, 40, 57, 74, 91, 8, 25);
	}

	@Test
	@DisplayName("Positions are spread evenly across the bit array (chi-square)")
	void evenSpread() {
		int buckets = 1_000;
		int ids = 100_000;
		long[] counts = new long[buckets];
		for (int i = 0; i < ids; i++) {
			for (int p : strategy.indexes("TXN-" + i, K, buckets)) {
				counts[p]++;
			}
		}

		double expected = (double) ids * K / buckets;
		double chiSquare = Arrays.stream(counts)
				.mapToDouble(c -> (c - expected) * (c - expected) / expected)
				.sum();

		// 999 degrees of freedom: the 0.1% critical value is about 1143. Inputs are fixed, so the
		// result is the same on every run.
		assertThat(chiSquare).isLessThan(1143.0);
	}

	@Test
	@DisplayName("Rejects null input, k < 1 and m < 1")
	void rejectsInvalidArguments() {
		assertThatThrownBy(() -> strategy.indexes((String) null, K, M)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> strategy.indexes((byte[]) null, K, M)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> strategy.indexes("TXN-1", 0, M)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> strategy.indexes("TXN-1", K, 0)).isInstanceOf(IllegalArgumentException.class);
	}
}
