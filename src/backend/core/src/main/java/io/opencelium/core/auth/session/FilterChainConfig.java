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
import io.opencelium.core.auth.UploadEndpoint;
import io.opencelium.core.authz.ResourceAccessDeniedException;

/**
 * The 3 security filter chains of core. The login-code chain accepts a request to the exchange endpoint only with a
 * valid login code; the refresh chain accepts a request to the refresh and logout endpoints only with a valid refresh
 * token; the main chain accepts each other request only with a valid session JWT. The decoder of each chain refuses a
 * token of the other types.
 */
@Configuration(proxyBeanMethods = false)
class FilterChainConfig {

	/** The error page of Spring Boot: an error of an open endpoint must reach it without a login. */
	private static final String ERROR_PATH = "/error";

	/** The paths of the login-code chain; the API documentation names the login code as their token. */
	static final List<String> LOGIN_CODE_CHAIN_PATHS = List.of(SessionController.LOGIN_CODE_PATH);

	/** The paths of the refresh chain; the API documentation names the refresh token as their token. */
	static final List<String> REFRESH_CHAIN_PATHS = List.of(SessionController.REFRESH_PATH,
			SessionController.LOGOUT_PATH);

	/** The start of each multipart media type, for example {@code multipart/form-data}. */
	private static final String MULTIPART_PREFIX = "multipart/";

	/**
	 * The login-code chain matches the exchange endpoint, with each method, and comes before the refresh chain and the
	 * main chain. Each request needs a valid login code as the bearer token, and no session JWT; without one it gets the
	 * answer of {@link #refuse}. The login of the request keeps the login code as its credentials, because the session
	 * service reads its code ID and the hash of its login verifier. The principal of the login code gives the tenant of
	 * the exchange, also in the cloud mode. The chain is stateless, as the other chains. It refuses a multipart request
	 * with {@link #multipartRefusal}.
	 */
	@Bean
	@Order(Ordered.LOWEST_PRECEDENCE - 2)
	@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
	SecurityFilterChain loginCodeSecurityFilterChain(HttpSecurity http, SessionAuthentication tokens,
			JsonMapper jsonMapper, ObjectProvider<UploadEndpoint> uploadEndpoints) throws Exception {
		var authentication = new ProviderManager(tokens.loginCodes());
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

	/**
	 * The refresh chain matches the refresh endpoint and the logout endpoint, with each method, and comes before the
	 * main chain. Each request needs a valid refresh token as the bearer token, and no session JWT; without one it
	 * gets the answer of {@link #refuse}. The login of the request keeps the refresh token as its credentials, because
	 * the session service reads its session ID and its token ID. The chain is stateless, as the main chain. It refuses a
	 * multipart request with {@link #multipartRefusal}.
	 */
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
	 * The main chain matches each request that no other chain matches, so it comes last. The endpoints that the parts
	 * of the authentication declare as an {@link OpenEndpoint} are open: the login, the end of a login with TOTP on,
	 * the login options, the start of an OIDC login and the answer of the IdP to it. They ignore a bearer token, so
	 * that an old session JWT in the header of the HTTP client does not stop a new login or the login page, and the
	 * browser that the IdP sends back needs none. Each other request needs a valid session JWT as the bearer token;
	 * without one it gets the answer of {@link #refuse}. The chain is stateless: no server session and no cookie, so it
	 * needs no CSRF token. Spring Security exists only in a web application, so a start without a web server has no
	 * chain.
	 * <p>
	 * A request that a permission rule of the access control refuses gets the answer of {@link #denial}: the rules run
	 * before the code of an endpoint, so the chain writes that response for each endpoint.
	 * <p>
	 * A multipart request to an endpoint that is no upload gets the answer of {@link #multipartRefusal}, from the first
	 * filter of the chain, also without a token.
	 * <p>
	 * A request to an open endpoint with a body above {@value AuthError#MAX_BODY_BYTES} bytes gets the answer of
	 * {@link #bodyLimit}, from the next filter. An open endpoint reads its whole body into memory, so without the limit a
	 * caller without a token could make core read a body of any size.
	 * <p>
	 * The chain adds the bearer-token filter of Spring Security itself. The resource-server configurer of Spring
	 * Security would also open an endpoint with the metadata of the resource, and core opens no endpoint that a
	 * feature does not declare.
	 */
	@Bean
	@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
	SecurityFilterChain mainSecurityFilterChain(HttpSecurity http, SessionAuthentication tokens,
			JsonMapper jsonMapper, List<OpenEndpoint> openEndpoints, ObjectProvider<UploadEndpoint> uploadEndpoints)
			throws Exception {
		RequestMatcher open = RequestMatchers.anyOf(openEndpoints.stream()
			.map(endpoint -> matcher(endpoint.method(), endpoint.path()))
			.toArray(RequestMatcher[]::new));
		var headerTokens = new DefaultBearerTokenResolver();
		var bearerTokens = new BearerTokenAuthenticationConverter();
		bearerTokens.setBearerTokenResolver(request -> open.matches(request) ? null : headerTokens.resolve(request));
		var bearerTokenFilter = new BearerTokenAuthenticationFilter(new ProviderManager(tokens.sessionJwts()),
				bearerTokens);
		bearerTokenFilter.setAuthenticationEntryPoint(FilterChainConfig::refuse);
		JsonMapper problems = problemMapper(jsonMapper);
		return http
				.authorizeHttpRequests(requests -> requests.requestMatchers(open).permitAll()
						.requestMatchers(ERROR_PATH).permitAll().anyRequest().authenticated())
				.addFilterBefore(multipartRefusal(uploadEndpoints, problems), DisableEncodeUrlFilter.class)
				.addFilterBefore(bodyLimit(open, problems), DisableEncodeUrlFilter.class)
				.addFilter(bearerTokenFilter)
				.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(FilterChainConfig::refuse)
					.accessDeniedHandler(denial(problems)))
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.csrf(AbstractHttpConfigurer::disable).logout(AbstractHttpConfigurer::disable).build();
	}

	/**
	 * The answer to a request that a permission rule refuses: the status code 403 and the error {@code access-denied}
	 * in the problem-details form, the same form as the errors that an endpoint writes. The refusal of a request on a
	 * list of resources names the refused keys, and the answer has them in the field {@code keys}.
	 */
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
	 * The filter that refuses a request with a {@code multipart/} media type to each endpoint that no feature declares as
	 * an {@link UploadEndpoint}, with the status code 415 and the error {@code unsupported-media-type} in the
	 * problem-details form. It is the first filter of each chain. The servlet container keeps a whole multipart body in
	 * memory when anything asks for a parameter or a part, and Spring asks for a parameter to find the endpoint of many
	 * requests. So a few requests without an upload could fill the memory of core.
	 * <p>
	 * The filter reads only the header of the media type and the method and the path of the request, and it never asks
	 * for a parameter, a part or the body. An upload goes on to the next filter, and the chain refuses it without a token
	 * before any read.
	 * <p>
	 * When an upload fails outside its endpoint, the servlet container sends the same request, with its media type, to
	 * the error page. The filter lets that dispatch pass, so that the client gets the status code of the failure. The
	 * error page reads no parameter, as long as no property {@code spring.web.error.include-*} has the value
	 * {@code on-param}.
	 */
	private static Filter multipartRefusal(ObjectProvider<UploadEndpoint> uploadEndpoints, JsonMapper problems) {
		List<RequestMatcher> uploads = uploadEndpoints.stream()
			.map(endpoint -> matcher(endpoint.method(), endpoint.path()))
			.toList();
		return (request, response, chain) -> {
			HttpServletRequest httpRequest = (HttpServletRequest) request;
			if (httpRequest.getDispatcherType() != DispatcherType.ERROR && isMultipart(httpRequest)
					&& uploads.stream().noneMatch(upload -> upload.matches(httpRequest))) {
				writeProblem(problems, AuthError.UNSUPPORTED_MEDIA_TYPE, httpRequest, (HttpServletResponse) response);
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
	 * The filter that refuses a request to an open endpoint whose body is above {@value AuthError#MAX_BODY_BYTES}
	 * bytes, with the status code 413 and the error {@code body-too-large} in the problem-details form.
	 * <ul>
	 * <li>A request whose header {@code Content-Length} is above the limit is refused before any byte of the body is
	 * read.</li>
	 * <li>A request without a known length, for example a body in chunks, is read up to 1 byte above the limit. A
	 * larger body is refused, and a smaller one goes on to the endpoint with the bytes that the filter read. The filter
	 * zeroes those bytes after the request, because a login body holds a password.</li>
	 * <li>A request with a known length up to the limit goes on unchanged: the servlet container gives no byte after
	 * that length.</li>
	 * </ul>
	 * A body in chunks that the servlet container cannot read, for example a broken chunk, gets the answer of the
	 * container to a bad request: the error of the read leaves the filter. A request to an endpoint that needs a session
	 * JWT goes on unchanged: the chain refuses it without a token before any read.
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
				Arrays.fill(body, (byte) 0);
			}
		};
	}

	/**
	 * The JSON mapper of the application with the mix-in that Spring MVC uses for a problem detail, so that the error
	 * code is a field of its own.
	 */
	private static JsonMapper problemMapper(JsonMapper jsonMapper) {
		return jsonMapper.rebuild().addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class).build();
	}

	/** Writes the error as the response; the path of the request is the instance of the problem detail. */
	private static void writeProblem(JsonMapper problems, AuthError error, HttpServletRequest request,
			HttpServletResponse response) throws IOException {
		writeProblem(problems, error.problem(), request, response);
	}

	/** Writes the problem detail as the response; the path of the request is its instance. */
	private static void writeProblem(JsonMapper problems, ProblemDetail problem, HttpServletRequest request,
			HttpServletResponse response) throws IOException {
		problem.setInstance(URI.create(request.getRequestURI()));
		response.setStatus(problem.getStatus());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		problems.writeValue(response.getOutputStream(), problem);
	}

	/**
	 * The answer to a request without a valid token: the status code 401, the header
	 * {@code WWW-Authenticate} with the scheme {@code Bearer}, and no body. For a refused token the header adds the
	 * error code of the bearer-token standard, for example {@code invalid_token}, without a description. Core
	 * publishes no metadata of the resource, so the header names none.
	 */
	private static void refuse(HttpServletRequest request, HttpServletResponse response,
			AuthenticationException refusal) {
		String challenge = refusal instanceof OAuth2AuthenticationException token
				? "Bearer error=\"" + token.getError().getErrorCode() + "\"" : "Bearer";
		response.addHeader(HttpHeaders.WWW_AUTHENTICATE, challenge);
		response.setStatus(HttpStatus.UNAUTHORIZED.value());
	}

}
