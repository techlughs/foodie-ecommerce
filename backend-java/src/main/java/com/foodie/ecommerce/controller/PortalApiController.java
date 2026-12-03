package com.foodie.ecommerce.controller;

import com.foodie.ecommerce.config.AdminAuthInterceptor;
import com.foodie.ecommerce.config.DataSeeder;
import com.foodie.ecommerce.config.WebConfig;
import com.foodie.ecommerce.model.ClickstreamLog;
import com.foodie.ecommerce.model.Order;
import com.foodie.ecommerce.model.Product;
import com.foodie.ecommerce.model.ProductReview;
import com.foodie.ecommerce.model.User;
import com.foodie.ecommerce.repository.ClickstreamRepository;
import com.foodie.ecommerce.repository.OrderRepository;
import com.foodie.ecommerce.repository.ProductRepository;
import com.foodie.ecommerce.repository.ProductReviewRepository;
import com.foodie.ecommerce.repository.UserRepository;
import com.foodie.ecommerce.service.AdminAnalyticsService;
import com.foodie.ecommerce.service.AiIntegrationService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/portal")
public class PortalApiController {

    private final UserRepository userRepository;
    private final ProductRepository productRepository;
    private final ProductReviewRepository productReviewRepository;
    private final ClickstreamRepository clickstreamRepository;
    private final OrderRepository orderRepository;
    private final AdminAnalyticsService adminAnalyticsService;
    private final AdminAuthInterceptor adminAuthInterceptor;
    private final AiIntegrationService aiIntegrationService;

    public PortalApiController(UserRepository userRepository,
                               ProductRepository productRepository,
                               ProductReviewRepository productReviewRepository,
                               ClickstreamRepository clickstreamRepository,
                               OrderRepository orderRepository,
                               AdminAnalyticsService adminAnalyticsService,
                               AdminAuthInterceptor adminAuthInterceptor,
                               AiIntegrationService aiIntegrationService) {
        this.userRepository = userRepository;
        this.productRepository = productRepository;
        this.productReviewRepository = productReviewRepository;
        this.clickstreamRepository = clickstreamRepository;
        this.orderRepository = orderRepository;
        this.adminAnalyticsService = adminAnalyticsService;
        this.adminAuthInterceptor = adminAuthInterceptor;
        this.aiIntegrationService = aiIntegrationService;
    }

    private void attachAuthCookie(HttpServletResponse response, Long userId) {
        Cookie cookie = new Cookie("FOODIE_UID", userId != null ? String.valueOf(userId) : "");
        cookie.setPath("/");
        cookie.setHttpOnly(true);
        cookie.setMaxAge(userId != null ? 7 * 24 * 60 * 60 : 0);
        response.addCookie(cookie);
    }

    private boolean canAccessUser(HttpServletRequest request, Long targetUserId) {
        if (targetUserId == null || targetUserId <= 0) {
            return false;
        }
        User current = adminAuthInterceptor.resolveAuthenticatedUser(request);
        return current != null && (adminAnalyticsService.isAdmin(current) || targetUserId.equals(current.getId()));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> body, HttpSession session, HttpServletResponse response) {
        String email = body.getOrDefault("email", "").trim().toLowerCase();
        String password = body.getOrDefault("password", "");
        if (("diner@foodie.co.ke".equals(email) && "foodie123".equals(password)) || ("admin@foodie.co.ke".equals(email) && "admin123".equals(password))) {
            var demoUser = userRepository.findByEmail(email).orElseGet(() -> {
                User u = new User();
                u.setEmail(email);
                u.setFullName("admin@foodie.co.ke".equals(email) ? "Executive Chef Admin" : "Nairobi Diner");
                u.setRole("admin@foodie.co.ke".equals(email) ? "ROLE_ADMIN" : "ROLE_CUSTOMER");
                return u;
            });
            demoUser.setPasswordHash(DataSeeder.hashPassword(password));
            demoUser = userRepository.save(demoUser);
            session.setAttribute("loggedInUser", demoUser);
            attachAuthCookie(response, demoUser.getId());
            return ResponseEntity.ok(Map.of(
                    "id", demoUser.getId(),
                    "fullName", demoUser.getFullName(),
                    "email", demoUser.getEmail(),
                    "role", demoUser.getRole()
            ));
        }
        return userRepository.findByEmail(email)
                .filter(u -> u.getPasswordHash() != null && u.getPasswordHash().equals(DataSeeder.hashPassword(password)))
                .<ResponseEntity<?>>map(user -> {
                    int devices = user.getTotalDevicesRegistered() != null ? user.getTotalDevicesRegistered() : 1;
                    user.setTotalDevicesRegistered(devices + 1);
                    userRepository.save(user);
                    session.setAttribute("loggedInUser", user);
                    attachAuthCookie(response, user.getId());
                    return ResponseEntity.ok(Map.of(
                            "id", user.getId(),
                            "fullName", user.getFullName(),
                            "email", user.getEmail(),
                            "role", user.getRole()
                    ));
                })
                .orElseGet(() -> ResponseEntity.status(401).body(Map.of("error", "Invalid email or password")));
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody Map<String, String> body, HttpSession session, HttpServletResponse response) {
        String fullName = body.getOrDefault("fullName", "").trim();
        String email = body.getOrDefault("email", "").trim().toLowerCase();
        String password = body.getOrDefault("password", "");

        if (fullName.isEmpty() || email.isEmpty() || password.length() < 4) {
            return ResponseEntity.badRequest().body(Map.of("error", "Provide name, valid email, and password (4+ chars)."));
        }
        if (userRepository.findByEmail(email).isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Email is already registered."));
        }

        User created = userRepository.save(new User(
                null, fullName, email, DataSeeder.hashPassword(password), "ROLE_CUSTOMER", LocalDateTime.now()
        ));
        List<Order> orphanedOrders = orderRepository.findByUserIdOrderByCreatedAtDesc(created.getId());
        if (!orphanedOrders.isEmpty()) {
            orderRepository.deleteAll(orphanedOrders);
        }
        List<ClickstreamLog> orphanedLogs = clickstreamRepository.findAll().stream()
                .filter(l -> created.getId().equals(l.getUserId()))
                .toList();
        if (!orphanedLogs.isEmpty()) {
            clickstreamRepository.deleteAll(orphanedLogs);
        }
        session.setAttribute("loggedInUser", created);
        attachAuthCookie(response, created.getId());
        return ResponseEntity.ok(Map.of("id", created.getId(), "fullName", created.getFullName(), "role", created.getRole()));
    }

    @GetMapping("/logout")
    public void logoutGet(HttpSession session, HttpServletResponse response) throws java.io.IOException {
        session.invalidate();
        attachAuthCookie(response, null);
        response.sendRedirect("/store");
    }

    @DeleteMapping("/user/{id}")
    public ResponseEntity<?> deleteUserAccount(@PathVariable Long id,
                                               HttpServletRequest request,
                                               HttpSession session,
                                               HttpServletResponse response) {
        if (!canAccessUser(request, id)) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized account deletion request."));
        }
        return userRepository.findById(id).map(user -> {
            if (adminAnalyticsService.isAdmin(user) || "admin@foodie.co.ke".equalsIgnoreCase(user.getEmail())) {
                return ResponseEntity.status(403).body(Map.of("error", "Administrator accounts cannot be permanently deleted."));
            }
            List<Order> userOrders = orderRepository.findByUserIdOrderByCreatedAtDesc(id);
            if (!userOrders.isEmpty()) {
                orderRepository.deleteAll(userOrders);
            }
            List<ClickstreamLog> logs = clickstreamRepository.findAll().stream()
                    .filter(l -> id.equals(l.getUserId()))
                    .toList();
            if (!logs.isEmpty()) {
                clickstreamRepository.deleteAll(logs);
            }
            userRepository.delete(user);

            Object sessionObj = session.getAttribute("loggedInUser");
            if (sessionObj instanceof User sessionUser && id.equals(sessionUser.getId())) {
                session.invalidate();
                attachAuthCookie(response, null);
            }
            return ResponseEntity.ok(Map.of("deleted", true, "id", id));
        }).orElseGet(() -> ResponseEntity.status(404).body(Map.of("error", "User account not found.")));
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(HttpSession session, HttpServletResponse response) {
        session.invalidate();
        attachAuthCookie(response, null);
        return ResponseEntity.ok(Map.of("status", "logged_out"));
    }

    @PostMapping("/clickstream")
    public ResponseEntity<?> logClick(@RequestBody Map<String, Object> payload, HttpServletRequest request) {
        User current = adminAuthInterceptor.resolveAuthenticatedUser(request);
        Long userId = current != null ? current.getId() : 1L;
        if (current == null && payload.get("userId") != null) {
            try {
                userId = Long.valueOf(payload.get("userId").toString().trim());
            } catch (NumberFormatException ignored) {
            }
        }
        String productId = String.valueOf(payload.getOrDefault("productId", ""));
        String productName = String.valueOf(payload.getOrDefault("productName", ""));
        Object rawType = payload.get("eventType") != null ? payload.get("eventType") : payload.get("action");
        String eventType = (rawType != null && !rawType.toString().isBlank()) ? rawType.toString() : "VIEW";

        clickstreamRepository.save(new ClickstreamLog(null, userId, productId, productName, eventType, LocalDateTime.now()));
        aiIntegrationService.triggerMlSync();
        return ResponseEntity.ok(Map.of("logged", true));
    }

    @DeleteMapping("/orders/user/{userId}")
    public ResponseEntity<?> clearUserOrders(@PathVariable Long userId, HttpServletRequest request) {
        if (!canAccessUser(request, userId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized order history request."));
        }
        List<Order> orders = orderRepository.findAll().stream().filter(o -> userId.equals(o.getUserId())).toList();
        orderRepository.deleteAll(orders);
        return ResponseEntity.ok(Map.of("cleared", orders.size()));
    }

    @DeleteMapping("/orders/user/{userId}/{orderId}")
    public ResponseEntity<?> deleteSingleUserOrder(@PathVariable Long userId,
                                                   @PathVariable Long orderId,
                                                   HttpServletRequest request) {
        if (!canAccessUser(request, userId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized order deletion request."));
        }
        return orderRepository.findById(orderId)
                .filter(o -> userId.equals(o.getUserId()))
                .map(order -> {
                    orderRepository.delete(order);
                    return ResponseEntity.ok(Map.of("deleted", true, "orderId", orderId));
                })
                .orElse(ResponseEntity.notFound().build());
    }

    private boolean hasUserOrderedProduct(Long userId, String productId) {
        if (userId == null || userId <= 0 || productId == null || productId.isBlank()) {
            return false;
        }
        return orderRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .filter(o -> o.getStatus() == null || !"CANCELLED".equalsIgnoreCase(o.getStatus()))
                .anyMatch(o -> o.getItems() != null && o.getItems().stream()
                        .anyMatch(item -> productId.equals(item.getProductId())));
    }

    @PostMapping("/products/{id}/stock-delta")
    public ResponseEntity<?> adjustProductStock(@PathVariable String id, @RequestBody Map<String, Object> body) {
        int delta = 0;
        if (body != null && body.get("delta") != null) {
            try {
                delta = Integer.parseInt(String.valueOf(body.get("delta")).trim());
            } catch (NumberFormatException ignored) {
                return ResponseEntity.badRequest().body(Map.of("error", "Invalid delta"));
            }
        }
        final int change = delta;
        return productRepository.findById(id).map(p -> {
            int current = p.getStockQuantity() != null ? p.getStockQuantity() : 25;
            if (change < 0 && current + change < 0) {
                return ResponseEntity.badRequest().body(Map.of(
                        "error", "Only " + current + " portions available",
                        "stockQuantity", current
                ));
            }
            int updated = Math.max(0, current + change);
            p.setStockQuantity(updated);
            p.setAvailable(updated > 0);
            productRepository.save(p);
            return ResponseEntity.ok(Map.of(
                    "id", p.getId(),
                    "stockQuantity", updated,
                    "available", updated > 0
            ));
        }).orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/products/{id}/details")
    public ResponseEntity<?> getProductLiveDetails(@PathVariable String id,
                                                   @RequestParam(required = false) Long userId,
                                                   HttpServletRequest request) {
        User current = adminAuthInterceptor.resolveAuthenticatedUser(request);
        Long resolvedUid = current != null ? current.getId() : ((userId != null && userId > 0) ? userId : null);
        final boolean canReview = hasUserOrderedProduct(resolvedUid, id);
        return productRepository.findById(id).map(p -> {
            List<ProductReview> reviews = productReviewRepository.findByProductIdOrderByCreatedAtDesc(id);
            int count = reviews.size();
            double avg = count > 0
                    ? Math.round((reviews.stream().mapToInt(r -> r.getRating() != null ? r.getRating() : 5).average().orElse(0.0)) * 10.0) / 10.0
                    : 0.0;
            if (p.getRating() == null || Double.compare(p.getRating(), avg) != 0 || p.getReviewCount() == null || p.getReviewCount() != count) {
                p.setRating(avg);
                p.setReviewCount(count);
                productRepository.save(p);
            }
            var fmt = java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy");
            var reviewDtos = reviews.stream().map(r -> Map.<String, Object>of(
                    "id", r.getId() != null ? r.getId() : "",
                    "customerName", r.getCustomerName() != null ? r.getCustomerName() : "Verified Diner",
                    "rating", r.getRating() != null ? r.getRating() : 5,
                    "comment", r.getComment() != null ? r.getComment() : "",
                    "date", r.getCreatedAt() != null ? r.getCreatedAt().format(fmt) : ""
            )).toList();
            int stock = p.getStockQuantity() != null ? p.getStockQuantity() : 0;
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            out.put("id", p.getId());
            out.put("stockQuantity", stock);
            out.put("available", stock > 0 && p.isAvailable());
            out.put("rating", avg);
            out.put("reviewCount", count);
            out.put("canReview", canReview);
            out.put("reviews", reviewDtos);
            return ResponseEntity.ok(out);
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/products/{id}/reviews")
    public ResponseEntity<?> submitProductReview(@PathVariable String id,
                                                 @RequestBody Map<String, Object> body,
                                                 HttpServletRequest request) {
        User current = adminAuthInterceptor.resolveAuthenticatedUser(request);
        Long userId = current != null ? current.getId() : null;
        String customerName = current != null ? current.getFullName() : null;

        if (userId == null && body.get("userId") != null) {
            try {
                long parsed = Long.parseLong(String.valueOf(body.get("userId")).trim());
                if (parsed > 0) {
                    var opt = userRepository.findById(parsed);
                    if (opt.isPresent()) {
                        userId = opt.get().getId();
                        customerName = opt.get().getFullName();
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (userId == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Sign in to submit a dish review."));
        }
        if (!hasUserOrderedProduct(userId, id)) {
            return ResponseEntity.status(403).body(Map.of("error", "Order this dish first to leave a review."));
        }
        int rating = parseCaloriesValue(body.get("rating"), 5);
        rating = Math.max(1, Math.min(5, rating));
        String comment = String.valueOf(body.getOrDefault("comment", "")).trim();
        if (comment.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Enter a brief review comment."));
        }
        final Long finalUid = userId;
        final String finalName = (customerName != null && !customerName.isBlank()) ? customerName : "Verified Diner";
        final int finalRating = rating;

        return productRepository.findById(id).map(p -> {
            ProductReview review = productReviewRepository.findByProductIdAndUserId(id, finalUid)
                    .orElseGet(ProductReview::new);
            review.setProductId(id);
            review.setUserId(finalUid);
            review.setCustomerName(finalName);
            review.setRating(finalRating);
            review.setComment(comment);
            review.setCreatedAt(LocalDateTime.now());
            productReviewRepository.save(review);

            List<ProductReview> all = productReviewRepository.findByProductIdOrderByCreatedAtDesc(id);
            int count = all.size();
            double avg = Math.round((all.stream().mapToInt(r -> r.getRating() != null ? r.getRating() : 5).average().orElse(0.0)) * 10.0) / 10.0;
            p.setRating(avg);
            p.setReviewCount(count);
            productRepository.save(p);
            return getProductLiveDetails(id, finalUid, request);
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/admin/products")
    public ResponseEntity<?> addProduct(@RequestBody Map<String, Object> body) {
        Product p = new Product();
        p.setName(String.valueOf(body.getOrDefault("name", "New Kenyan Dish")).trim());
        p.setCategory(String.valueOf(body.getOrDefault("category", "Main Course")).trim());
        p.setDescription(String.valueOf(body.getOrDefault("description", "Freshly prepared authentic dish.")).trim());
        p.setPrice(new BigDecimal(String.valueOf(body.getOrDefault("price", "450.00"))));
        p.setImageUrl(String.valueOf(body.getOrDefault("imageUrl", "https://images.unsplash.com/photo-1544025162-d76694265947?auto=format&fit=crop&w=800&q=80")).trim());
        p.setIngredients(parseIngredients(body.getOrDefault("ingredients", "Fresh Local Spices, Chef's Signature Blend")));
        Map<String, Object> nutrition = new java.util.LinkedHashMap<>();
        nutrition.put("calories", parseCaloriesValue(body.get("calories"), 540));
        nutrition.put("protein", parseNutritionText(body.get("protein"), "32g"));
        nutrition.put("fat", parseNutritionText(body.get("fat"), "18g"));
        nutrition.put("carbs", parseNutritionText(body.get("carbs"), "45g"));
        p.setNutritionalInfo(nutrition);
        int stock = parseCaloriesValue(body.get("stockQuantity"), 25);
        p.setStockQuantity(stock);
        p.setRating(0.0);
        p.setReviewCount(0);
        p.setSpecifications(Map.of(
                "prepTime", String.valueOf(body.getOrDefault("prepTime", "20-30 mins")),
                "spiceLevel", String.valueOf(body.getOrDefault("spiceLevel", "Medium Swahili Spice")),
                "servingSize", String.valueOf(body.getOrDefault("servingSize", "1 Full Portion"))
        ));
        p.setAvailable(stock > 0);
        Product savedProduct = productRepository.save(p);
        aiIntegrationService.triggerMlSync();
        return ResponseEntity.ok(savedProduct);
    }

    @PutMapping("/admin/products/{id}")
    public ResponseEntity<?> updateProduct(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return productRepository.findById(id).map(p -> {
            if (body.containsKey("name") && !String.valueOf(body.get("name")).isBlank()) {
                p.setName(String.valueOf(body.get("name")).trim());
            }
            if (body.containsKey("category") && !String.valueOf(body.get("category")).isBlank()) {
                p.setCategory(String.valueOf(body.get("category")).trim());
            }
            if (body.containsKey("description")) {
                p.setDescription(String.valueOf(body.get("description")).trim());
            }
            if (body.containsKey("ingredients")) {
                p.setIngredients(parseIngredients(body.get("ingredients")));
            }
            if (body.containsKey("price")) {
                p.setPrice(new BigDecimal(String.valueOf(body.get("price"))));
            }
            if (body.containsKey("stockQuantity")) {
                int stock = parseCaloriesValue(body.get("stockQuantity"), p.getStockQuantity() != null ? p.getStockQuantity() : 25);
                p.setStockQuantity(stock);
                p.setAvailable(stock > 0);
            }
            if (body.containsKey("available")) {
                p.setAvailable(Boolean.parseBoolean(String.valueOf(body.get("available"))));
            }
            if (body.containsKey("imageUrl") && !String.valueOf(body.get("imageUrl")).isBlank()) {
                p.setImageUrl(String.valueOf(body.get("imageUrl")).trim());
            }
            if (body.containsKey("calories") || body.containsKey("protein") || body.containsKey("fat") || body.containsKey("carbs")) {
                Map<String, Object> updatedNutrition = new java.util.LinkedHashMap<>(
                        p.getNutritionalInfo() != null ? p.getNutritionalInfo() : Map.of()
                );
                if (body.containsKey("calories")) {
                    updatedNutrition.put("calories", parseCaloriesValue(body.get("calories"), 540));
                }
                if (body.containsKey("protein")) {
                    updatedNutrition.put("protein", parseNutritionText(body.get("protein"), "32g"));
                }
                if (body.containsKey("fat")) {
                    updatedNutrition.put("fat", parseNutritionText(body.get("fat"), "18g"));
                }
                if (body.containsKey("carbs")) {
                    updatedNutrition.put("carbs", parseNutritionText(body.get("carbs"), "45g"));
                }
                p.setNutritionalInfo(updatedNutrition);
            }
            Product savedProduct = productRepository.save(p);
        aiIntegrationService.triggerMlSync();
        return ResponseEntity.ok(savedProduct);
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/admin/products/{id}/upload-image")
    public ResponseEntity<?> uploadProductImage(@PathVariable String id, @RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "No file selected"));
        }
        return productRepository.findById(id).map(p -> {
            try {
                Path uploadDir = WebConfig.resolveUploadDir();
                Files.createDirectories(uploadDir);
                String ext = ".jpg";
                String orig = file.getOriginalFilename();
                if (orig != null && orig.contains(".")) {
                    ext = orig.substring(orig.lastIndexOf("."));
                }
                String filename = "dish-" + id + "-" + UUID.randomUUID().toString().substring(0, 6) + ext;
                Path target = uploadDir.resolve(filename);
                Files.copy(file.getInputStream(), target, StandardCopyOption.REPLACE_EXISTING);

                String publicUrl = "/uploads/" + filename;
                p.setImageUrl(publicUrl);
                productRepository.save(p);
                return ResponseEntity.ok(Map.of("imageUrl", publicUrl));
            } catch (Exception e) {
                return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
            }
        }).orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/admin/products/{id}")
    public ResponseEntity<?> deleteProduct(@PathVariable String id) {
        productRepository.deleteById(id);
        aiIntegrationService.triggerMlSync();
        return ResponseEntity.ok(Map.of("deleted", id));
    }

    @DeleteMapping("/admin/orders/{orderId}")
    public ResponseEntity<?> deleteCompletedOrder(@PathVariable Long orderId) {
        if (!orderRepository.existsById(orderId)) {
            return ResponseEntity.notFound().build();
        }
        orderRepository.deleteById(orderId);
        return ResponseEntity.ok(Map.of("deleted", true, "orderId", orderId));
    }

    @DeleteMapping("/admin/orders/completed")
    public ResponseEntity<?> clearCompletedOrders() {
        var completed = orderRepository.findAll().stream()
                .filter(o -> "TABLE_SERVED".equalsIgnoreCase(o.getStatus()))
                .toList();
        orderRepository.deleteAll(completed);
        return ResponseEntity.ok(Map.of("deletedCount", completed.size()));
    }

    @PostMapping("/admin/orders/{orderId}/status")
    public ResponseEntity<?> updateOrderLifecycle(@PathVariable Long orderId, @RequestBody Map<String, String> body) {
        String nextStatus = body.getOrDefault("status", "ACCEPTED_BY_CHEF").trim().toUpperCase();
        return orderRepository.findById(orderId).map(order -> {
            if ("AT_YOUR_DOORSTEP".equals(nextStatus) || "ARRIVED".equals(nextStatus)) {
                order.setAdminArrivedConfirmed(true);
                if (Boolean.TRUE.equals(order.getCustomerReceivedConfirmed())) {
                    order.setStatus("TABLE_SERVED");
                    order.setDeliveredAt(LocalDateTime.now());
                } else {
                    order.setStatus("AT_YOUR_DOORSTEP");
                }
            } else {
                order.setStatus(nextStatus);
                if ("TABLE_SERVED".equalsIgnoreCase(nextStatus)) {
                    order.setDeliveredAt(LocalDateTime.now());
                }
            }
            Order saved = orderRepository.save(order);
            return ResponseEntity.ok(Map.of(
                    "id", saved.getId(),
                    "status", saved.getStatus(),
                    "bothConfirmed", "TABLE_SERVED".equalsIgnoreCase(saved.getStatus())
            ));
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/admin/retention/{userId}")
    public ResponseEntity<?> triggerRetention(@PathVariable Long userId, @RequestBody Map<String, String> body) {
        String offer = body.getOrDefault("offer", "20% Loyalty Voucher").trim();
        return userRepository.findById(userId).map(user -> {
            user.setActiveRetentionOffer(offer);
            userRepository.save(user);
            return ResponseEntity.ok(Map.of(
                    "status", "DISPATCHED",
                    "userId", userId,
                    "offer", offer,
                    "message", "Retention offer '" + offer + "' sent to " + user.getFullName()
            ));
        }).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/user/{userId}/offer")
    public ResponseEntity<?> getUserOffer(@PathVariable Long userId) {
        if (userId == null || userId <= 0) {
            return ResponseEntity.ok(Map.of("offer", ""));
        }
        return userRepository.findById(userId)
                .map(u -> ResponseEntity.ok(Map.of("offer", u.getActiveRetentionOffer() != null ? u.getActiveRetentionOffer() : "")))
                .orElseGet(() -> ResponseEntity.ok(Map.of("offer", "")));
    }

    @PostMapping("/user/{userId}/offer/dismiss")
    public ResponseEntity<?> dismissUserOffer(@PathVariable Long userId, HttpServletRequest request) {
        if (!canAccessUser(request, userId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized offer dismissal."));
        }
        return userRepository.findById(userId).map(u -> {
            u.setActiveRetentionOffer(null);
            userRepository.save(u);
            return ResponseEntity.ok(Map.of("dismissed", true));
        }).orElseGet(() -> ResponseEntity.ok(Map.of("dismissed", false)));
    }

    @GetMapping("/admin/live-metrics")
    public ResponseEntity<?> getLiveAdminMetrics() {
        Map<String, Object> snap = adminAnalyticsService.buildAdminDashboardSnapshot();
        BigDecimal totalRevenue = (BigDecimal) snap.get("totalRevenue");
        BigDecimal averageOrderValue = (BigDecimal) snap.get("averageOrderValue");

        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("totalRevenue", totalRevenue.toPlainString());
        out.put("averageOrderValue", averageOrderValue.toPlainString());
        out.put("activeUsersCount", snap.get("activeUsersCount"));
        out.put("totalOrdersCount", snap.get("totalOrdersCount"));
        out.put("overallChurnRate", snap.get("overallChurnRate"));
        out.put("catalogCount", snap.get("catalogCount"));
        out.put("categoryLabels", snap.get("categoryLabels"));
        out.put("categoryValues", snap.get("categoryValues"));
        out.put("churnRows", snap.get("churnRows"));
        return ResponseEntity.ok(out);
    }

    @GetMapping("/admin/activity")
    public ResponseEntity<?> getLiveStorefrontActivity() {
        Map<Long, String> customerNames = new java.util.HashMap<>();
        for (User u : userRepository.findAll()) {
            if (!adminAnalyticsService.isAdmin(u)) {
                customerNames.put(u.getId(), u.getFullName());
            }
        }
        var formatter = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss");
        var events = clickstreamRepository.findTop20ByOrderByTimestampDesc().stream()
                .filter(log -> log.getUserId() != null && customerNames.containsKey(log.getUserId()))
                .limit(10)
                .map(log -> Map.<String, Object>of(
                        "eventType", log.getEventType() != null ? log.getEventType() : "VIEW",
                        "customerName", customerNames.getOrDefault(log.getUserId(), "Customer"),
                        "productName", log.getProductName() != null ? log.getProductName() : "Dish",
                        "time", log.getTimestamp() != null ? log.getTimestamp().format(formatter) : ""
                ))
                .toList();
        return ResponseEntity.ok(events);
    }

    private List<String> parseIngredients(Object raw) {
        if (raw instanceof List<?> list) {
            return list.stream().map(String::valueOf).map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
        if (raw == null) return List.of();
        return Arrays.stream(String.valueOf(raw).split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private int parseCaloriesValue(Object raw, int fallback) {
        if (raw == null) return fallback;
        String digits = String.valueOf(raw).replaceAll("[^0-9]", "");
        if (digits.isBlank()) return fallback;
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    @GetMapping("/user/{userId}/profile")
    public ResponseEntity<?> getUserProfile(@PathVariable Long userId, HttpServletRequest request) {
        if (!canAccessUser(request, userId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized profile access."));
        }
        return userRepository.findById(userId).map(u -> {
            Map<String, Object> data = new java.util.HashMap<>();
            data.put("phone", u.getPhone() != null ? u.getPhone() : "");
            data.put("zone", u.getDeliveryZone() != null ? u.getDeliveryZone() : "");
            data.put("address", u.getDeliveryAddress() != null ? u.getDeliveryAddress() : "");
            data.put("paymentMethod", u.getDefaultPaymentMethod() != null ? u.getDefaultPaymentMethod() : "");
            data.put("mpesaNumber", u.getMpesaNumber() != null ? u.getMpesaNumber() : "");
            data.put("visaLast4", u.getVisaLast4() != null ? u.getVisaLast4() : "");
            data.put("city", u.getCity() != null && !u.getCity().isBlank() ? u.getCity() : "Nairobi");
            data.put("preferredCategory", u.getPreferredCategory() != null && !u.getPreferredCategory().isBlank() ? u.getPreferredCategory() : "Grills & Mains");
            data.put("totalDevicesRegistered", u.getTotalDevicesRegistered() != null ? u.getTotalDevicesRegistered() : 1);
            List<Order> userOrders = orderRepository.findByUserIdOrderByCreatedAtDesc(userId);
            LocalDateTime earliestOrder = userOrders.stream()
                    .map(Order::getCreatedAt)
                    .filter(java.util.Objects::nonNull)
                    .min(LocalDateTime::compareTo)
                    .orElse(null);
            LocalDateTime memberSince = earliestOrder != null ? earliestOrder : u.getCreatedAt();
            long tenureDays = memberSince != null
                    ? Math.max(1, java.time.temporal.ChronoUnit.DAYS.between(memberSince, LocalDateTime.now()))
                    : 1;
            data.put("tenure", tenureDays + (tenureDays == 1 ? " day" : " days"));
            return ResponseEntity.ok(data);
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/user/{userId}/profile")
    public ResponseEntity<?> saveUserProfile(@PathVariable Long userId,
                                             @RequestBody Map<String, Object> payload,
                                             HttpServletRequest request) {
        if (!canAccessUser(request, userId)) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized profile update."));
        }
        return userRepository.findById(userId).map(u -> {
            if (payload.containsKey("phone")) u.setPhone(String.valueOf(payload.get("phone")).trim());
            if (payload.containsKey("zone")) u.setDeliveryZone(String.valueOf(payload.get("zone")).trim());
            if (payload.containsKey("address")) u.setDeliveryAddress(String.valueOf(payload.get("address")).trim());
            if (payload.containsKey("paymentMethod")) u.setDefaultPaymentMethod(String.valueOf(payload.get("paymentMethod")).trim());
            if (payload.containsKey("mpesaNumber")) u.setMpesaNumber(String.valueOf(payload.get("mpesaNumber")).trim());
            if (payload.containsKey("visaLast4")) u.setVisaLast4(String.valueOf(payload.get("visaLast4")).trim());
            if (payload.containsKey("city")) u.setCity(String.valueOf(payload.get("city")).trim());
            if (payload.containsKey("preferredCategory")) u.setPreferredCategory(String.valueOf(payload.get("preferredCategory")).trim());
            userRepository.save(u);
            return ResponseEntity.ok(Map.of("saved", true));
        }).orElse(ResponseEntity.notFound().build());
    }

    private String parseNutritionText(Object raw, String fallback) {
        if (raw == null) return fallback;
        String val = String.valueOf(raw).trim();
        return val.isBlank() ? fallback : val;
    }
}


