package com.hiking.gymsaas.config;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Profile("!bootstrap")
@Order(-110)
final class ReadinessFilter extends OncePerRequestFilter {
    private final SchemaBootstrap db;
    ReadinessFilter(SchemaBootstrap db) { this.db = db; }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        String path = request.getServletPath();
        boolean status = "/ready".equals(path);
        String state = db.status();
        if (status || (!"READY".equals(state) && (path.startsWith("/app/") || path.startsWith("/admin/")))) {
            response.setStatus("READY".equals(state) ? 200 : 503);
            response.setContentType("application/json");
            response.setHeader("Cache-Control", "no-store");
            response.getWriter().write("{\"status\":\"" + state + "\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
