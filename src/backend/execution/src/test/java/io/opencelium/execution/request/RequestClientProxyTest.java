package io.opencelium.execution.request;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.common.Notifier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;
import io.opencelium.execution.testsupport.fixture.ShortSends;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The request client sends a request through the proxy of the request, unless the host of the request URL is a
 * no-proxy host; the port of the request does not count. An {@code http} request goes to the proxy, and an
 * {@code https} request goes through a tunnel of the proxy, with the TLS connection to the host of the request. With a
 * proxy username, the first request to the proxy, also the first {@code CONNECT}, has the header
 * {@code Proxy-Authorization} with the basic authentication of the proxy username and the proxy password. The external
 * system gets the header {@code Authorization} of the request and never the header {@code Proxy-Authorization}.
 * <p>
 * The reason {@code PROXY} without a status code comes from the status code 407 of the proxy, also for a
 * {@code CONNECT}, from a tunnel that the proxy refuses, and from a proxy that the client cannot reach, also a proxy
 * whose host name no DNS server knows. A 502 of the external system through the proxy keeps {@code STATUS_CODE}, and a
 * TLS failure with the external system inside a tunnel keeps {@code TLS}. The time limit also limits the connection
 * to the proxy: a proxy that never answers gives {@code TIMEOUT}. After the send, also after a failure, each byte of
 * the proxy password is zero.
 * <p>
 * The external system is a WireMock server on the loopback address with a free HTTP port and a free HTTPS port, which
 * records each request; its TLS certificate is self-signed, so the {@code https} requests have the TLS certificate
 * check off, except the request of the TLS failure. The proxy is the test proxy on {@code 127.0.0.1}, which records
 * the method, the target and the header
 * {@code Proxy-Authorization} of each request that it reads.
 */
class RequestClientProxyTest {

	private static final String STATUS_PATH = "/status";

	private static final String USERNAME = "oc-proxy";

	private static final long SIZE_LIMIT = 10L * 1024 * 1024;

	/** The limits of each request of the tests: the TLS certificate check is off for the certificate of WireMock. */
	private static final RequestLimits LIMITS = new RequestLimits(Duration.ofSeconds(10), false, SIZE_LIMIT);

	/** The limits of the test of a proxy without an answer: a time limit of 2 seconds. */
	private static final RequestLimits SHORT_TIME_LIMIT = new RequestLimits(Duration.ofSeconds(2), false, SIZE_LIMIT);

	/** The longest time of a send that stops at the time limit of 2 seconds. */
	private static final Duration LONGEST_SEND = Duration.ofSeconds(5);

	private static WireMockServer externalSystem;

	private static TestProxy proxy;

	/** The default threads of the evaluations of the error conditions, as the application makes them. */
	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final RequestClient client = new RequestClient(EVALUATION_THREADS);

	/** A new random proxy password for each test, fixed nowhere in the code. */
	private final String password = "Proxy-" + UUID.randomUUID();

	/** The value of the header {@code Authorization} of the request, a credential of the external system. */
	private final String authorization = "Bearer Token-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystemAndTheProxy() {
		externalSystem = new WireMockServer(
				options().bindAddress("127.0.0.1").dynamicPort().dynamicHttpsPort().notifier(new Silent()));
		externalSystem.start();
		proxy = new TestProxy();
	}

	@AfterAll
	static void stopTheExternalSystemAndTheProxy() {
		proxy.close();
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void resetTheProxyAndAnswer200() {
		proxy.reset();
		externalSystem.resetAll();
		answer(200);
	}

	@Test
	void sendGivesTheProxyTheProxyUsernameAndTheProxyPasswordInTheFirstRequestWhenTheUrlIsHttp() {
		proxy.requireCredentials(USERNAME, password);

		RequestOutcome outcome = ShortSends.send(client, get(urlOf("http")), LIMITS, List.of(),
				proxyWithCredentials(password));

		assertEquals(new RequestOutcome(null, 200), outcome);
		ProxyRequest first = firstRequestToTheProxy();
		assertEquals("GET", first.method(), "the method of the first request to the proxy");
		assertEquals(urlOf("http") + STATUS_PATH, first.target(), "the target of the first request to the proxy");
		assertEquals(TestProxy.basicAuthorization(USERNAME, password), first.proxyAuthorization(),
				"the header Proxy-Authorization of the first request to the proxy");
		externalSystem.verify(1, anyRequestedFor(anyUrl()));
		externalSystem.verify(1,
				getRequestedFor(urlPathEqualTo(STATUS_PATH)).withHeader("Authorization", equalTo(authorization)));
	}

	@Test
	void sendOpensATunnelWithTheProxyUsernameAndTheProxyPasswordInTheFirstConnectWhenTheUrlIsHttps() {
		proxy.requireCredentials(USERNAME, password);

		RequestOutcome outcome = ShortSends.send(client, get(urlOf("https")), LIMITS, List.of(),
				proxyWithCredentials(password));

		assertEquals(new RequestOutcome(null, 200), outcome);
		ProxyRequest first = firstRequestToTheProxy();
		assertEquals("CONNECT", first.method(), "the method of the first request to the proxy");
		assertEquals("127.0.0.1:" + externalSystem.httpsPort(), first.target(),
				"the target of the first request to the proxy");
		assertEquals(TestProxy.basicAuthorization(USERNAME, password), first.proxyAuthorization(),
				"the header Proxy-Authorization of the first CONNECT");
		externalSystem.verify(1, anyRequestedFor(anyUrl()));
	}

	/** The proxy never sees the request inside the tunnel, so the external system gets it as the client sends it. */
	@Test
	void sendGivesTheExternalSystemTheAuthorizationHeaderAndNoProxyAuthorizationWhenTheRequestGoesThroughATunnel() {
		proxy.requireCredentials(USERNAME, password);

		RequestOutcome outcome = ShortSends.send(client, get(urlOf("https")), LIMITS, List.of(),
				proxyWithCredentials(password));

		assertEquals(new RequestOutcome(null, 200), outcome);
		assertEquals("CONNECT", firstRequestToTheProxy().method(), "the method of the first request to the proxy");
		externalSystem.verify(1, anyRequestedFor(anyUrl()));
		externalSystem.verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
			.withHeader("Authorization", equalTo(authorization))
			.withoutHeader("Proxy-Authorization"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http", "https" })
	void sendGivesTheProxyNoProxyAuthorizationWhenTheProxyHasNoProxyUsername(String scheme) {
		RequestOutcome outcome = ShortSends.send(client, get(urlOf(scheme)), LIMITS, List.of(),
				proxyWithoutCredentials(List.of()));

		assertEquals(new RequestOutcome(null, 200), outcome);
		ProxyRequest first = firstRequestToTheProxy();
		assertEquals("http".equals(scheme) ? "GET" : "CONNECT", first.method(),
				"the method of the first request to the proxy");
		assertNull(first.proxyAuthorization(), "the header Proxy-Authorization of the first request to the proxy");
		externalSystem.verify(1, anyRequestedFor(anyUrl()));
	}

	/** The no-proxy host has no port, and the request URL has the port of the external system. */
	@Test
	void sendSendsTheRequestWithoutTheProxyWhenTheHostOfTheUrlIsANoProxyHost() {
		RequestOutcome outcome = ShortSends.send(client, get(urlOf("http")), LIMITS, List.of(),
				proxyWithCredentials(password, List.of("127.0.0.1")));

		assertEquals(new RequestOutcome(null, 200), outcome);
		assertEquals(List.of(), proxy.requests(), "the requests to the proxy");
		externalSystem.verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH)));
	}

	/** Without the proxy, the client talks to the external system itself, so a header of the proxy would reach it. */
	@Test
	void sendGivesTheExternalSystemTheAuthorizationHeaderAndNoProxyAuthorizationWhenTheHostOfTheUrlIsANoProxyHost() {
		RequestOutcome outcome = ShortSends.send(client, get(urlOf("http")), LIMITS, List.of(),
				proxyWithCredentials(password, List.of("127.0.0.1")));

		assertEquals(new RequestOutcome(null, 200), outcome);
		externalSystem.verify(1, anyRequestedFor(anyUrl()));
		externalSystem.verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
			.withHeader("Authorization", equalTo(authorization))
			.withoutHeader("Proxy-Authorization"));
	}

	/**
	 * The top-level domain {@code invalid} is reserved, so no DNS server knows the host: without the proxy, the client
	 * cannot connect to it. Through the proxy, the proxy would record the request.
	 */
	@Test
	void sendSendsTheRequestWithoutTheProxyWhenTheHostOfTheUrlEndsWithTheDomainOfAStarDotNoProxyHost() {
		PreparedRequest request = new PreparedRequest("GET", URI.create("http://api.acme.invalid" + STATUS_PATH),
				Map.of(), null);

		RequestOutcome outcome = ShortSends.send(client, request, LIMITS, List.of(),
				proxyWithCredentials(password, List.of("localhost", "*.acme.invalid")));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.NO_CONNECTION, null), outcome);
		assertEquals(List.of(), proxy.requests(), "the requests to the proxy");
	}

	/** {@code localhost} is another name of the same host, but the no-proxy match compares the names only. */
	@Test
	void sendGoesThroughTheProxyWhenOnlyAnotherNameOfTheHostOfTheUrlIsANoProxyHost() {
		RequestOutcome outcome = ShortSends.send(client, get(urlOf("http")), LIMITS, List.of(),
				proxyWithoutCredentials(List.of("localhost", "*.acme.com")));

		assertEquals(new RequestOutcome(null, 200), outcome);
		assertEquals(List.of(new ProxyRequest("GET", urlOf("http") + STATUS_PATH, null)), proxy.requests(),
				"the requests to the proxy");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http", "https" })
	void sendGivesProxyWithoutStatusCodeWhenTheProxyAnswers407ToTheProxyPassword(String scheme) {
		proxy.requireCredentials(USERNAME, password);

		RequestOutcome outcome = ShortSends.send(client, get(urlOf(scheme)), LIMITS, List.of(),
				proxyWithCredentials("Wrong-" + UUID.randomUUID()));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.PROXY, null), outcome);
		assertFalse(proxy.requests().isEmpty(), "the proxy got no request");
		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http", "https" })
	void sendGivesProxyWithoutStatusCodeWhenTheProxyAnswers407ToARequestWithoutProxyUsername(String scheme) {
		proxy.requireCredentials(USERNAME, password);

		RequestOutcome outcome = ShortSends.send(client, get(urlOf(scheme)), LIMITS, List.of(),
				proxyWithoutCredentials(List.of()));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.PROXY, null), outcome);
		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 403, 502 })
	void sendGivesProxyWithoutStatusCodeWhenTheProxyRefusesTheTunnel(int statusCode) {
		proxy.refuseTunnels(statusCode);

		RequestOutcome outcome = ShortSends.send(client, get(urlOf("https")), LIMITS, List.of(),
				proxyWithCredentials(password));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.PROXY, null), outcome);
		assertEquals("CONNECT", firstRequestToTheProxy().method(), "the method of the first request to the proxy");
		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	/** The port was free a moment ago, and no server listens on it, so the proxy refuses the connection. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http", "https" })
	void sendGivesProxyWithoutStatusCodeWhenTheClientCannotConnectToTheProxy(String scheme) throws IOException {
		RequestProxy closedProxy = new RequestProxy(new ProxyAddress("127.0.0.1", aClosedPort()), USERNAME,
				password.getBytes(StandardCharsets.UTF_8), List.of());

		RequestOutcome outcome = ShortSends.send(client, get(urlOf(scheme)), LIMITS, List.of(), closedProxy);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.PROXY, null), outcome);
		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	/** The top-level domain {@code invalid} is reserved, so no DNS server knows the host name of the proxy. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http", "https" })
	void sendGivesProxyWithoutStatusCodeWhenTheHostNameOfTheProxyIsUnknown(String scheme) {
		RequestProxy unknownProxy = new RequestProxy(new ProxyAddress("proxy.invalid", 3128), USERNAME,
				password.getBytes(StandardCharsets.UTF_8), List.of());

		RequestOutcome outcome = ShortSends.send(client, get(urlOf(scheme)), LIMITS, List.of(), unknownProxy);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.PROXY, null), outcome);
		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	/**
	 * The proxy opens the tunnel, and the TLS connection inside it goes to the external system, whose self-signed
	 * certificate the trust store refuses: the failure is the TLS connection, not the proxy.
	 */
	@Test
	void sendGivesTlsWithoutStatusCodeWhenTheTrustStoreRefusesTheCertificateOfTheExternalSystemInATunnel() {
		RequestLimits withTheCheck = new RequestLimits(LIMITS.timeout(), true, SIZE_LIMIT);

		RequestOutcome outcome = ShortSends.send(client, get(urlOf("https")), withTheCheck, List.of(),
				proxyWithoutCredentials(List.of()));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.TLS, null), outcome);
		assertEquals(List.of(new ProxyRequest("CONNECT", "127.0.0.1:" + externalSystem.httpsPort(), null)),
				proxy.requests(), "the requests to the proxy");
		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	/**
	 * The external system asks for credentials of its own. The request has no header {@code Authorization}, so a retry
	 * with the proxy username and the proxy password would show at the external system as a second request.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http", "https" })
	void sendGivesTheExternalSystemNoProxyCredentialsWhenTheExternalSystemAnswers401WithABasicChallenge(String scheme) {
		proxy.requireCredentials(USERNAME, password);
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(401).withHeader("WWW-Authenticate", "Basic realm=\"desk\"")));

		RequestOutcome outcome = ShortSends.send(client, withoutAuthorization(urlOf(scheme)), LIMITS, List.of(),
				proxyWithCredentials(password));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, 401), outcome);
		externalSystem.verify(1, anyRequestedFor(anyUrl()));
		externalSystem.verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH)).withoutHeader("Authorization")
			.withoutHeader("Proxy-Authorization"));
	}

	/**
	 * Inside a tunnel each answer comes from the external system, also a 407 with a challenge: it keeps its status
	 * code, and the client sends no proxy credentials to the external system.
	 */
	@Test
	void sendGivesTheReasonStatusCodeWith407AndNoProxyCredentialsWhenTheExternalSystemAnswers407InATunnel() {
		proxy.requireCredentials(USERNAME, password);
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(407).withHeader("Proxy-Authenticate", "Basic realm=\"desk\"")));

		RequestOutcome outcome = ShortSends.send(client, withoutAuthorization(urlOf("https")), LIMITS, List.of(),
				proxyWithCredentials(password));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, 407), outcome);
		assertEquals("CONNECT", firstRequestToTheProxy().method(), "the method of the first request to the proxy");
		externalSystem.verify(1, anyRequestedFor(anyUrl()));
		externalSystem.verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH)).withoutHeader("Authorization")
			.withoutHeader("Proxy-Authorization"));
	}

	/** A 502 can come from the external system, so the status code of the response gives the reason. */
	@Test
	void sendGivesTheReasonStatusCodeWith502WhenTheExternalSystemAnswers502ThroughTheProxy() {
		answer(502);

		RequestOutcome outcome = ShortSends.send(client, get(urlOf("http")), LIMITS, List.of(),
				proxyWithCredentials(password));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, 502), outcome);
		assertEquals("GET", firstRequestToTheProxy().method(), "the method of the first request to the proxy");
		externalSystem.verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH)));
	}

	/** A page of the proxy can repeat the proxy credentials, but a time holds no text of it. */
	@Test
	void sendForFullResponseGivesTheTimeOfRetryAfterAndNoResponseWhenTheProxyGotItsCredentials() {
		proxy.requireCredentials(USERNAME, password);
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3").withBody("The request had these headers:")));

		FullOutcome outcome = client.sendForFullResponse(get(urlOf("http")), LIMITS,
				Optional.of(proxyWithCredentials(password)));

		assertEquals(RequestOutcome.Reason.STATUS_CODE, outcome.reason());
		assertEquals(429, outcome.statusCode());
		assertNull(outcome.response(), "the response");
		assertNotNull(outcome.retryAfter(), "the time of the header Retry-After");
		assertEquals(Duration.ofSeconds(3), outcome.retryAfter().waitFrom(Instant.parse("2030-01-02T02:00:00Z")));
	}

	/** The proxy accepts the connection and never answers, so only the time limit can end the send. */
	@Test
	void sendGivesTimeoutWithoutStatusCodeAndEndsAtTheTimeLimitWhenTheProxyNeverAnswers() {
		proxy.beSilent();

		RequestOutcome outcome = assertTimeoutPreemptively(LONGEST_SEND,
				() -> ShortSends.send(client, get(urlOf("http")), SHORT_TIME_LIMIT, List.of(),
						proxyWithCredentials(password)),
				"the send must end at the time limit");

		assertEquals(new RequestOutcome(RequestOutcome.Reason.TIMEOUT, null), outcome);
		externalSystem.verify(0, anyRequestedFor(anyUrl()));
	}

	@Test
	void sendZeroesTheProxyPasswordWhenTheRequestThroughTheProxySucceeds() {
		proxy.requireCredentials(USERNAME, password);
		byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);

		RequestOutcome outcome = ShortSends.send(client, get(urlOf("http")), LIMITS, List.of(),
				new RequestProxy(proxyAddress(), USERNAME, passwordBytes, List.of()));

		assertEquals(new RequestOutcome(null, 200), outcome);
		assertArrayEquals(new byte[passwordBytes.length], passwordBytes, "the bytes of the proxy password");
	}

	@Test
	void sendZeroesTheProxyPasswordWhenTheProxyAnswers407() {
		proxy.requireCredentials(USERNAME, password);
		byte[] passwordBytes = ("Wrong-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);

		RequestOutcome outcome = ShortSends.send(client, get(urlOf("http")), LIMITS, List.of(),
				new RequestProxy(proxyAddress(), USERNAME, passwordBytes, List.of()));

		assertEquals(new RequestOutcome(RequestOutcome.Reason.PROXY, null), outcome);
		assertArrayEquals(new byte[passwordBytes.length], passwordBytes, "the bytes of the proxy password");
	}

	@Test
	void sendZeroesTheProxyPasswordWhenTheHostOfTheUrlIsANoProxyHost() {
		byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);

		RequestOutcome outcome = ShortSends.send(client, get(urlOf("http")), LIMITS, List.of(),
				new RequestProxy(proxyAddress(), USERNAME, passwordBytes, List.of("127.0.0.1")));

		assertEquals(new RequestOutcome(null, 200), outcome);
		assertArrayEquals(new byte[passwordBytes.length], passwordBytes, "the bytes of the proxy password");
	}

	/**
	 * A log line can show the proxy of a request, so its text shows neither the address of the proxy nor the proxy
	 * username nor the proxy password.
	 */
	@Test
	void requestProxyToStringShowsNoAddressNoUsernameAndNoPassword() {
		RequestProxy requestProxy = new RequestProxy(new ProxyAddress("proxy.acme.com", 3128), USERNAME,
				password.getBytes(StandardCharsets.UTF_8), List.of("*.internal.acme.com"));

		String text = requestProxy.toString();

		assertFalse(text.contains("proxy.acme.com"), "the text of the proxy holds the host of the proxy: " + text);
		assertFalse(text.contains("3128"), "the text of the proxy holds the port of the proxy: " + text);
		assertFalse(text.contains(USERNAME), "the text of the proxy holds the proxy username: " + text);
		assertFalse(text.contains(password), "the text of the proxy holds the proxy password: " + text);
	}

	/** The first request that the proxy read; the assertion fails when it read none. */
	private static ProxyRequest firstRequestToTheProxy() {
		List<ProxyRequest> requests = proxy.requests();
		assertFalse(requests.isEmpty(), "the proxy got no request");
		return requests.get(0);
	}

	/** The external system answers each request with the status code and no body. */
	private static void answer(int statusCode) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(statusCode)));
	}

	/** A {@code GET} request to the status path of the URL, with the header {@code Authorization} and no body. */
	private PreparedRequest get(String url) {
		return new PreparedRequest("GET", URI.create(url + STATUS_PATH), Map.of("Authorization", authorization), null);
	}

	/** A {@code GET} request to the status path of the URL, without a header and without a body. */
	private static PreparedRequest withoutAuthorization(String url) {
		return new PreparedRequest("GET", URI.create(url + STATUS_PATH), Map.of(), null);
	}

	/** The URL of the HTTP port or of the HTTPS port of the external system, without a path. */
	private static String urlOf(String scheme) {
		return "http".equals(scheme) ? "http://127.0.0.1:" + externalSystem.port()
				: "https://127.0.0.1:" + externalSystem.httpsPort();
	}

	private static ProxyAddress proxyAddress() {
		return new ProxyAddress("127.0.0.1", proxy.port());
	}

	/** The test proxy with the proxy username and the proxy password, without a no-proxy host. */
	private static RequestProxy proxyWithCredentials(String proxyPassword) {
		return proxyWithCredentials(proxyPassword, List.of());
	}

	/** The test proxy with the proxy username, the proxy password and the no-proxy hosts. */
	private static RequestProxy proxyWithCredentials(String proxyPassword, List<String> noProxyHosts) {
		return new RequestProxy(proxyAddress(), USERNAME, proxyPassword.getBytes(StandardCharsets.UTF_8),
				noProxyHosts);
	}

	/** The test proxy without a proxy username and without a proxy password, with the no-proxy hosts. */
	private static RequestProxy proxyWithoutCredentials(List<String> noProxyHosts) {
		return new RequestProxy(proxyAddress(), null, null, noProxyHosts);
	}

	/** A port of the loopback address on which no server listens: a free port, closed again at once. */
	private static int aClosedPort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }))) {
			return socket.getLocalPort();
		}
	}

	/** A notifier without output. */
	private static final class Silent implements Notifier {

		@Override
		public void info(String message) {
		}

		@Override
		public void error(String message) {
		}

		@Override
		public void error(String message, Throwable cause) {
		}

	}

}
