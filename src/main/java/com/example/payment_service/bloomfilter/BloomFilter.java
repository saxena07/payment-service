package com.example.payment_service.bloomfilter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.atomic.LongAdder;

public final class BloomFilter {

	/** Upper limit for k. Beyond this, extra hash functions only slow the filter down. */
	public static final int MAX_HASH_FUNCTIONS = 30;

	/** Atomic access to single elements of a {@code long[]}. */
	private static final VarHandle WORDS = MethodHandles.arrayElementVarHandle(long[].class);

	private final long[] words;
	private final int bitSize;
	private final int hashCount;
	private final HashStrategy hashStrategy;

	/** Adds that set at least one new bit. Repeat adds of the same value are not counted. */
	private final LongAdder insertions = new LongAdder();

	/** Bits currently set to 1. Kept as a counter so {@link #fillRatio()} needs no scan of the array. */
	private final LongAdder setBits = new LongAdder();

	/**
	 * Creates a filter with m bits and k hash functions,
	 * using DoubleHashingStrategy (h1 from Murmur3, h2 from FNV-1a).
	 *
	 * @param bitArraySize          m, at least 1
	 * @param numberOfHashFunctions k, from 1 to MAX_HASH_FUNCTIONS
	 */
	public BloomFilter(int bitArraySize, int numberOfHashFunctions) {
		this(bitArraySize, numberOfHashFunctions, new DoubleHashingStrategy());
	}

	/**
	 * @param hashStrategy turns a value into k bit positions, not null
	 */
	public BloomFilter(int bitArraySize, int numberOfHashFunctions, HashStrategy hashStrategy) {
		if (bitArraySize < 1) {
			throw new IllegalArgumentException("bitArraySize must be at least 1, was " + bitArraySize);
		}
		if (numberOfHashFunctions < 1 || numberOfHashFunctions > MAX_HASH_FUNCTIONS) {
			throw new IllegalArgumentException("numberOfHashFunctions must be between 1 and "
					+ MAX_HASH_FUNCTIONS + ", was " + numberOfHashFunctions);
		}
		if (hashStrategy == null) {
			throw new IllegalArgumentException("hashStrategy must not be null");
		}
		this.bitSize = bitArraySize;
		this.hashCount = numberOfHashFunctions;
		this.hashStrategy = hashStrategy;
		// 64 bits per long, rounded up: (m + 63) / 64.
		this.words = new long[(int) (((long) bitArraySize + 63) >>> 6)];
	}

	/**
	 * Creates a filter sized for n values at false-positive rate,
	 * using the formulas. For n = 1,000,000 and p = 0.01 this gives
	 * m = 9,585,059 bits and k = 7.
	 *
	 * @param expectedInsertions n, at least 1
	 * @param fpp                p, strictly between 0 and 1
	 */
	public static BloomFilter optimal(long expectedInsertions, double fpp) {
		long bits = BloomFilterMath.optimalBits(expectedInsertions, fpp);
		if (bits > Integer.MAX_VALUE) {
			throw new IllegalArgumentException("expectedInsertions " + expectedInsertions + " at fpp " + fpp
					+ " needs " + bits + " bits, more than the maximum of " + Integer.MAX_VALUE);
		}
		int hashes = BloomFilterMath.optimalHashes(expectedInsertions, bits);
		return new BloomFilter((int) bits, hashes);
	}

	/**
	 * Adds a value.
	 * THREADSAFE : Each bit is set with one atomic OR, so no thread can overwrite another thread's bit.
	 * The empty string is a normal value and is hashed like any other.
	 *
	 * @param value the value to add, not null
	 * @return TRUE if at least one bit changed (the value was definitely not present before)
	 * @throws IllegalArgumentException if {@code value} is null
	 */
	public boolean add(String value) {
		if (value == null) {
			throw new IllegalArgumentException("value must not be null");
		}
		boolean changed = false;
		for (int position : hashStrategy.indexes(value, hashCount, bitSize)) {
			long mask = 1L << (position & 63);
			long previous = (long) WORDS.getAndBitwiseOr(words, position >>> 6, mask);
			if ((previous & mask) == 0) {
				setBits.increment();
				changed = true;
			}
		}
		if (changed) {
			insertions.increment();
		}
		return changed;
	}

	/**
	 * Checks whether a value may have been added
	 *   false: the value was definitely never added.
	 *   true: the value was probably added (or this is a false positive)
	 * A bit being set by another thread at this instant may not be seen yet; that can only produce
	 * false for a value whose add has not finished.
	 *
	 * @param value the value to check;
	 */
	public boolean mightContain(String value) {
		if (value == null) {
			return false;
		}
		for (int position : hashStrategy.indexes(value, hashCount, bitSize)) {
			long mask = 1L << (position & 63);
			long word = (long) WORDS.getAcquire(words, position >>> 6);
			if ((word & mask) == 0) {
				return false;
			}
		}
		return true;
	}

	public long approximateInsertions() {
		return insertions.sum();
	}

	public double fillRatio() {
		return (double) setBits.sum() / bitSize;
	}

	public double expectedFpp() {
		return Math.pow(fillRatio(), hashCount);
	}

	public int bitSize() {
		return bitSize;
	}

	public int hashCount() {
		return hashCount;
	}
}
