package io.opencelium.core.auth.session;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.List;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.session.DisableEncodeUrlFilter;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatchers;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.auth.OpenPath;
import io.opencelium.core.auth.UploadEndpoint;
import io.opencelium.core.authz.ResourceAccessDeniedException;

@Configuration(proxyBeanMethods = false)
class FilterChainConfig {

	/** The error page of Spring Boot: an error of an open endpoint must reach it without a login. */
	private static final String ERROR_PATH = "/error";

	static final List<String> LOGIN_CODE_CHAIN_PATHS = List.of(SessionController.LOGIN_CODE_PATH);

	static final List<String> REFRESH_CHAIN_PATHS = List.of(SessionController.REFRESH_PATH,
			SessionController.LOGOUT_PATH);

	private static final String MULTIPART_PREFIX = "multipart/";

	@Bean
	@Order(Ordered.LOWEST_PRECEDENCE - 2)
	@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
	SecurityFilterChain loginCodeSecurityFilterChain(HttpSecurity http, SessionAuthentication tokens,
			JsonMapper jsonMapper, ObjectProvider<UploadEndpoint> uploadEndpoints) throws Exception {
		var authentication = new ProviderManager(tokens.loginCodes());
		// The session service reads the login code from the credentials of the login; in the refresh chain, the refresh
		// token.
		authentication.setEraseCredentialsAfterAuthentication(false);
		var bearerTokenFilter = new BearerTokenAuthenticationFilter(authentication);
		bearerTokenFilter.setAuthenticationEntryPoint(FilterChainConfig::refuse);
		return http.securityMatcher(LOGIN_CODE_CHAIN_PATHS.toArray(String[]::new))
				.authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
				.addFilterBefore(multipartRefusal(uploadEndpoints, problemMapper(jsonMapper)),
						DisableEncodeUrlFilter.class)
				.addFilter(bearerTokenFilter)
				.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(FilterChainConfig::refuse))
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.csrf(AbstractHttpConfigurer::disable).logout(AbstractHttpConfigurer::disable).build();
	}

	@Bean
	@Order(Ordered.LOWEST_PRECEDENCE - 1)
	@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
	SecurityFilterChain refreshSecurityFilterChain(HttpSecurity http, SessionAuthentication tokens,
			JsonMapper jsonMapper, ObjectProvider<UploadEndpoint> uploadEndpoints) throws Exception {
		var authentication = new ProviderManager(tokens.refreshTokens());
		authentication.setEraseCredentialsAfterAuthentication(false);
		var bearerTokenFilter = new BearerTokenAuthenticationFilter(authentication);
		bearerTokenFilter.setAuthenticationEntryPoint(FilterChainConfig::refuse);
		return http.securityMatcher(REFRESH_CHAIN_PATHS.toArray(String[]::new))
				.authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
				.addFilterBefore(multipartRefusal(uploadEndpoints, problemMapper(jsonMapper)),
						DisableEncodeUrlFilter.class)
				.addFilter(bearerTokenFilter)
				.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(FilterChainConfig::refuse))
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.csrf(AbstractHttpConfigurer::disable).logout(AbstractHttpConfigurer::disable).build();
	}

	/**
	 * No chain needs a CSRF token, because core has no cookie: the token of a request is always in a header that the
	 * browser does not add by itself.
	 */
	@Bean
	@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
	SecurityFilterChain mainSecurityFilterChain(HttpSecurity http, SessionAuthentication tokens,
			ActiveUserCheck activeUser, JsonMapper jsonMapper, List<OpenEndpoint> openEndpoints,
			ObjectProvider<OpenPath> openPaths, ObjectProvider<UploadEndpoint> uploadEndpoints) throws Exception {
		RequestMatcher openEndpoint = RequestMatchers.anyOf(openEndpoints.stream()
			.map(endpoint -> matcher(endpoint.method(), endpoint.path()))
			.toArray(RequestMatcher[]::new));
		RequestMatcher openPath = RequestMatchers.anyOf(openPaths.stream()
			.map(open -> PathPatternRequestMatcher.withDefaults().matcher(open.path()))
			.toArray(RequestMatcher[]::new));
		RequestMatcher open = RequestMatchers.anyOf(openEndpoint, openPath);
		var headerTokens = new DefaultBearerTokenResolver();
		var bearerTokens = new BearerTokenAuthenticationConverter();
		// An open endpoint ignores a bearer token, so that an old session JWT in the header of the HTTP client does not
		// stop a new login.
		bearerTokens.setBearerTokenResolver(request -> open.matches(request) ? null : headerTokens.resolve(request));
		// Not the resource-server configurer of Spring Security: it would also open an endpoint with the metadata of
		// the resource.
		var bearerTokenFilter = new BearerTokenAuthenticationFilter(new ProviderManager(tokens.sessionJwts()),
				bearerTokens);
		bearerTokenFilter.setAuthenticationEntryPoint(FilterChainConfig::refuse);
		JsonMapper problems = problemMapper(jsonMapper);
		return http
				.authorizeHttpRequests(requests -> requests.requestMatchers(open).permitAll()
						.requestMatchers(ERROR_PATH).permitAll().anyRequest().access(activeUser))
				.addFilterBefore(multipartRefusal(uploadEndpoints, problems), DisableEncodeUrlFilter.class)
				.addFilterBefore(bodyLimit(openEndpoint, problems), DisableEncodeUrlFilter.class)
				.addFilter(bearerTokenFilter)
				.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(FilterChainConfig::refuse)
					.accessDeniedHandler(denial(problems)))
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.csrf(AbstractHttpConfigurer::disable).logout(AbstractHttpConfigurer::disable).build();
	}

	private static AccessDeniedHandler denial(JsonMapper problems) {
		return (request, response, refusal) -> {
			ProblemDetail problem = AuthError.ACCESS_DENIED.problem();
			if (refusal instanceof ResourceAccessDeniedException refused && !refused.keys().isEmpty()) {
				problem.setProperty(AuthError.KEYS_FIELD, refused.keys());
			}
			writeProblem(problems, problem, request, response);
		};
	}

	/**
	 * The first filter of each chain: the first read of a parameter, also by Spring, makes the servlet container keep
	 * the whole multipart body in memory. This filter must read no parameter, no part and no body.
	 */
	private static Filter multipartRefusal(ObjectProvider<UploadEndpoint> uploadEndpoints, JsonMapper problems) {
		List<RequestMatcher> uploads = uploadEndpoints.stream()
			.map(endpoint -> matcher(endpoint.method(), endpoint.path()))
			.toList();
		return (request, response, chain) -> {
			HttpServletRequest httpRequest = (HttpServletRequest) request;
			// After a failed upload, the servlet container sends the request to the error page, and the client must get
			// the status code of the failure. The error page reads no parameter, as long as no property
			// spring.web.error.include-* has the value on-param.
			if (httpRequest.getDispatcherType() != DispatcherType.ERROR && isMultipart(httpRequest)
					&& uploads.stream().noneMatch(upload -> upload.matches(httpRequest))) {
				// Without the path of the request: it can hold a secret, also when an incorrect link is no open path.
				writeProblem(problems, AuthError.UNSUPPORTED_MEDIA_TYPE.problem(), (HttpServletResponse) response);
			}
			else {
				chain.doFilter(request, response);
			}
		};
	}

	/** The value of a header that a client folds into 2 lines can start with a space. */
	private static boolean isMultipart(HttpServletRequest request) {
		String mediaType = request.getContentType();
		return mediaType != null && StringUtils.startsWithIgnoreCase(mediaType.strip(), MULTIPART_PREFIX);
	}

	private static RequestMatcher matcher(HttpMethod method, String path) {
		return PathPatternRequestMatcher.withDefaults().matcher(method, path);
	}

	/**
	 * An open endpoint reads its whole body into memory, so without this limit a caller without a token could make core
	 * read a body of any size.
	 */
	private static Filter bodyLimit(RequestMatcher open, JsonMapper problems) {
		return (request, response, chain) -> {
			HttpServletRequest httpRequest = (HttpServletRequest) request;
			if (!open.matches(httpRequest)) {
				chain.doFilter(request, response);
				return;
			}
			long length = httpRequest.getContentLengthLong();
			if (length > AuthError.MAX_BODY_BYTES) {
				writeProblem(problems, AuthError.BODY_TOO_LARGE, httpRequest, (HttpServletResponse) response);
				return;
			}
			// The servlet container gives no byte after a known length.
			if (length >= 0) {
				chain.doFilter(request, response);
				return;
			}
			byte[] body = new byte[AuthError.MAX_BODY_BYTES + 1];
			try {
				int read = httpRequest.getInputStream().readNBytes(body, 0, body.length);
				if (read > AuthError.MAX_BODY_BYTES) {
					writeProblem(problems, AuthError.BODY_TOO_LARGE, httpRequest, (HttpServletResponse) response);
					return;
				}
				chain.doFilter(new ReadBodyRequest(httpRequest, body, read), response);
			}
			finally {
				// The body of a login holds a password.
				Arrays.fill(body, (byte) 0);
			}
		};
	}

	/**
	 * The mix-in of Spring MVC writes the error code as a field of its own, as in the errors that an endpoint writes.
	 */
	private static JsonMapper problemMapper(JsonMapper jsonMapper) {
		return jsonMapper.rebuild().addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class).build();
	}

	private static void writeProblem(JsonMapper problems, AuthError error, HttpServletRequest request,
			HttpServletResponse response) throws IOException {
		writeProblem(problems, error.problem(), request, response);
	}

	private static void writeProblem(JsonMapper problems, ProblemDetail problem, HttpServletRequest request,
			HttpServletResponse response) throws IOException {
		problem.setInstance(URI.create(request.getRequestURI()));
		writeProblem(problems, problem, response);
	}

	private static void writeProblem(JsonMapper problems, ProblemDetail problem, HttpServletResponse response)
			throws IOException {
		response.setStatus(problem.getStatus());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		problems.writeValue(response.getOutputStream(), problem);
	}

	/**
	 * Not the entry point of Spring Security: its header also names an address with the metadata of the resource, and
	 * core has none.
	 */
	private static void refuse(HttpServletRequest request, HttpServletResponse response,
			AuthenticationException refusal) {
		String challenge = refusal instanceof OAuth2AuthenticationException token
				? "Bearer error=\"" + token.getError().getErrorCode() + "\"" : "Bearer";
		response.addHeader(HttpHeaders.WWW_AUTHENTICATE, challenge);
		response.setStatus(HttpStatus.UNAUTHORIZED.value());
	}

}
