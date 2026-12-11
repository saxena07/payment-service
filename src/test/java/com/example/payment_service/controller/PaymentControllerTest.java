package com.example.payment_service.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.payment_service.bloomfilter.BloomFilter;
import com.example.payment_service.entity.Payment;
import com.example.payment_service.exception.PaymentConflictException;
import com.example.payment_service.service.BloomFilterMetrics;
import com.example.payment_service.service.PaymentResult;
import com.example.payment_service.service.PaymentService;

@WebMvcTest({PaymentController.class, BloomFilterController.class})
class PaymentControllerTest {

	private static final String VALID_BODY = """
			{"transactionId": "TXN-1001", "amount": 1500.00, "currency": "INR"}
			""";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private BloomFilter bloomFilter;

	@MockitoBean
	private PaymentService paymentService;

	@TestConfiguration
	static class Beans {

		@Bean
		BloomFilter bloomFilter() {
			return BloomFilter.optimal(1_000, 0.01);
		}

		@Bean
		BloomFilterMetrics bloomFilterMetrics() {
			return new BloomFilterMetrics();
		}
	}

	@Test
	@DisplayName("POST new payment: 201 Created with a Location header")
	void createReturns201() throws Exception {
		when(paymentService.processPayment(anyString(), any(), anyString()))
				.thenReturn(new PaymentResult(success(), false));

		mvc.perform(post("/api/payments").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", "/api/payments/TXN-1001"))
				.andExpect(jsonPath("$.transactionId").value("TXN-1001"))
				.andExpect(jsonPath("$.amount").value(1500.00))
				.andExpect(jsonPath("$.currency").value("INR"))
				.andExpect(jsonPath("$.status").value("SUCCESS"));
	}

	@Test
	@DisplayName("POST replay of an identical request: 200 OK with the original payment")
	void replayReturns200() throws Exception {
		when(paymentService.processPayment(anyString(), any(), anyString()))
				.thenReturn(new PaymentResult(success(), true));

		mvc.perform(post("/api/payments").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
				.andExpect(status().isOk())
				.andExpect(header().doesNotExist("Location"))
				.andExpect(jsonPath("$.status").value("SUCCESS"));
	}

	@Test
	@DisplayName("POST same ID with a different body: 409 with reason DIFFERENT_REQUEST")
	void conflictReturns409() throws Exception {
		when(paymentService.processPayment(anyString(), any(), anyString()))
				.thenThrow(PaymentConflictException.differentRequest("TXN-1001"));

		mvc.perform(post("/api/payments").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.status").value(409))
				.andExpect(jsonPath("$.transactionId").value("TXN-1001"))
				.andExpect(jsonPath("$.reason").value("DIFFERENT_REQUEST"));
	}

	@Test
	@DisplayName("POST while the first request is in progress: 409 with reason IN_PROGRESS")
	void inProgressReturns409() throws Exception {
		when(paymentService.processPayment(anyString(), any(), anyString()))
				.thenThrow(PaymentConflictException.inProgress("TXN-1001"));

		mvc.perform(post("/api/payments").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.reason").value("IN_PROGRESS"));
	}

	@Test
	@DisplayName("POST invalid input: 400 listing every invalid field, service not called")
	void invalidInputReturns400() throws Exception {
		mvc.perform(post("/api/payments").contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"transactionId": "", "amount": -5, "currency": "inr"}
								"""))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.title").value("Invalid request"))
				.andExpect(jsonPath("$.errors.transactionId").exists())
				.andExpect(jsonPath("$.errors.amount").exists())
				.andExpect(jsonPath("$.errors.currency").exists());

		verify(paymentService, never()).processPayment(any(), any(), any());
	}

	@Test
	@DisplayName("POST amount with 3 decimals or missing fields: 400")
	void amountScaleAndMissingFields() throws Exception {
		mvc.perform(post("/api/payments").contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"transactionId": "TXN-1", "amount": 1.234, "currency": "INR"}
								"""))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors.amount").exists());

		mvc.perform(post("/api/payments").contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors.transactionId").exists())
				.andExpect(jsonPath("$.errors.amount").exists())
				.andExpect(jsonPath("$.errors.currency").exists());
	}

	@Test
	@DisplayName("POST malformed JSON: 400 in the same ProblemDetail shape")
	void malformedJsonReturns400() throws Exception {
		mvc.perform(post("/api/payments").contentType(MediaType.APPLICATION_JSON).content("{\"transactionId\":"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.status").value(400))
				.andExpect(jsonPath("$.title").exists());
	}

	@Test
	@DisplayName("GET existing payment: 200")
	void getReturns200() throws Exception {
		when(paymentService.findPayment("TXN-1001")).thenReturn(Optional.of(success()));

		mvc.perform(get("/api/payments/TXN-1001"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.transactionId").value("TXN-1001"))
				.andExpect(jsonPath("$.status").value("SUCCESS"));
	}

	@Test
	@DisplayName("GET unknown payment: 404 in ProblemDetail shape")
	void getReturns404() throws Exception {
		when(paymentService.findPayment("NOPE")).thenReturn(Optional.empty());

		mvc.perform(get("/api/payments/NOPE"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.status").value(404))
				.andExpect(jsonPath("$.transactionId").value("NOPE"));
	}

	@Test
	@DisplayName("GET bloom-filter check: DEFINITELY_ABSENT before adding, POSSIBLY_PRESENT after")
	void bloomCheck() throws Exception {
		mvc.perform(get("/api/bloom-filter/check/TXN-CHECK"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.transactionId").value("TXN-CHECK"))
				.andExpect(jsonPath("$.mightContain").value(false))
				.andExpect(jsonPath("$.meaning").value("DEFINITELY_ABSENT"));

		bloomFilter.add("TXN-CHECK");

		mvc.perform(get("/api/bloom-filter/check/TXN-CHECK"))
				.andExpect(jsonPath("$.mightContain").value(true))
				.andExpect(jsonPath("$.meaning").value("POSSIBLY_PRESENT"));
	}

	@Test
	@DisplayName("GET bloom-filter stats: sizing and counters")
	void bloomStats() throws Exception {
		mvc.perform(get("/api/bloom-filter/stats"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.bitSize").value(bloomFilter.bitSize()))
				.andExpect(jsonPath("$.hashCount").value(bloomFilter.hashCount()))
				.andExpect(jsonPath("$.lookupsSkipped").exists())
				.andExpect(jsonPath("$.lookupSkipRate").exists());
	}

	private static Payment success() {
		Payment payment = Payment.pending("TXN-1001", new BigDecimal("1500.00"), "INR");
		payment.markSuccess();
		return payment;
	}
}
