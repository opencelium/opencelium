package io.opencelium.execution.testsupport.fixture;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.OnError;
import io.opencelium.common.workflow.WhenEmpty;
import io.opencelium.execution.node.NodeSplit;
import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;

/// A list of tickets that a node sends in parts. Each ticket is only its number, from 1.
public final class SplitFixture {

	public static final String TICKETS = "{#getTickets_1.rs.body.$.tickets}";

	public static final String TICKETS_PATH = "/tickets";

	private SplitFixture() {
	}

	/// @param maxItems `null` for no limit
	public static NodeSplit inPartsOf(@Nullable Integer maxItems) {
		return inPartsOf(maxItems, OnError.STOP);
	}

	/// @param maxItems `null` for no limit
	public static NodeSplit inPartsOf(@Nullable Integer maxItems, OnError onError) {
		return new NodeSplit("$.tickets", maxItems, null, onError, WhenEmpty.SKIP);
	}

	/// Without a limit for the bytes, and the first failed request is the last one.
	///
	/// @param maxItems `null` for no limit
	public static NodeSplit splitOf(String list, @Nullable Integer maxItems, WhenEmpty whenEmpty) {
		return new NodeSplit(list, maxItems, null, OnError.STOP, whenEmpty);
	}

	/// @param maxItems `null` for no limit
	public static NodeSplit upToBytes(int maxBytes, @Nullable Integer maxItems, OnError onError) {
		return new NodeSplit("$.tickets", maxItems, maxBytes, onError, WhenEmpty.SKIP);
	}

	public static FakeRunValues withTickets(int number) {
		return new FakeRunValues().withValue(TICKETS, numbers(1, number));
	}

	public static List<Integer> numbers(int first, int last) {
		return IntStream.rangeClosed(first, last).boxed().toList();
	}

	/// The status codes are the ones of the requests with tickets. Each login is correct.
	public static void answerInOrder(WireMockServer externalSystem, int... statusCodes) {
		externalSystem.resetAll();
		externalSystem.stubFor(post("/login").willReturn(json(200, "{ \"token\": \"Token-" + UUID.randomUUID() + "\" }")));
		String before = Scenario.STARTED;
		for (int i = 0; i < statusCodes.length; i++) {
			String after = "after the response " + i;
			externalSystem.stubFor(any(urlPathEqualTo(TICKETS_PATH)).inScenario("requests")
				.whenScenarioStateIs(before)
				.willSetStateTo(after)
				.willReturn(json(statusCodes[i], "{}")));
			before = after;
		}
	}

	public static ResponseDefinitionBuilder json(int statusCode, String body) {
		return aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body);
	}

	/// The value of `tickets` in each request, in the order of arrival.
	public static List<Object> ticketsIn(WireMockServer externalSystem) {
		return bodiesIn(externalSystem).stream().<Object>map(body -> ((Map<?, ?>) body).get("tickets")).toList();
	}

	/// The JSON value of the body of each request, in the order of arrival.
	public static List<Object> bodiesIn(WireMockServer externalSystem) {
		return externalSystem.findAll(anyRequestedFor(urlPathEqualTo(TICKETS_PATH)))
			.stream()
			.map(LoggedRequest::getBodyAsString)
			.map(JsonFixture::valueOf)
			.toList();
	}

}
