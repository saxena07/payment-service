package com.example.payment_service.bloomfilter.hash;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class Fnv1aTest {

	@DisplayName("FNV-1a 32-bit matches published test vectors")
	@ParameterizedTest(name = "\"{0}\" -> {1}")
	@CsvSource(delimiter = '|', textBlock = """
			''     | 0x811C9DC5
			a      | 0xE40C292C
			b      | 0xE70C2DE5
			c      | 0xE60C2C52
			foo    | 0xA9F37ED7
			foobar | 0xBF9CF968
			""")
	void matchesReferenceVectors(String input, String expectedHex) {
		int expected = Integer.parseUnsignedInt(expectedHex.substring(2), 16);

		assertThat(Fnv1a.hash32(input.getBytes(StandardCharsets.UTF_8))).isEqualTo(expected);
	}

	@Test
	@DisplayName("Null input is rejected")
	void rejectsNull() {
		assertThatThrownBy(() -> Fnv1a.hash32(null)).isInstanceOf(IllegalArgumentException.class);
	}
}
