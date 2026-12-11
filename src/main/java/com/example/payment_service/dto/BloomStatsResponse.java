package com.example.payment_service.dto;

import com.example.payment_service.bloomfilter.BloomFilter;
import com.example.payment_service.service.BloomFilterMetrics;

public record BloomStatsResponse(
		int bitSize,
		int hashCount,
		long approximateInsertions,
		double fillRatio,
		double expectedFpp,
		long lookupsSkipped,
		long lookupsPerformed,
		long falsePositives,
		long duplicatesBlocked,
		double lookupSkipRate) {

	public static BloomStatsResponse of(BloomFilter filter, BloomFilterMetrics metrics) {
		long skipped = metrics.lookupsSkipped();
		long performed = metrics.lookupsPerformed();
		long total = skipped + performed;
		return new BloomStatsResponse(
				filter.bitSize(),
				filter.hashCount(),
				filter.approximateInsertions(),
				filter.fillRatio(),
				filter.expectedFpp(),
				skipped,
				performed,
				metrics.falsePositives(),
				metrics.duplicatesBlocked(),
				total == 0 ? 0.0 : (double) skipped / total);
	}
}
