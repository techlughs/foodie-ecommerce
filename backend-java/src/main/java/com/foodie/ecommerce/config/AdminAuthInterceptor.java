package com.foodie.ecommerce.config;

import com.foodie.ecommerce.model.User;
import com.foodie.ecommerce.repository.UserRepository;
import com.foodie.ecommerce.service.AdminAnalyticsService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class AdminAuthInterceptor implements HandlerInterceptor {

    public static final String REQUEST_USER_ATTR = "authenticatedUser";

    private final UserRepository userRepository;
    private final AdminAnalyticsService adminAnalyticsService;

    public AdminAuthInterceptor(UserRepository userRepository,
                                AdminAnalyticsService adminAnalyticsService) {
        this.userRepository = userRepository;
        this.adminAnalyticsService = adminAnalyticsService;
    }

    public User resolveAuthenticatedUser(HttpServletRequest request) {
        Object existing = request.getAttribute(REQUEST_USER_ATTR);
        if (existing instanceof User u) {
            return u;
        }

        HttpSession session = request.getSession(false);
        if (session != null) {
            Object sessionUser = session.getAttribute("loggedInUser");
            if (sessionUser instanceof User u) {
                User fresh = userRepository.findById(u.getId()).orElse(u);
                request.setAttribute(REQUEST_USER_ATTR, fresh);
                return fresh;
            }
        }

        if (request.getCookies() != null) {
            for (Cookie c : request.getCookies()) {
                if ("FOODIE_UID".equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                    try {
                        Long uid = Long.parseLong(c.getValue().trim());
                        User found = userRepository.findById(uid).orElse(null);
                        if (found != null) {
                            request.getSession(true).setAttribute("loggedInUser", found);
                            request.setAttribute(REQUEST_USER_ATTR, found);
                            return found;
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return null;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        User user = resolveAuthenticatedUser(request);
        if (adminAnalyticsService.isAdmin(user)) {
            return true;
        }

        String uri = request.getRequestURI();
        if (uri != null && uri.startsWith("/api/")) {
            response.setStatus(user == null ? HttpServletResponse.SC_UNAUTHORIZED : HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Administrator authentication required.\"}");
            return false;
        }

        response.sendRedirect("/store?adminLogin=1");
        return false;
    }
}