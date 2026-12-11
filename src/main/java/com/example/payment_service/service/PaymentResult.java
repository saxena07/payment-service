package com.example.payment_service.service;

import com.example.payment_service.entity.Payment;

public record PaymentResult(Payment payment, boolean replayed) {
}
