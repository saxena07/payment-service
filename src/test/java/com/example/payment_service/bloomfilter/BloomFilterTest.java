package com.example.payment_service.bloomfilter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BloomFilterTest {

	private final BloomFilter filter = BloomFilter.optimal(10_000, 0.01);

	@Test
	@DisplayName("Add a transaction ID")
	void addTransactionId() {
		boolean changed = filter.add("TXN-1001");

		assertThat(changed).isTrue();
		assertThat(filter.mightContain("TXN-1001")).isTrue();
		assertThat(filter.approximateInsertions()).isEqualTo(1);
	}

	@Test
	@DisplayName("Search an inserted ID")
	void searchInsertedId() {
		filter.add("TXN-1001");

		assertThat(filter.mightContain("TXN-1001")).isTrue();
	}

	@Test
	@DisplayName("Search an absent ID")
	void searchAbsentId() {
		filter.add("TXN-1001");
		filter.add("TXN-1002");

		assertThat(filter.mightContain("TXN-9999")).isFalse();
	}

	@Test
	@DisplayName("Same ID inserted many times changes nothing after the first add")
	void sameIdManyTimes() {
		assertThat(filter.add("TXN-1001")).isTrue();
		double fillAfterFirstAdd = filter.fillRatio();

		for (int i = 0; i < 100; i++) {
			assertThat(filter.add("TXN-1001")).isFalse();
		}

		assertThat(filter.fillRatio()).isEqualTo(fillAfterFirstAdd);
		assertThat(filter.approximateInsertions()).isEqualTo(1);
		assertThat(filter.mightContain("TXN-1001")).isTrue();
	}

	@Test
	@DisplayName("Search null: mightContain(null) is false and add(null) is rejected")
	void nullHandling() {
		assertThat(filter.mightContain(null)).isFalse();
		assertThatThrownBy(() -> filter.add(null))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("null");
	}

	@Test
	@DisplayName("Search empty string: not found before adding, found after")
	void emptyString() {
		assertThat(filter.mightContain("")).isFalse();

		filter.add("");

		assertThat(filter.mightContain("")).isTrue();
	}

	@Test
	@DisplayName("Multiple transactions stay detectable: 100,000 IDs, zero false negatives")
	void noFalseNegatives() {
		BloomFilter large = BloomFilter.optimal(100_000, 0.01);
		for (int i = 0; i < 100_000; i++) {
			large.add("TXN-" + i);
		}

		for (int i = 0; i < 100_000; i++) {
			assertThat(large.mightContain("TXN-" + i)).as("TXN-%d", i).isTrue();
		}
	}

	@Test
	@DisplayName("False positives are possible: a tiny filter reports an ID that was never added")
	void falsePositivesArePossible() {
		BloomFilter tiny = new BloomFilter(32, 2);
		for (int i = 0; i < 20; i++) {
			tiny.add("ADDED-" + i);
		}

		String falsePositive = null;
		for (int i = 0; i < 10_000 && falsePositive == null; i++) {
			if (tiny.mightContain("NEVER-ADDED-" + i)) {
				falsePositive = "NEVER-ADDED-" + i;
			}
		}

		assertThat(falsePositive).as("an ID that was never added but is reported present").isNotNull();
	}

	@Test
	@DisplayName("Fill ratio and expected FPP grow as IDs are added")
	void observability() {
		assertThat(filter.fillRatio()).isZero();
		assertThat(filter.expectedFpp()).isZero();

		for (int i = 0; i < 10_000; i++) {
			filter.add("TXN-" + i);
		}

		// At designed capacity about half the bits are set and the FPP is close to the 1% target.
		assertThat(filter.fillRatio()).isBetween(0.45, 0.55);
		assertThat(filter.expectedFpp()).isBetween(0.005, 0.02);
		assertThat(filter.bitSize()).isEqualTo(95_851);
		assertThat(filter.hashCount()).isEqualTo(7);
	}

	@Test
	@DisplayName("optimal(1,000,000, 0.01) gives m = 9,585,059 and k = 7")
	void optimalSizing() {
		BloomFilter production = BloomFilter.optimal(1_000_000, 0.01);

		assertThat(production.bitSize()).isEqualTo(9_585_059);
		assertThat(production.hashCount()).isEqualTo(7);
	}

	@DisplayName("Constructor rejects invalid size or hash count")
	@ParameterizedTest(name = "m={0}, k={1}")
	@CsvSource({"0, 7", "-1, 7", "100, 0", "100, -1", "100, 31"})
	void constructorRejectsInvalidArguments(int bits, int hashes) {
		assertThatThrownBy(() -> new BloomFilter(bits, hashes)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("Constructor rejects a null hash strategy")
	void constructorRejectsNullStrategy() {
		assertThatThrownBy(() -> new BloomFilter(100, 3, null)).isInstanceOf(IllegalArgumentException.class);
	}

	@DisplayName("optimal() rejects invalid n or fpp")
	@ParameterizedTest(name = "n={0}, p={1}")
	@CsvSource({"0, 0.01", "-5, 0.01", "1000, 0.0", "1000, 1.0", "1000, -0.5", "1000, 1.5"})
	void optimalRejectsInvalidArguments(long n, double p) {
		assertThatThrownBy(() -> BloomFilter.optimal(n, p)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("optimal() rejects sizes that need more than Integer.MAX_VALUE bits")
	void optimalRejectsTooManyBits() {
		assertThatThrownBy(() -> BloomFilter.optimal(1_000_000_000L, 0.0001))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("maximum");
	}

	@Test
	@DisplayName("A custom hash strategy is used for both add and lookup")
	void customStrategy() {
		HashStrategy allZero = (data, k, m) -> new int[k];
		BloomFilter custom = new BloomFilter(64, 3, allZero);

		custom.add("anything");

		assertThat(custom.mightContain("something else")).isTrue();
		assertThat(custom.fillRatio()).isEqualTo(1.0 / 64);
	}
}
