package com.travelagent.app.security;

import com.travelagent.app.repositories.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;
    private final UserRepository userRepository;
    private final TokenRevocation tokenRevocation;

    public JwtAuthenticationFilter(JwtUtil jwtUtil, UserRepository userRepository, TokenRevocation tokenRevocation) {
        this.jwtUtil = jwtUtil;
        this.userRepository = userRepository;
        this.tokenRevocation = tokenRevocation;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");

        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            chain.doFilter(request, response);
            return;
        }

        String token = authHeader.substring(7);
        String username = jwtUtil.extractUsername(token);

        // A token that was logged out is treated as signed out until it would have expired
        if (username != null && tokenRevocation.isRevoked(token)) {
            chain.doFilter(request, response);
            return;
        }

        if (username != null && SecurityContextHolder.getContext().getAuthentication() == null) {
            com.travelagent.app.models.User user = userRepository.findByUsername(username).orElse(null);

            // Deactivated accounts, and accounts whose password was reset (they must choose a new
            // one first), are treated as signed out, even with a token that hasn't expired
            if (user == null || !user.isEnabled() || Boolean.TRUE.equals(user.getMustChangePassword())) {
                chain.doFilter(request, response);
                return;
            }

            UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(user, null,
                    user.getAuthorities());

            SecurityContextHolder.getContext().setAuthentication(authToken);
        }

        chain.doFilter(request, response);
    }

}
