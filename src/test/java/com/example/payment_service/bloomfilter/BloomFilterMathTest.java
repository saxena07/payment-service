package com.example.payment_service.bloomfilter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BloomFilterMathTest {

	@Test
	@DisplayName("n = 1,000,000 and p = 0.01 give 9,585,059 bits, k = 7 and 1,198,133 bytes")
	void assignmentNumbers() {
		long bits = BloomFilterMath.optimalBits(1_000_000, 0.01);
		int hashes = BloomFilterMath.optimalHashes(1_000_000, bits);

		assertThat(bits).isEqualTo(9_585_059);
		assertThat(hashes).isEqualTo(7);
		assertThat((bits + 7) / 8).as("bytes").isEqualTo(1_198_133);
	}

	@Test
	@DisplayName("Predicted FP rate is about 1% at capacity and about 15.7% at twice capacity")
	void falsePositiveRate() {
		assertThat(BloomFilterMath.falsePositiveRate(9_585_059, 1_000_000, 7)).isCloseTo(0.01, within(0.0005));
		assertThat(BloomFilterMath.falsePositiveRate(9_585_059, 2_000_000, 7)).isCloseTo(0.157, within(0.001));
		assertThat(BloomFilterMath.falsePositiveRate(9_585_059, 0, 7)).isZero();
	}

	@Test
	@DisplayName("k is at least 1 even when m / n is tiny")
	void atLeastOneHash() {
		assertThat(BloomFilterMath.optimalHashes(1_000_000, 10)).isEqualTo(1);
	}

	@Test
	@DisplayName("Invalid arguments are rejected")
	void rejectsInvalidArguments() {
		assertThatThrownBy(() -> BloomFilterMath.optimalBits(0, 0.01)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> BloomFilterMath.optimalBits(100, 0)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> BloomFilterMath.optimalBits(100, 1)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> BloomFilterMath.optimalBits(100, Double.NaN)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> BloomFilterMath.optimalHashes(0, 100)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> BloomFilterMath.optimalHashes(100, 0)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> BloomFilterMath.falsePositiveRate(0, 10, 7)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> BloomFilterMath.falsePositiveRate(100, -1, 7)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> BloomFilterMath.falsePositiveRate(100, 10, 0)).isInstanceOf(IllegalArgumentException.class);
	}
}
