package com.example.payment_service.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.example.payment_service.bloomfilter.BloomFilter;

@Configuration
@EnableConfigurationProperties(BloomFilterProperties.class)
public class BloomFilterConfig {

	@Bean
	public BloomFilter bloomFilter(BloomFilterProperties properties) {
		return BloomFilter.optimal(properties.expectedInsertions(), properties.falsePositiveRate());
	}
}
