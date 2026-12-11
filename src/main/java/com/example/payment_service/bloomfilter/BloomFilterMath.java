package com.example.payment_service.bloomfilter;

public final class BloomFilterMath {

	private static final double LN2 = Math.log(2);

	private BloomFilterMath() {
	}

	/**
	 * Optimal number of bits for n expected insertions at false-positive rate p:
	 * m = ceil(-n &times; ln(p) / (ln 2)<sup>2</sup>).
	 * For n = 1,000,000 and p = 0.01 this is 9,585,059 bits.
	 *
	 * @param expectedInsertions n
	 * @param fpp                p, strictly between 0 and 1
	 */
	public static long optimalBits(long expectedInsertions, double fpp) {
		requirePositive(expectedInsertions);
		if (!(fpp > 0.0 && fpp < 1.0)) {
			throw new IllegalArgumentException("fpp must be strictly between 0 and 1, was " + fpp);
		}
		return (long) Math.ceil(-expectedInsertions * Math.log(fpp) / (LN2 * LN2));
	}

	/**
	 * Optimal number of hash functions for m bits and n expected insertions:
	 * k = round((m / n) &times; ln 2), at least 1.
	 * For m = 9,585,059 and n = 1,000,000 this is 7.
	 *
	 * @param expectedInsertions n
	 * @param bits               m
	 */
	public static int optimalHashes(long expectedInsertions, long bits) {
		requirePositive(expectedInsertions);
		if (bits < 1) {
			throw new IllegalArgumentException("bits must be at least 1, was " + bits);
		}
		return Math.max(1, (int) Math.round((double) bits / expectedInsertions * LN2));
	}

	/**
	 * Expected false-positive rate after n insertions into m bits with k hash functions:
	 * p = (1 - e<sup>-k &times; n / m</sup>)<sup>k</sup>.
	 * For m = 9,585,059, k = 7: about 1% at n = 1,000,000 and about 15.7% at n = 2,000,000.
	 *
	 * @param bits       m, at least 1
	 * @param insertions n, 0 or more (0 gives 0.0)
	 * @param hashes     k, at least 1
	 */
	public static double falsePositiveRate(long bits, long insertions, int hashes) {
		if (bits < 1) {
			throw new IllegalArgumentException("bits must be at least 1, was " + bits);
		}
		if (insertions < 0) {
			throw new IllegalArgumentException("insertions must not be negative, was " + insertions);
		}
		if (hashes < 1) {
			throw new IllegalArgumentException("hashes must be at least 1, was " + hashes);
		}
		double fillRatio = 1 - Math.exp(-(double) hashes * insertions / bits);
		return Math.pow(fillRatio, hashes);
	}

	private static void requirePositive(long expectedInsertions) {
		if (expectedInsertions < 1) {
			throw new IllegalArgumentException("expectedInsertions must be at least 1, was " + expectedInsertions);
		}
	}
}
