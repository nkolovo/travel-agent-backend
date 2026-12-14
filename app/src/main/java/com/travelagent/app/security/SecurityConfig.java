package com.travelagent.app.security;

import com.travelagent.app.repositories.UserRepository;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class SecurityConfig implements WebMvcConfigurer {

    private final JwtUtil jwtUtil;
    private final UserRepository userRepository;
    private final TokenRevocation tokenRevocation;

    public SecurityConfig(JwtUtil jwtUtil, UserRepository userRepository, TokenRevocation tokenRevocation) {
        this.jwtUtil = jwtUtil;
        this.userRepository = userRepository;
        this.tokenRevocation = tokenRevocation;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authConfig) throws Exception {
        return authConfig.getAuthenticationManager();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth
                        .shouldFilterAllDispatcherTypes(false) // Don't re-authorize on async/error dispatches
                        .requestMatchers(HttpMethod.OPTIONS, "/api/**").permitAll()
                        // change-password checks the current (temporary) password itself
                        .requestMatchers("/api/auth/login", "/api/auth/logout", "/api/auth/change-password").permitAll()
                        // Everything else under /api/auth creates, changes or deletes accounts.
                        // AuthController narrows this further (which accounts and roles).
                        .requestMatchers("/api/auth/**").hasAnyAuthority(Roles.MANAGER, Roles.DEVELOPER)
                        .requestMatchers("/error").permitAll() // Allow error page (for async responses)
                        .requestMatchers("/api/itineraries/share/**").permitAll() // Public shareable links
                        .requestMatchers("/api/users/me").authenticated()
                        .requestMatchers("/api/users/**").hasAnyAuthority(Roles.MANAGER, Roles.DEVELOPER)
                        .requestMatchers("/api/clients/**", "/api/itineraries/**", "/api/dates/**", "/api/items/**",
                                "/api/date-items/**", "/api/suppliers/**", "/api/image/**", "/api/pdf/**")
                        // Planners are limited to their own itineraries by AccessGuard in the controllers
                        .hasAnyAuthority(Roles.PLANNER, Roles.MANAGER, Roles.DEVELOPER)
                        .anyRequest().authenticated())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new JwtAuthenticationFilter(jwtUtil, userRepository, tokenRevocation),
                        UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
