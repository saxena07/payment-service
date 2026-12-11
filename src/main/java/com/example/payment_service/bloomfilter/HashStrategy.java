package com.example.payment_service.bloomfilter;

import java.nio.charset.StandardCharsets;

/**
 * Turns a value into the k bit positions a Bloom filter sets (on add) or checks (on lookup).
 * <p>
 * Implementations must be deterministic (same input, same positions) and stateless, so one instance
 * can be shared by all threads.
 */
public interface HashStrategy {

	/**
	 * Computes the bit positions for {@code data}.
	 *
	 * @param data the value's bytes, not null
	 * @param k    the number of positions to return, at least 1
	 * @param m    the size of the bit array, at least 1
	 * @return exactly {@code k} positions, each in {@code [0, m)}
	 */
	int[] indexes(byte[] data, int k, int m);

	/**
	 * Computes the bit positions for a string, encoded as UTF-8 so the result is the same on every
	 * machine regardless of the platform's default charset.
	 *
	 * @param value the value, not null
	 */
	default int[] indexes(String value, int k, int m) {
		if (value == null) {
			throw new IllegalArgumentException("value must not be null");
		}
		return indexes(value.getBytes(StandardCharsets.UTF_8), k, m);
	}
}
