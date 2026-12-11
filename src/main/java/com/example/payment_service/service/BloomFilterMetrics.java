package com.example.payment_service.service;

import java.util.concurrent.atomic.LongAdder;

import org.springframework.stereotype.Component;

@Component
public class BloomFilterMetrics {

	/** Filter said "definitely absent", so the database lookup was skipped. */
	private final LongAdder lookupsSkipped = new LongAdder();

	/** Filter said "maybe present", so the database was checked. */
	private final LongAdder lookupsPerformed = new LongAdder();

	/** Filter said "maybe present" but the database had no row. */
	private final LongAdder falsePositives = new LongAdder();

	/** A request reused an existing transaction ID (replay or 409). */
	private final LongAdder duplicatesBlocked = new LongAdder();

	void lookupSkipped() {
		lookupsSkipped.increment();
	}

	void lookupPerformed() {
		lookupsPerformed.increment();
	}

	void falsePositive() {
		falsePositives.increment();
	}

	void duplicateBlocked() {
		duplicatesBlocked.increment();
	}

	public long lookupsSkipped() {
		return lookupsSkipped.sum();
	}

	public long lookupsPerformed() {
		return lookupsPerformed.sum();
	}

	public long falsePositives() {
		return falsePositives.sum();
	}

	public long duplicatesBlocked() {
		return duplicatesBlocked.sum();
	}
}
