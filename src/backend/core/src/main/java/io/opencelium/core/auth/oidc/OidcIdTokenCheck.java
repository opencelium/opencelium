package io.opencelium.core.auth.oidc;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.RequestEntity;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import org.springframework.security.oauth2.core.oidc.StandardClaimNames;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.user.OidcIdentity;

final class OidcIdTokenCheck {

	static final int MAX_ANSWER_BYTES = 256 * 1024;

	private static final String HTTPS = "https";

	private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.build();

	private final RestTemplate calls;

	private final Clock clock;

	OidcIdTokenCheck(ClientHttpRequestFactory requestFactory, Clock clock) {
		this.calls = new RestTemplate(requestFactory);
		this.calls.setInterceptors(List.of(OidcIdTokenCheck::limitedCall));
		this.clock = clock;
	}

	OidcIdentity exchange(OidcTokenRequest request, String code, byte[] clientSecret) {
		return exchange(request, code, clientSecret, null).identity();
	}

	CheckedIdToken exchange(OidcTokenRequest request, String code, byte[] clientSecret, String groupClaim) {
		OidcDiscoveryDocument document = request.document();
		requireHttps(request.providerId(), document.tokenEndpoint(), "the token endpoint has no HTTPS");
		requireHttps(request.providerId(), document.jwksUri(), "the address of the public keys has no HTTPS");
		String idToken = requestIdToken(request, code, clientSecret);
		Jwt checked = check(request, idToken);
		String subject = checked.getSubject();
		if (subject == null || subject.isBlank()) {
			throw new InvalidIdTokenException(request.providerId(), "the ID token has no subject");
		}
		Map<String, Object> claims = checked.getClaims();
		String email = claims.get(StandardClaimNames.EMAIL) instanceof String text ? text : null;
		boolean emailVerified = Boolean.TRUE.equals(claims.get(StandardClaimNames.EMAIL_VERIFIED));
		return new CheckedIdToken(new OidcIdentity(document.issuer(), subject, email, emailVerified),
				groupsOf(claims, groupClaim));
	}

	/**
	 * A list that has an item that is not a text gives no group: a list that is only partly valid is no proof of the
	 * groups of the person.
	 */
	private static List<String> groupsOf(Map<String, Object> claims, String groupClaim) {
		Object claim = groupClaim == null ? null : claims.get(groupClaim);
		if (claim instanceof String group) {
			return List.of(group);
		}
		if (claim instanceof List<?> items && items.stream().allMatch(String.class::isInstance)) {
			return items.stream().map(String.class::cast).toList();
		}
		return List.of();
	}

	private static void requireHttps(String providerId, URI address, String reason) {
		if (!HTTPS.equalsIgnoreCase(address.getScheme())) {
			throw new IdpErrorException(providerId, reason);
		}
	}

	private String requestIdToken(OidcTokenRequest request, String code, byte[] clientSecret) {
		String providerId = request.providerId();
		byte[] form = formOf(request, code);
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
		headers.setAccept(List.of(MediaType.APPLICATION_JSON));
		headers.setBasicAuth(basicCredentials(request.clientId(), clientSecret));
		byte[] answer;
		try {
			answer = calls.exchange(new RequestEntity<>(form, headers, HttpMethod.POST, request.document().tokenEndpoint()),
					byte[].class).getBody();
		}
		catch (RestClientException ex) {
			throw new IdpErrorException(providerId,
					"the token request got no answer with the status code 200 within the limits of a call");
		}
		return idTokenOf(providerId, answer);
	}

	/**
	 * As bytes: {@code RestTemplate} writes {@code toString()} of the body to the log at the level DEBUG. That shows
	 * the code and the PKCE verifier of a form, and also of a {@code String}.
	 */
	private static byte[] formOf(OidcTokenRequest request, String code) {
		String form = formField(OAuth2ParameterNames.GRANT_TYPE, AuthorizationGrantType.AUTHORIZATION_CODE.getValue())
				+ "&" + formField(OAuth2ParameterNames.CODE, code) + "&"
				+ formField(OAuth2ParameterNames.REDIRECT_URI, request.redirectUri()) + "&"
				+ formField(PkceParameterNames.CODE_VERIFIER, request.codeVerifier());
		return form.getBytes(StandardCharsets.UTF_8);
	}

	private static String formField(String name, String value) {
		return URLEncoder.encode(name, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	/**
	 * RFC 6749 asks for the form encoding of both values. The HTTP header needs a text, so the client secret is here
	 * also a text that no code can zero.
	 */
	private static String basicCredentials(String clientId, byte[] clientSecret) {
		String credentials = URLEncoder.encode(clientId, StandardCharsets.UTF_8) + ":"
				+ URLEncoder.encode(new String(clientSecret, StandardCharsets.UTF_8), StandardCharsets.UTF_8);
		return Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
	}

	private static String idTokenOf(String providerId, byte[] answer) {
		JsonNode tokens;
		try {
			tokens = answer == null ? null : JSON.readTree(answer);
		}
		catch (JacksonException ex) {
			throw new IdpErrorException(providerId, "the answer of the token request is not JSON");
		}
		String idToken = tokens == null ? null : tokens.path(OidcParameterNames.ID_TOKEN).stringValue(null);
		if (idToken == null || idToken.isBlank()) {
			throw new IdpErrorException(providerId, "the answer of the token request has no ID token");
		}
		return idToken;
	}

	private Jwt check(OidcTokenRequest request, String idToken) {
		// A new decoder reads the public keys again, so a rotated key of the IdP is in use at once. By default, it
		// accepts only RS256, the algorithm that OpenID Connect requires of each IdP.
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(request.document().jwksUri().toString())
			.restOperations(calls)
			.build();
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(claimsOf(request), nonceOf(request)));
		try {
			return decoder.decode(idToken);
		}
		catch (BadJwtException ex) {
			throw new InvalidIdTokenException(request.providerId(),
					"its signature, issuer, audience, nonce or expiry is wrong or missing");
		}
		catch (JwtException ex) {
			throw new IdpErrorException(request.providerId(),
					"the request of the public keys got no usable answer within the limits of a call");
		}
	}

	private OAuth2TokenValidator<Jwt> claimsOf(OidcTokenRequest request) {
		OidcDiscoveryDocument document = request.document();
		ClientRegistration registration = ClientRegistration.withRegistrationId(request.providerId())
			.clientId(request.clientId())
			.authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
			.redirectUri(request.redirectUri())
			.authorizationUri(document.authorizationEndpoint().toString())
			.tokenUri(document.tokenEndpoint().toString())
			.jwkSetUri(document.jwksUri().toString())
			.issuerUri(document.issuer())
			.build();
		var validator = new OidcIdTokenValidator(registration);
		validator.setClock(clock);
		return validator;
	}

	/** The validator of Spring Security does not check the nonce, which binds the ID token to this login. */
	private static OAuth2TokenValidator<Jwt> nonceOf(OidcTokenRequest request) {
		return new JwtClaimValidator<Object>(OidcParameterNames.NONCE, request.nonce()::equals);
	}

	private static ClientHttpResponse limitedCall(HttpRequest request, byte[] body,
			ClientHttpRequestExecution execution) throws IOException {
		if (!HTTPS.equalsIgnoreCase(request.getURI().getScheme())) {
			throw new IOException("The address has no HTTPS.");
		}
		try (ClientHttpResponse response = execution.execute(request, body)) {
			if (response.getStatusCode().value() != HttpStatus.OK.value()) {
				throw new IOException("The IdP did not answer with the status code 200.");
			}
			byte[] answer = response.getBody().readNBytes(MAX_ANSWER_BYTES + 1);
			if (answer.length > MAX_ANSWER_BYTES) {
				throw new IOException("The body of the answer is longer than the limit.");
			}
			return new LimitedAnswer(response.getHeaders(), answer);
		}
	}

	private record LimitedAnswer(HttpHeaders headers, byte[] body) implements ClientHttpResponse {

		@Override
		public HttpStatusCode getStatusCode() {
			return HttpStatus.OK;
		}

		@Override
		public String getStatusText() {
			return HttpStatus.OK.getReasonPhrase();
		}

		@Override
		public HttpHeaders getHeaders() {
			return headers;
		}

		@Override
		public InputStream getBody() {
			return new ByteArrayInputStream(body);
		}

		@Override
		public void close() {
		}

	}

}
