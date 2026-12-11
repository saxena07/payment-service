package com.example.payment_service.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "bloom")
public record BloomFilterProperties(long expectedInsertions, double falsePositiveRate) {
}
