package com.example.payment_service.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.payment_service.bloomfilter.BloomFilter;
import com.example.payment_service.dto.BloomCheckResponse;
import com.example.payment_service.dto.BloomStatsResponse;
import com.example.payment_service.service.BloomFilterMetrics;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/bloom-filter")
@RequiredArgsConstructor
public class BloomFilterController {

	private final BloomFilter bloomFilter;
	private final BloomFilterMetrics metrics;

	@GetMapping("/check/{transactionId}")
	public BloomCheckResponse check(@PathVariable String transactionId) {
		return BloomCheckResponse.of(transactionId, bloomFilter.mightContain(transactionId));
	}

	@GetMapping("/stats")
	public BloomStatsResponse stats() {
		return BloomStatsResponse.of(bloomFilter, metrics);
	}
}
