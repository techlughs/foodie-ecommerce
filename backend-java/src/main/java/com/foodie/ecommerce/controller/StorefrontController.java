package com.foodie.ecommerce.controller;

import com.foodie.ecommerce.config.AdminAuthInterceptor;
import com.foodie.ecommerce.dto.RecommendationResponse;
import com.foodie.ecommerce.model.Order;
import com.foodie.ecommerce.model.Product;
import com.foodie.ecommerce.model.User;
import com.foodie.ecommerce.repository.ClickstreamRepository;
import com.foodie.ecommerce.repository.OrderRepository;
import com.foodie.ecommerce.repository.ProductRepository;
import com.foodie.ecommerce.repository.UserRepository;
import com.foodie.ecommerce.service.AdminAnalyticsService;
import com.foodie.ecommerce.service.AiIntegrationService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Controller
public class StorefrontController {

    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final ClickstreamRepository clickstreamRepository;
    private final AiIntegrationService aiIntegrationService;
    private final AdminAnalyticsService adminAnalyticsService;
    private final AdminAuthInterceptor adminAuthInterceptor;

    public StorefrontController(ProductRepository productRepository,
                                UserRepository userRepository,
                                OrderRepository orderRepository,
                                ClickstreamRepository clickstreamRepository,
                                AiIntegrationService aiIntegrationService,
                                AdminAnalyticsService adminAnalyticsService,
                                AdminAuthInterceptor adminAuthInterceptor) {
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.orderRepository = orderRepository;
        this.clickstreamRepository = clickstreamRepository;
        this.aiIntegrationService = aiIntegrationService;
        this.adminAnalyticsService = adminAnalyticsService;
        this.adminAuthInterceptor = adminAuthInterceptor;
    }

    @GetMapping("/")
    public String welcome() {
        return "redirect:/store";
    }

    @GetMapping("/logout")
    public String rootLogout(HttpSession session, HttpServletResponse response) {
        session.invalidate();
        Cookie cookie = new Cookie("FOODIE_UID", "");
        cookie.setPath("/");
        cookie.setHttpOnly(true);
        cookie.setMaxAge(0);
        response.addCookie(cookie);
        return "redirect:/store";
    }

    @GetMapping("/store")
    public String home(@RequestParam(required = false) Long userId,
                       HttpServletRequest request,
                       Model model) {
        User loggedIn = adminAuthInterceptor.resolveAuthenticatedUser(request);
        if (adminAnalyticsService.isAdmin(loggedIn)) {
            return "redirect:/admin/churn";
        }
        Long activeId = (loggedIn != null) ? loggedIn.getId() : (userId != null ? userId : 0L);

        List<Product> allProducts = productRepository.findAll();
        List<User> allUsers = userRepository.findAll();
        User activeUser = (activeId > 0L)
                ? userRepository.findById(activeId).orElse(new User(activeId, "Guest Foodie", "guest@foodie.co.ke", "", "ROLE_CUSTOMER", null, null))
                : new User(0L, "Guest Foodie", "guest@foodie.co.ke", "", "ROLE_CUSTOMER", null, null);

        RecommendationResponse aiRecs = aiIntegrationService.getRecommendations(activeId > 0L ? activeId : 1L, 3);
        Set<String> recNames = (aiRecs != null && aiRecs.getRecommendedItems() != null)
                ? Set.copyOf(aiRecs.getRecommendedItems())
                : Set.of();

        List<Product> recommendedProducts = allProducts.stream()
                .filter(p -> recNames.contains(p.getName()))
                .collect(Collectors.toList());

        if (recommendedProducts.isEmpty()) {
            recommendedProducts = allProducts.stream().limit(3).collect(Collectors.toList());
        }

        List<String> categories = allProducts.stream()
                .map(Product::getCategory)
                .distinct()
                .collect(Collectors.toList());

        List<Order> userOrders = (activeId > 0L) ? orderRepository.findByUserIdOrderByCreatedAtDesc(activeId) : List.of();
        long clickCount = (activeId > 0L) ? clickstreamRepository.countByUserId(activeId) : 0L;

        model.addAttribute("userId", activeId);
        model.addAttribute("activeUser", activeUser);
        model.addAttribute("activeRetentionOffer", activeUser.getActiveRetentionOffer() != null ? activeUser.getActiveRetentionOffer() : "");
        model.addAttribute("loggedInUser", loggedIn);
        model.addAttribute("allUsers", allUsers);
        model.addAttribute("products", allProducts);
        model.addAttribute("recommendedProducts", recommendedProducts);
        model.addAttribute("categories", categories);
        model.addAttribute("orderCount", userOrders.size());
        model.addAttribute("clickCount", clickCount);
        return "index";
    }

    @GetMapping("/admin/churn")
    public String adminPortal(Model model) {
        model.addAllAttributes(adminAnalyticsService.buildAdminDashboardSnapshot());
        model.addAttribute("modelMetrics", aiIntegrationService.getModelMetrics());
        model.addAttribute("mlOnline", aiIntegrationService.isMlServiceOnline());
        return "admin";
    }
}