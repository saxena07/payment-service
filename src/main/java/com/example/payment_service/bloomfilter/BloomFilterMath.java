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

	private static void requirePositive(long expectedInsertions) {
		if (expectedInsertions < 1) {
			throw new IllegalArgumentException("expectedInsertions must be at least 1, was " + expectedInsertions);
		}
	}
}
