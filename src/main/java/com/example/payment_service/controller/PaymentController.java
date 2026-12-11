package com.example.payment_service.controller;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import com.example.payment_service.dto.PaymentRequest;
import com.example.payment_service.dto.PaymentResponse;
import com.example.payment_service.exception.PaymentNotFoundException;
import com.example.payment_service.service.PaymentResult;
import com.example.payment_service.service.PaymentService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class PaymentController {

	private final PaymentService paymentService;

	/** 201 for a new payment, 200 for a replay of an earlier identical request. */
	@PostMapping
	public ResponseEntity<PaymentResponse> createPayment(@Valid @RequestBody PaymentRequest request) {
		PaymentResult result = paymentService.processPayment(
				request.transactionId(), request.amount(), request.currency());
		PaymentResponse body = PaymentResponse.from(result.payment());
		if (result.replayed()) {
			return ResponseEntity.ok(body);
		}
		URI location = UriComponentsBuilder.fromPath("/api/payments/{transactionId}")
				.buildAndExpand(body.transactionId())
				.toUri();
		return ResponseEntity.created(location).body(body);
	}

	@GetMapping("/{transactionId}")
	public PaymentResponse getPayment(@PathVariable String transactionId) {
		return paymentService.findPayment(transactionId)
				.map(PaymentResponse::from)
				.orElseThrow(() -> new PaymentNotFoundException(transactionId));
	}
}
