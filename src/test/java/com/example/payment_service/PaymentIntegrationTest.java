package com.example.payment_service;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = {
		"spring.datasource.url=jdbc:h2:mem:integration;DB_CLOSE_DELAY=-1",
		"payment.gateway.delay=0ms"
})
@AutoConfigureMockMvc
class PaymentIntegrationTest {

	@Autowired
	private MockMvc mvc;

	@Test
	@DisplayName("Full flow on H2: create, replay, conflict, decline, lookup and filter state")
	void fullFlow() throws Exception {
		mvc.perform(get("/api/bloom-filter/check/INT-1"))
				.andExpect(jsonPath("$.meaning").value("DEFINITELY_ABSENT"));

		pay("INT-1", "1500.00")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("SUCCESS"));

		pay("INT-1", "1500")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("SUCCESS"));

		pay("INT-1", "99.99")
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.reason").value("DIFFERENT_REQUEST"));

		pay("INT-BIG", "250000.00")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("FAILED"));

		pay("INT-BIG", "250000.00")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("FAILED"));

		mvc.perform(get("/api/payments/INT-1"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.amount").value(1500.00));

		mvc.perform(get("/api/payments/INT-MISSING"))
				.andExpect(status().isNotFound());

		mvc.perform(get("/api/bloom-filter/check/INT-1"))
				.andExpect(jsonPath("$.meaning").value("POSSIBLY_PRESENT"));

		mvc.perform(get("/api/bloom-filter/stats"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.bitSize").value(9_585_059))
				.andExpect(jsonPath("$.hashCount").value(7))
				.andExpect(jsonPath("$.lookupsSkipped").value(2))
				.andExpect(jsonPath("$.lookupsPerformed").value(3))
				.andExpect(jsonPath("$.duplicatesBlocked").value(3));
	}

	private ResultActions pay(String transactionId, String amount) throws Exception {
		return mvc.perform(post("/api/payments").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"transactionId": "%s", "amount": %s, "currency": "INR"}
						""".formatted(transactionId, amount)));
	}
}
