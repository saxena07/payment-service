package com.example.payment_service.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.payment_service.entity.Payment;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

	Optional<Payment> findByTransactionId(String transactionId);

	boolean existsByTransactionId(String transactionId);

	/**
	 * One page of transaction IDs for the Bloom filter warm-up, using keyset paging: pass the last
	 * {@code id} of the previous page (0 for the first page) and stop when a page comes back short.
	 * Unlike offset paging, every page is an index range scan, so the last page is as fast as the first.
	 */
	@Query("select p.id as id, p.transactionId as transactionId from Payment p where p.id > :afterId order by p.id")
	List<TransactionIdView> findTransactionIdsAfter(@Param("afterId") long afterId, Limit limit);

	/** Only the two columns the warm-up needs, not the whole entity. */
	interface TransactionIdView {

		Long getId();

		String getTransactionId();
	}
}
