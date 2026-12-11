package com.example.payment_service.bloomfilter.hash;

public final class Murmur3 {

	private static final int C1 = 0xcc9e2d51;
	private static final int C2 = 0x1b873593;

	private Murmur3() {
	}

	/**
	 * Hashes {@code data} with seed 0.
	 */
	public static int hash32(byte[] data) {
		return hash32(data, 0);
	}

	/**
	 * Hashes {@code data} with the given seed.
	 *
	 * @param data the bytes to hash, not null
	 * @param seed the seed; different seeds give unrelated hash functions
	 * @return the 32-bit hash (may be negative as a Java {@code int})
	 */
	public static int hash32(byte[] data, int seed) {
		if (data == null) {
			throw new IllegalArgumentException("data must not be null");
		}
		int length = data.length;
		int h = seed;

		// Body: process 4-byte blocks, read little-endian as in the reference implementation.
		int blockEnd = length & ~3;
		for (int i = 0; i < blockEnd; i += 4) {
			int k = (data[i] & 0xff)
					| (data[i + 1] & 0xff) << 8
					| (data[i + 2] & 0xff) << 16
					| (data[i + 3] & 0xff) << 24;
			h ^= mixK(k);
			h = Integer.rotateLeft(h, 13);
			h = h * 5 + 0xe6546b64;
		}

		// Tail: the last 1 to 3 bytes. The fall-through between cases is intentional.
		int k = 0;
		switch (length & 3) {
			case 3:
				k ^= (data[blockEnd + 2] & 0xff) << 16;
			case 2:
				k ^= (data[blockEnd + 1] & 0xff) << 8;
			case 1:
				k ^= data[blockEnd] & 0xff;
				h ^= mixK(k);
			default:
				break;
		}

		h ^= length;
		return fmix32(h);
	}

	private static int mixK(int k) {
		k *= C1;
		k = Integer.rotateLeft(k, 15);
		k *= C2;
		return k;
	}

	/** Final avalanche: makes every input bit affect every output bit. */
	private static int fmix32(int h) {
		h ^= h >>> 16;
		h *= 0x85ebca6b;
		h ^= h >>> 13;
		h *= 0xc2b2ae35;
		h ^= h >>> 16;
		return h;
	}
}
