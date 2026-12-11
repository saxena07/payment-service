package com.example.payment_service.bloomfilter.hash;

public final class Fnv1a {

	private static final int OFFSET_BASIS = 0x811c9dc5;
	private static final int PRIME = 0x01000193;

	private Fnv1a() {
	}

	/**
	 * Hashes {@code data}.
	 *
	 * @param data the bytes to hash, not null
	 * @return the 32-bit hash (may be negative as a Java {@code int})
	 */
	public static int hash32(byte[] data) {
		if (data == null) {
			throw new IllegalArgumentException("data must not be null");
		}
		int h = OFFSET_BASIS;
		for (byte b : data) {
			h ^= b & 0xff;
			h *= PRIME;
		}
		return h;
	}
}
