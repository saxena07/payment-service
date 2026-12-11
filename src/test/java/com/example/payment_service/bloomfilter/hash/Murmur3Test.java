package com.example.payment_service.bloomfilter.hash;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class Murmur3Test {

	@DisplayName("Murmur3 x86_32 matches published reference vectors")
	@ParameterizedTest(name = "\"{0}\" seed {1} -> {2}")
	@CsvSource(delimiter = '|', textBlock = """
			''                                            | 0x00000000 | 0x00000000
			''                                            | 0x00000001 | 0x514E28B7
			''                                            | 0xFFFFFFFF | 0x81F16F39
			a                                             | 0x9747B28C | 0x7FA09EA6
			aa                                            | 0x9747B28C | 0x5D211726
			aaa                                           | 0x9747B28C | 0x283E0130
			aaaa                                          | 0x9747B28C | 0x5A97808A
			abc                                           | 0x00000000 | 0xB3DD93FA
			abcd                                          | 0x9747B28C | 0xF0478627
			'Hello, world!'                               | 0x9747B28C | 0x24884CBA
			The quick brown fox jumps over the lazy dog   | 0x9747B28C | 0x2FA826CD
			""")
	void matchesReferenceVectors(String input, String seedHex, String expectedHex) {
		int seed = Integer.parseUnsignedInt(seedHex.substring(2), 16);
		int expected = Integer.parseUnsignedInt(expectedHex.substring(2), 16);

		assertThat(Murmur3.hash32(input.getBytes(StandardCharsets.UTF_8), seed)).isEqualTo(expected);
	}

	@Test
	@DisplayName("Four zero bytes with seed 0 match the reference value (tests a full block)")
	void zeroBlock() {
		assertThat(Murmur3.hash32(new byte[4], 0)).isEqualTo(0x2362F9DE);
	}

	@Test
	@DisplayName("Default seed is 0")
	void defaultSeedIsZero() {
		byte[] data = "TXN-1001".getBytes(StandardCharsets.UTF_8);

		assertThat(Murmur3.hash32(data)).isEqualTo(Murmur3.hash32(data, 0));
	}

	@Test
	@DisplayName("Null input is rejected")
	void rejectsNull() {
		assertThatThrownBy(() -> Murmur3.hash32(null)).isInstanceOf(IllegalArgumentException.class);
	}
}
