package com.foodie.ecommerce.service;

import com.foodie.ecommerce.dto.ChurnPredictionResponse;
import com.foodie.ecommerce.model.ClickstreamLog;
import com.foodie.ecommerce.model.Order;
import com.foodie.ecommerce.model.Product;
import com.foodie.ecommerce.model.User;
import com.foodie.ecommerce.repository.ClickstreamRepository;
import com.foodie.ecommerce.repository.OrderRepository;
import com.foodie.ecommerce.repository.ProductRepository;
import com.foodie.ecommerce.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class AdminAnalyticsService {

    private final UserRepository userRepository;
    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    private final ClickstreamRepository clickstreamRepository;
    private final AiIntegrationService aiIntegrationService;

    public AdminAnalyticsService(UserRepository userRepository,
                                 ProductRepository productRepository,
                                 OrderRepository orderRepository,
                                 ClickstreamRepository clickstreamRepository,
                                 AiIntegrationService aiIntegrationService) {
        this.userRepository = userRepository;
        this.productRepository = productRepository;
        this.orderRepository = orderRepository;
        this.clickstreamRepository = clickstreamRepository;
        this.aiIntegrationService = aiIntegrationService;
    }

    public boolean isAdmin(User user) {
        if (user == null || user.getRole() == null) {
            return false;
        }
        String role = user.getRole().trim().toUpperCase();
        return "ROLE_ADMIN".equals(role) || "ADMIN".equals(role);
    }

    public Map<String, Object> buildAdminDashboardSnapshot() {
        List<User> allUsers = userRepository.findAll();
        Set<Long> adminIds = allUsers.stream()
                .filter(this::isAdmin)
                .map(User::getId)
                .collect(Collectors.toSet());

        List<User> customers = allUsers.stream()
                .filter(u -> !isAdmin(u))
                .toList();

        List<Product> products = productRepository.findAll();

        List<Order> customerOrders = orderRepository.findAll().stream()
                .filter(o -> o.getUserId() != null && !adminIds.contains(o.getUserId()))
                .sorted((a, b) -> Long.compare(b.getId(), a.getId()))
                .toList();

        var churnRows = new ArrayList<>();
        long highRiskCount = 0;
        LocalDateTime now = LocalDateTime.now();

        for (User customer : customers) {
            Long uid = customer.getId();
            List<Order> userHistory = customerOrders.stream()
                    .filter(o -> uid.equals(o.getUserId()))
                    .toList();

            int totalOrders = userHistory.size();
            int daysSinceLast = 0;
            int ordersLast30d = 0;
            double avgOrderValue = 0.0;

            if (totalOrders > 0) {
                LocalDateTime latestOrderAt = userHistory.stream()
                        .map(Order::getCreatedAt)
                        .filter(Objects::nonNull)
                        .max(LocalDateTime::compareTo)
                        .orElse(now);
                daysSinceLast = (int) Math.max(0, ChronoUnit.DAYS.between(latestOrderAt, now));

                LocalDateTime cutoff30d = now.minusDays(30);
                ordersLast30d = (int) userHistory.stream()
                        .filter(o -> o.getCreatedAt() == null || !o.getCreatedAt().isBefore(cutoff30d))
                        .count();

                double totalSpent = userHistory.stream()
                        .map(Order::getTotalAmount)
                        .filter(Objects::nonNull)
                        .mapToDouble(BigDecimal::doubleValue)
                        .sum();
                avgOrderValue = Math.round((totalSpent / totalOrders) * 100.0) / 100.0;
            }

            double abandonmentRate = totalOrders >= 3 ? 0.10 : (totalOrders == 0 ? 0.25 : 0.18);
            ChurnPredictionResponse pred = aiIntegrationService.getLiveChurnPrediction(
                    uid, totalOrders, daysSinceLast, ordersLast30d, avgOrderValue, abandonmentRate);

            double score = (pred != null && pred.getChurnRiskScore() != null) ? pred.getChurnRiskScore() : 0.14;
            String level = (pred != null && pred.getRiskLevel() != null) ? pred.getRiskLevel() : "Low";
            String action = (pred != null && pred.getRecommendedAction() != null)
                    ? pred.getRecommendedAction()
                    : "Standard loyalty points";

            if ("High".equalsIgnoreCase(level)) {
                highRiskCount++;
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("userId", uid);
            row.put("customerName", customer.getFullName());
            row.put("customerEmail", customer.getEmail());
            row.put("scorePercent", Math.round(score * 1000.0) / 10.0);
            row.put("riskLevel", level);
            row.put("recommendedAction", action);
            row.put("activeOffer", customer.getActiveRetentionOffer() != null ? customer.getActiveRetentionOffer() : "");
            churnRows.add(row);
        }

        BigDecimal totalRevenue = customerOrders.stream()
                .map(Order::getTotalAmount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal averageOrderValue = customerOrders.isEmpty()
                ? BigDecimal.ZERO
                : totalRevenue.divide(BigDecimal.valueOf(customerOrders.size()), 0, RoundingMode.HALF_UP);

        double overallChurnRate = churnRows.isEmpty()
                ? 0.0
                : Math.round((highRiskCount * 1000.0) / churnRows.size()) / 10.0;

        Map<String, Long> categoryCounts = products.stream()
                .collect(Collectors.groupingBy(Product::getCategory, LinkedHashMap::new, Collectors.counting()));

        Map<Long, String> userNames = new LinkedHashMap<>();
        for (User u : customers) {
            userNames.put(u.getId(), u.getFullName());
        }

        Map<String, String> dishNames = new LinkedHashMap<>();
        for (Product p : products) {
            dishNames.put(p.getId(), p.getName());
        }

        List<ClickstreamLog> customerLogs = clickstreamRepository.findTop20ByOrderByTimestampDesc().stream()
                .filter(log -> log.getUserId() != null && userNames.containsKey(log.getUserId()))
                .limit(10)
                .toList();

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("churnRows", churnRows);
        snapshot.put("products", products);
        snapshot.put("totalRevenue", totalRevenue);
        snapshot.put("averageOrderValue", averageOrderValue);
        snapshot.put("activeUsersCount", customers.size());
        snapshot.put("totalOrdersCount", customerOrders.size());
        snapshot.put("overallChurnRate", overallChurnRate);
        snapshot.put("catalogCount", products.size());
        snapshot.put("categoryLabels", new ArrayList<>(categoryCounts.keySet()));
        snapshot.put("categoryValues", new ArrayList<>(categoryCounts.values()));
        snapshot.put("allOrders", customerOrders);
        snapshot.put("userNames", userNames);
        snapshot.put("dishNames", dishNames);
        snapshot.put("recentLogs", customerLogs);
        return snapshot;
    }
}