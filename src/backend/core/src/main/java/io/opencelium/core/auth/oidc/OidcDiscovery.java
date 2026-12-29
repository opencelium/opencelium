package io.opencelium.core.auth.oidc;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class OidcDiscovery {

	static final String DISCOVERY_PATH = "/.well-known/openid-configuration";

	/** The document of a known IdP has a few kilobytes. */
	static final int MAX_DOCUMENT_BYTES = 256 * 1024;

	private static final String HTTPS = "https";

	private static final int MAX_PORT = 65535;

	private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.build();

	private final ClientHttpRequestFactory requestFactory;

	OidcDiscovery(ClientHttpRequestFactory requestFactory) {
		this.requestFactory = requestFactory;
	}

	OidcDiscoveryDocument discover(String providerId, String issuerUrl) {
		URI address = addressOf(providerId, issuerUrl);
		byte[] body = fetch(providerId, address);
		JsonNode document = parse(providerId, body);
		if (!issuerUrl.equals(document.path("issuer").stringValue(null))) {
			throw new NoDiscoveryDocumentException(providerId, "the issuer of the document is not the issuer URL");
		}
		return new OidcDiscoveryDocument(issuerUrl, httpsAddress(providerId, document, "authorization_endpoint"),
				httpsAddress(providerId, document, "token_endpoint"), httpsAddress(providerId, document, "jwks_uri"));
	}

	private static URI addressOf(String providerId, String issuerUrl) {
		URI issuer;
		try {
			issuer = new URI(issuerUrl);
		}
		catch (URISyntaxException ex) {
			throw new NoDiscoveryDocumentException(providerId, "the issuer URL is not a URL");
		}
		if (!isHttpsWithHost(issuer) || issuer.getRawQuery() != null || issuer.getRawFragment() != null
				|| issuer.getRawUserInfo() != null) {
			throw new NoDiscoveryDocumentException(providerId,
					"the issuer URL has no HTTPS, no host or no valid port, or it has a query, a fragment or user"
							+ " information");
		}
		String withoutSlash = issuerUrl.endsWith("/") ? issuerUrl.substring(0, issuerUrl.length() - 1) : issuerUrl;
		try {
			return new URI(withoutSlash + DISCOVERY_PATH);
		}
		catch (URISyntaxException ex) {
			throw new NoDiscoveryDocumentException(providerId, "the issuer URL is not a URL");
		}
	}

	private byte[] fetch(String providerId, URI address) {
		try {
			ClientHttpRequest request = requestFactory.createRequest(address, HttpMethod.GET);
			request.getHeaders().setAccept(List.of(MediaType.APPLICATION_JSON));
			try (ClientHttpResponse response = request.execute()) {
				if (response.getStatusCode().value() != HttpStatus.OK.value()) {
					throw new NoDiscoveryDocumentException(providerId,
							"the IdP answered with the status code " + response.getStatusCode().value());
				}
				return bodyOf(providerId, response.getBody());
			}
		}
		catch (IOException | UncheckedIOException ex) {
			throw new NoDiscoveryDocumentException(providerId,
					"the call to the IdP failed with " + ex.getClass().getSimpleName());
		}
	}

	private static byte[] bodyOf(String providerId, InputStream body) throws IOException {
		byte[] bytes = body.readNBytes(MAX_DOCUMENT_BYTES + 1);
		if (bytes.length > MAX_DOCUMENT_BYTES) {
			throw new NoDiscoveryDocumentException(providerId,
					"the body of the answer is longer than " + MAX_DOCUMENT_BYTES + " bytes");
		}
		return bytes;
	}

	private static JsonNode parse(String providerId, byte[] body) {
		JsonNode document;
		try {
			document = JSON.readTree(body);
		}
		catch (JacksonException ex) {
			throw new NoDiscoveryDocumentException(providerId, "the body of the answer is not JSON");
		}
		if (!document.isObject()) {
			throw new NoDiscoveryDocumentException(providerId, "the body of the answer is not a JSON object");
		}
		return document;
	}

	/**
	 * The {@link URI} of the JDK accepts a port above 65535, and the HTTP client refuses it with an exception that no
	 * caller expects.
	 */
	private static boolean isHttpsWithHost(URI address) {
		int port = address.getPort();
		return HTTPS.equalsIgnoreCase(address.getScheme()) && address.getHost() != null
				&& (port == -1 || (port >= 1 && port <= MAX_PORT));
	}

	private static URI httpsAddress(String providerId, JsonNode document, String field) {
		String text = document.path(field).stringValue(null);
		if (text != null) {
			try {
				URI address = new URI(text);
				if (isHttpsWithHost(address)) {
					return address;
				}
			}
			catch (URISyntaxException ex) {
			}
		}
		throw new NoDiscoveryDocumentException(providerId,
				"the field " + field + " of the document is missing or is no HTTPS URL with a host and a valid port");
	}

}
