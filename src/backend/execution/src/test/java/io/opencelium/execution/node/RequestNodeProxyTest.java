package io.opencelium.execution.node;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;
import io.opencelium.execution.testsupport.fixture.NodeFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.created;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.prepared;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The request of a {@code request} node goes through the global proxy, but not for a no-proxy host. The engine examines
 * the TLS certificate of the external system, also in a tunnel of the proxy.
 * <p>
 * The external system is a WireMock server on the loopback address. Its TLS certificate is self-signed, so the trust
 * store refuses it. The global proxy is the test proxy, which records each request that it reads.
 */
class RequestNodeProxyTest {

	private static final String USERNAME = "oc-proxy";

	private static final Supplier<Optional<RequestProxy>> NO_PROXY = Optional::empty;

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private static TestProxy proxy;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	/** A new random proxy password for each test, fixed nowhere in the code. */
	private final String password = "Proxy-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystemAndTheProxy() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort().dynamicHttpsPort());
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
	void forgetTheRequestsAndAnswer201() {
		proxy.reset();
		externalSystem.resetAll();
		externalSystem.stubFor(any(anyUrl()).willReturn(created()));
	}

	@Test
	void sendSendsTheRequestThroughTheProxyWhenTheTenantHasAGlobalProxy() {
		NodeResult result = send(httpUrl(), () -> Optional.of(proxyWithNoProxyHosts(List.of())));

		assertEquals(201, assertInstanceOf(NodeResult.Done.class, result).response().statusCode());
		assertEquals(List.of(new ProxyRequest("POST", httpUrl(), null)), proxy.requests(), "the requests to the proxy");
		externalSystem.verify(1, postRequestedFor(urlEqualTo("/tickets")));
	}

	@Test
	void sendSendsTheRequestWithoutTheProxyWhenTheHostIsANoProxyHost() {
		NodeResult result = send(httpUrl(), () -> Optional.of(proxyWithNoProxyHosts(List.of("127.0.0.1"))));

		assertEquals(201, assertInstanceOf(NodeResult.Done.class, result).response().statusCode());
		assertEquals(List.of(), proxy.requests(), "the requests to the proxy");
		externalSystem.verify(1, postRequestedFor(urlEqualTo("/tickets")));
	}

	/** The request client zeroes the proxy password after each send, so each execution needs a new one. */
	@Test
	void sendGivesTheProxyItsPasswordEachTimeWhenAPreparedNodeExecutesTwoTimes() {
		proxy.requireCredentials(USERNAME, password);
		PreparedRequestNode prepared = prepared(action, aPostTo(httpUrl()));
		FakeNodeSecrets secrets = FakeNodeSecrets.withProxy(() -> Optional.of(new RequestProxy(address(), USERNAME,
				password.getBytes(StandardCharsets.UTF_8), List.of())));

		NodeResult first = NodeFixture.send(action, prepared, List.of(0), null, secrets);
		NodeResult second = NodeFixture.send(action, prepared, List.of(1), null, secrets);

		assertInstanceOf(NodeResult.Done.class, first, "the first execution");
		assertInstanceOf(NodeResult.Done.class, second, "the second execution");
		assertEquals(0, secrets.protectedReads(), "the reads of the protected values");
		externalSystem.verify(2, postRequestedFor(urlEqualTo("/tickets")));
	}

	/** The answer 407 comes from the proxy, so it is no response of the external system. */
	@Test
	void sendGivesProxyWithoutAResponseWhenTheProxyRefusesTheRequest() {
		proxy.requireCredentials(USERNAME, password);

		NodeResult result = send(httpUrl(), () -> Optional.of(proxyWithNoProxyHosts(List.of())));

		assertFailed(NodeErrorCode.PROXY,
				"The request of the node createTicket_1 cannot go through the proxy. Examine the global proxy.", result);
	}

	@Test
	void sendGivesTlsWithoutAResponseWhenTheTrustStoreRefusesTheCertificate() {
		NodeResult result = send(httpsUrl(), NO_PROXY);

		assertFailed(NodeErrorCode.TLS, "The TLS connection of the request of the node createTicket_1 to its host failed."
				+ " Examine the TLS certificate of the host.", result);
	}

	@Test
	void sendGivesTlsAndNotProxyWhenTheTrustStoreRefusesTheCertificateInATunnelOfTheProxy() {
		NodeResult result = send(httpsUrl(), () -> Optional.of(proxyWithNoProxyHosts(List.of())));

		assertFailed(NodeErrorCode.TLS, "The TLS connection of the request of the node createTicket_1 to its host failed."
				+ " Examine the TLS certificate of the host.", result);
		assertEquals(List.of(new ProxyRequest("CONNECT", "127.0.0.1:" + externalSystem.httpsPort(), null)),
				proxy.requests(), "the requests to the proxy");
	}

	/** Asserts the failed request, and that the external system got no request. */
	private static void assertFailed(NodeErrorCode code, String message, NodeResult result) {
		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(code, failed.code()), () -> assertEquals(message, failed.message()),
				() -> assertNull(failed.statusCode(), "the status code"),
				() -> assertNull(failed.response(), "the response"),
				() -> externalSystem.verify(0, anyRequestedFor(anyUrl())));
	}

	private NodeResult send(String url, Supplier<Optional<RequestProxy>> globalProxy) {
		return NodeFixture.send(action, prepared(action, aPostTo(url)), List.of(), null,
				FakeNodeSecrets.withProxy(globalProxy));
	}

	private static NodeInput aPostTo(String url) {
		return node("createTicket_1", """
				{ "type": "request", "method": "POST", "url": "%s",
				  "request": { "body": { "subject": "Router" } } }""".formatted(url));
	}

	private static String httpUrl() {
		return "http://127.0.0.1:" + externalSystem.port() + "/tickets";
	}

	private static String httpsUrl() {
		return "https://127.0.0.1:" + externalSystem.httpsPort() + "/tickets";
	}

	/** The test proxy without proxy authentication, with the no-proxy hosts. */
	private static RequestProxy proxyWithNoProxyHosts(List<String> noProxyHosts) {
		return new RequestProxy(address(), null, null, noProxyHosts);
	}

	private static ProxyAddress address() {
		return new ProxyAddress("127.0.0.1", proxy.port());
	}

}
