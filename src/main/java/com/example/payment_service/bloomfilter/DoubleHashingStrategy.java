package com.example.payment_service.bloomfilter;

import com.example.payment_service.bloomfilter.hash.Fnv1a;
import com.example.payment_service.bloomfilter.hash.Murmur3;

public final class DoubleHashingStrategy implements HashStrategy {

	@Override
	public int[] indexes(byte[] data, int k, int m) {
		if (data == null) {
			throw new IllegalArgumentException("data must not be null");
		}
		int h1 = Murmur3.hash32(data);
		int h2 = Fnv1a.hash32(data);
		return indexesFrom(h1, h2, k, m);
	}

	/**
	 * Builds k positions from two hash values.
	 * Step guard: the step is h2 reduced into {@code [0, m)}. If that is 0 (h2 is 0 or an exact multiple
	 * of m), every position would be the same bit, so a step of 1 is used instead.
	 */
	static int[] indexesFrom(long h1, long h2, int k, int m) {
		if (k < 1) {
			throw new IllegalArgumentException("k must be at least 1, was " + k);
		}
		if (m < 1) {
			throw new IllegalArgumentException("m must be at least 1, was " + m);
		}
		// Both reduced into [0, m) first, so start + i * step stays far below Long.MAX_VALUE.
		long start = Math.floorMod(h1, (long) m);
		long step = Math.floorMod(h2, (long) m);
		if (step == 0) {
			step = 1;
		}
		int[] result = new int[k];
		for (int i = 0; i < k; i++) {
			result[i] = (int) Math.floorMod(start + i * step, (long) m);
		}
		return result;
	}
}
