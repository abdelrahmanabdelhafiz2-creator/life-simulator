package com.novaris.lifesimulator.config;

import java.util.List;
import java.util.function.Supplier;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.RegisterSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.novaris.lifesimulator.security.UserDetailsServiceImpl;
import com.novaris.lifesimulator.service.AuditLogService;

@Configuration
public class SecurityConfig {

	private final AuditLogService auditLogService;

	/** Extra browser origins (comma separated, exact origins) added to the local development list. Empty by default. */
	@org.springframework.beans.factory.annotation.Value("${lifesimulator.cors.allowed-origins:}")
	private String extraAllowedOrigins;

	public SecurityConfig(AuditLogService auditLogService) {
		this.auditLogService = auditLogService;
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	@Bean
	DaoAuthenticationProvider authenticationProvider(UserDetailsServiceImpl userDetailsService,
			PasswordEncoder passwordEncoder) {
		DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
		provider.setPasswordEncoder(passwordEncoder);
		return provider;
	}

	@Bean
	AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception {
		return configuration.getAuthenticationManager();
	}

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
		http
				.cors(cors -> cors.configurationSource(corsConfigurationSource()))
				.csrf(csrf -> csrf
						.csrfTokenRepository(csrfTokenRepository())
						.csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler()))
				.securityContext(context -> context
						.securityContextRepository(securityContextRepository()))
				.sessionManagement(session -> session
						.sessionAuthenticationStrategy(sessionAuthenticationStrategy(sessionRegistry()))
						.sessionConcurrency(concurrency -> concurrency
								.sessionRegistry(sessionRegistry())
								.maximumSessions(-1)
								.expiredSessionStrategy(event -> {
									HttpServletResponse response = event.getResponse();
									response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
									response.setContentType(MediaType.APPLICATION_JSON_VALUE);
									response.getWriter().write(
											"{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,\"detail\":\"Session has expired due to password change or timeout.\",\"code\":\"SESSION_EXPIRED\"}");
								})))
				.authorizeHttpRequests(auth -> auth
						.requestMatchers("/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/csrf",
								"/api/v1/auth/recovery/**", "/actuator/health", "/actuator/health/**", "/actuator/info")
						.permitAll()
						.anyRequest().authenticated())
				.exceptionHandling(exception -> exception
						.authenticationEntryPoint((request, response, ignored) -> {
							response.setStatus(401);
							response.setContentType(MediaType.APPLICATION_JSON_VALUE);
							response.getWriter().write(
									"{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,\"detail\":\"Authentication is required.\",\"code\":\"UNAUTHORIZED\"}");
						})
						.accessDeniedHandler((request, response, ignored) -> {
							response.setStatus(403);
							response.setContentType(MediaType.APPLICATION_JSON_VALUE);
							response.getWriter().write(
									"{\"type\":\"about:blank\",\"title\":\"Forbidden\",\"status\":403,\"detail\":\"Access denied.\",\"code\":\"FORBIDDEN\"}");
						}))
				.logout(logout -> logout
						.logoutUrl("/api/v1/auth/logout")
						.invalidateHttpSession(true)
						.clearAuthentication(true)
						.deleteCookies("JSESSIONID")
						.logoutSuccessHandler((request, response, authentication) -> {
							if (authentication != null) {
								auditLogService.createForAuthentication("USER_LOGOUT", authentication);
							}
							SecurityContextHolder.clearContext();
							response.setStatus(204);
						}))
				.formLogin(form -> form.disable())
				.httpBasic(basic -> basic.disable());
		return http.build();
	}

	@Bean
	SecurityContextRepository securityContextRepository() {
		return new HttpSessionSecurityContextRepository();
	}

	@Bean
	SessionRegistry sessionRegistry() {
		return new SessionRegistryImpl();
	}

	@Bean
	HttpSessionEventPublisher httpSessionEventPublisher() {
		return new HttpSessionEventPublisher();
	}

	@Bean
	SessionAuthenticationStrategy sessionAuthenticationStrategy(SessionRegistry sessionRegistry) {
		return new CompositeSessionAuthenticationStrategy(List.of(
				new ChangeSessionIdAuthenticationStrategy(),
				new RegisterSessionAuthenticationStrategy(sessionRegistry)));
	}

	@Bean
	CookieCsrfTokenRepository csrfTokenRepository() {
		CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
		repository.setCookiePath("/");
		return repository;
	}

	private static final class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

		private final CsrfTokenRequestHandler plain = new CsrfTokenRequestAttributeHandler();
		private final CsrfTokenRequestHandler xor = new XorCsrfTokenRequestAttributeHandler();

		@Override
		public void handle(jakarta.servlet.http.HttpServletRequest request,
				jakarta.servlet.http.HttpServletResponse response, Supplier<CsrfToken> csrfToken) {
			csrfToken.get();
			xor.handle(request, response, csrfToken);
		}

		@Override
		public String resolveCsrfTokenValue(jakarta.servlet.http.HttpServletRequest request, CsrfToken csrfToken) {
			String headerValue = request.getHeader(csrfToken.getHeaderName());
			return (headerValue != null && !headerValue.isBlank() ? plain : xor)
					.resolveCsrfTokenValue(request, csrfToken);
		}
	}

	@Bean
	CorsConfigurationSource corsConfigurationSource() {
		CorsConfiguration configuration = new CorsConfiguration();
		List<String> origins = new java.util.ArrayList<>(List.of(
				"http://localhost:5500", "http://127.0.0.1:5500",
				"http://localhost:5173", "http://127.0.0.1:5173",
				"http://localhost:8443", "http://127.0.0.1:8443",
				"http://localhost:3000", "http://127.0.0.1:3000"));
		if (extraAllowedOrigins != null) {
			for (String origin : extraAllowedOrigins.split(",")) {
				String o = origin.trim();
				// No wildcard: credentials are allowed, so every extra origin must be named exactly.
				if (!o.isEmpty() && !o.contains("*") && !origins.contains(o)) {
					origins.add(o);
				}
			}
		}
		configuration.setAllowedOrigins(origins);
		configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
		configuration.setAllowedHeaders(List.of("Content-Type", "X-Requested-With", "X-XSRF-TOKEN", "X-Request-Id"));
		configuration.setExposedHeaders(List.of("X-XSRF-TOKEN", "X-Request-Id"));
		configuration.setAllowCredentials(true);
		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/**", configuration);
		return source;
	}
}
