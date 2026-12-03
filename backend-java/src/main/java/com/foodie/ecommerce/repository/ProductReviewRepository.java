package com.foodie.ecommerce.repository;

import com.foodie.ecommerce.model.ProductReview;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface ProductReviewRepository extends MongoRepository<ProductReview, String> {
    List<ProductReview> findByProductIdOrderByCreatedAtDesc(String productId);
    Optional<ProductReview> findByProductIdAndUserId(String productId, Long userId);
}
