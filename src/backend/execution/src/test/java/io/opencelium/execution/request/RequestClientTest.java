package io.opencelium.execution.request;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.common.Notifier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The request client sends 1 prepared request with its method, its URL, its headers and its body, and gives the
 * outcome: a response with a {@code 2XX} status code has no reason, and each other status code gives the reason
 * {@code STATUS_CODE}, with the status code in both cases. The client follows no redirect, so a redirect gives its own
 * status code, and the external system gets no request for its target.
 * <p>
 * The external system is a WireMock server on the loopback address with a free port, which records each request.
 */
class RequestClientTest {

	private static final RequestLimits LIMITS = new RequestLimits(Duration.ofSeconds(10), true, 10L * 1024 * 1024);

	private static final String STATUS_PATH = "/status";

	private static final String TARGET_PATH = "/elsewhere";

	private static WireMockServer externalSystem;

	private final RequestClient client = new RequestClient();

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort().notifier(new Silent()));
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
	}

	@BeforeEach
	void forgetTheAnswersAndTheRequests() {
		externalSystem.resetAll();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 200, 201, 204 })
	void sendGivesNoReasonAndTheStatusCodeWhenTheResponseHasA2xxStatusCode(int statusCode) {
		answer(statusCode);

		RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS);

		assertEquals(new RequestOutcome(null, statusCode), outcome);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 401, 403 })
	void sendGivesTheReasonStatusCodeWithTheStatusCodeWhenTheResponseIs401Or403(int statusCode) {
		answer(statusCode);

		RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode), outcome);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 400, 404, 500, 503 })
	void sendGivesTheReasonStatusCodeWithTheStatusCodeWhenTheResponseHasAnotherErrorStatusCode(int statusCode) {
		answer(statusCode);

		RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode), outcome);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 301, 302, 303, 307, 308 })
	void sendGivesTheReasonStatusCodeAndSendsNoRequestToTheTargetWhenTheResponseIsARedirect(int statusCode) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(statusCode).withHeader("Location", urlOf(TARGET_PATH).toString())));
		externalSystem.stubFor(any(urlPathEqualTo(TARGET_PATH)).willReturn(aResponse().withStatus(200)));

		RequestOutcome outcome = client.send(get(STATUS_PATH), LIMITS);

		assertEquals(new RequestOutcome(RequestOutcome.Reason.STATUS_CODE, statusCode), outcome);
		externalSystem.verify(1, anyRequestedFor(urlPathEqualTo(STATUS_PATH)));
		externalSystem.verify(0, anyRequestedFor(urlPathEqualTo(TARGET_PATH)));
	}

	@Test
	void sendGivesTheMethodThePathTheQueryTheHeadersAndTheJsonBodyToTheExternalSystem() {
		answer(201);
		String apiKey = "Key-" + UUID.randomUUID();
		String body = "{\"subject\": \"blue status\", \"priority\": 3}";
		PreparedRequest request = new PreparedRequest("POST", urlOf("/teams/7/status?state=open&limit=50"),
				Map.of("X-Api-Key", apiKey, "X-Team", "Team blue", "Content-Type", "application/json"), body);

		client.send(request, LIMITS);

		externalSystem.verify(1, anyRequestedFor(urlPathEqualTo("/teams/7/status")));
		externalSystem.verify(1, postRequestedFor(urlPathEqualTo("/teams/7/status"))
			.withQueryParam("state", equalTo("open"))
			.withQueryParam("limit", equalTo("50"))
			.withHeader("X-Api-Key", equalTo(apiKey))
			.withHeader("X-Team", equalTo("Team blue"))
			.withHeader("Content-Type", containing("application/json"))
			.withRequestBody(equalToJson(body)));
	}

	@Test
	void sendGivesTheMethodThePathAndTheHeadersToTheExternalSystemWhenTheRequestHasNoBody() {
		answer(200);
		String apiKey = "Key-" + UUID.randomUUID();
		PreparedRequest request = new PreparedRequest("GET", urlOf(STATUS_PATH), Map.of("X-Api-Key", apiKey), null);

		client.send(request, LIMITS);

		externalSystem.verify(1, anyRequestedFor(urlPathEqualTo(STATUS_PATH)));
		externalSystem.verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH)).withHeader("X-Api-Key", equalTo(apiKey)));
	}

	/** The external system answers each request with the status code and a short JSON body. */
	private static void answer(int statusCode) {
		externalSystem.stubFor(any(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(statusCode)
			.withHeader("Content-Type", "application/json")
			.withBody(statusCode == 204 ? "" : "{\"state\": \"answered\"}")));
		externalSystem.stubFor(any(urlPathEqualTo("/teams/7/status")).willReturn(aResponse().withStatus(statusCode)));
	}

	/** A {@code GET} request to the path of the external system, without a header and without a body. */
	private static PreparedRequest get(String path) {
		return new PreparedRequest("GET", urlOf(path), Map.of(), null);
	}

	/** The URL of the path and the query on the external system. */
	private static URI urlOf(String pathAndQuery) {
		return URI.create("http://127.0.0.1:" + externalSystem.port() + pathAndQuery);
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
