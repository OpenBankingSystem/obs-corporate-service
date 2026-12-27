package ua.obs.corporate.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import ua.obs.corporate.application.access.AccessIdentity;
import ua.obs.corporate.application.access.AccessAuthentication;
import ua.obs.corporate.application.exception.RequestFailure;
import ua.obs.corporate.audit.AuditContext;
import ua.obs.corporate.audit.AuditTrail;
import ua.obs.corporate.audit.CorporateAuditScope;
import ua.obs.corporate.web.audit.MutationRoutes;
import ua.obs.corporate.web.exception.FailureStatus;

@EnableMethodSecurity
@Configuration(proxyBeanMethods = false)
class CorporateHttpSecurity {
    @Bean
    SecurityFilterChain corporateHttpChain(HttpSecurity http, AccessAuthentication access, AuditTrail audit) throws Exception {
        return http.csrf(csrf -> csrf.disable()).cors(cors -> cors.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(c -> c.disable()).formLogin(c -> c.disable()).httpBasic(c -> c.disable()).logout(c -> c.disable())
                .headers(Customizer.withDefaults())
                .authorizeHttpRequests(r -> r.requestMatchers("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness").permitAll()
                        .requestMatchers("/api/web/v1/corporate/**", "/api/mobile/v1/corporate/**", "/api/bank/v1/corporate/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> error(res, 401, "AUTHENTICATION_REQUIRED"))
                        .accessDeniedHandler((req, res, ex) -> error(res, 403, "ACCESS_DENIED")))
                .addFilterBefore(new BearerAccessFilter(access, audit), AnonymousAuthenticationFilter.class).build();
    }

    static void error(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setHeader("Cache-Control", "no-store");
        if (status == 401) response.setHeader("WWW-Authenticate", "Bearer");
        response.getWriter().write("{\"code\":\"" + code + "\"}");
    }

    private static final class BearerAccessFilter extends OncePerRequestFilter {
        private final AccessAuthentication access;
        private final AuditTrail audit;

        BearerAccessFilter(AccessAuthentication access, AuditTrail audit) {
            this.access = access;
            this.audit = audit;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
            String path = request.getServletPath();
            boolean bank = path.startsWith("/api/bank/v1/corporate/");
            boolean client = path.startsWith("/api/web/v1/corporate/") || path.startsWith("/api/mobile/v1/corporate/");
            if (!bank && !client) {
                chain.doFilter(request, response);
                return;
            }
            response.setHeader("Cache-Control", "no-store");
            List<String> headers = Collections.list(request.getHeaders("Authorization"));
            if (headers.size() != 1 || !headers.getFirst().startsWith("Bearer ")) {
                recordDenial(request, "AUTHENTICATION_REQUIRED");
                error(response, 401, "AUTHENTICATION_REQUIRED");
                return;
            }
            String token = headers.getFirst().substring(7);
            if (token.isBlank() || token.length() > 8192 || token.chars().anyMatch(Character::isWhitespace)) {
                recordDenial(request, "INVALID_ACCESS_TOKEN");
                error(response, 401, "INVALID_ACCESS_TOKEN");
                return;
            }
            try {
                AccessIdentity identity = access.authenticate(bank ? AccessAuthentication.Realm.BANK : AccessAuthentication.Realm.CLIENT, token);
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(identity, null, List.of()));
                SecurityContextHolder.setContext(context);
            } catch (RequestFailure failure) {
                recordDenial(request, failure.code());
                error(response, FailureStatus.of(failure), failure.code());
                return;
            }
            try {
                chain.doFilter(request, response);
            } finally {
                SecurityContextHolder.clearContext();
            }
        }

        private void recordDenial(HttpServletRequest request, String reason) {
            MutationRoutes.Route route = MutationRoutes.route(request);
            if (route != null) try {
                audit.failure(AuditContext.anonymous(route.channel()), route.change().auditAction(), route.change().auditOperation(),
                        null, null, reason, true);
                request.setAttribute(CorporateAuditScope.FAILURE_RECORDED, true);
            } catch (RuntimeException failure) {
                LoggerFactory.getLogger(CorporateHttpSecurity.class)
                        .error("Corporate authentication refusal audit unavailable: {}", failure.getClass().getSimpleName());
            }
        }
    }
}
