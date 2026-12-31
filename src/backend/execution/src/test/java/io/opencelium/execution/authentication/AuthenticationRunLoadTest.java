package io.opencelium.execution.authentication;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.SharedConnector;
import io.opencelium.execution.request.StepItemValues;
import io.opencelium.execution.testsupport.fake.FakeTurn;

import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertAllocatesLessThan;
import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertKeepsLessThan;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.LIMITS;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.step;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * The memory of a run of the authentication steps for 1 request:
 * <ul>
 * <li>The run does not go through all items of the connector. A list has 1 such run for each of its pages, so this work
 * repeats many times. The kept values make each step unnecessary in this test, so the run sends nothing, and the test
 * measures only the look at the addresses and at the order of the steps.</li>
 * <li>The run lists each request that it sent, and it does not keep the names of the items of a successful one, because
 * only the message about a failed request names them.</li>
 * </ul>
 */
class AuthenticationRunLoadTest {

	private static final String TICKETS = "https://tickets.example.com:443";

	private static final int STEPS = 2_000;

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final AuthenticationRun run = new AuthenticationRun(new RequestBuilder(),
			new RequestClient(EVALUATION_THREADS));

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	/** With 1 set of the public items for each step, the run takes more than 1,000 MB. */
	@Test
	void runDoesNotReadAllItemsForEachStepWhenAPageNeedsManyKeptValues() {
		List<ConfigItem> config = new ArrayList<>();
		config.add(new ConfigItem("url", "public", null, null, null, null));
		IntStream.range(0, 20_000).forEach(i -> config.add(new ConfigItem("item" + i, "public", null, null, null, null)));
		List<Operation> steps = new ArrayList<>();
		Map<String, String> tokens = new HashMap<>();
		for (int i = 0; i < STEPS; i++) {
			config.add(new ConfigItem("token" + i, "private", null, null, 60, "{#login" + i + ".body.$.token}"));
			steps.add(step("login" + i, "{url}/login"));
			tokens.put("token" + i, "blue");
		}
		ConnectorParts parts = new ConnectorParts(
				new SharedConnector(config, steps, Map.of("url", TICKETS), Set.of(TICKETS)), Map::of, LIMITS,
				Optional::empty);

		assertAllocatesLessThan(100 * MB, () -> assertEquals(new RunEnd.Last<>(tokens, false),
				run.run(new APage(tokens.keySet()), parts, new Kept(tokens), new PageStepValues(),
						new RunStop(), new FakeTurn(new RunStop()))));
	}

	/** The first run, with 1 step, loads the classes, so that the measurement does not count them. */
	@Test
	void runKeepsNoItemNamesOfTheRequestsWhenEachRequestSucceeds() throws IOException {
		int stepCount = 200;
		int itemCount = 10_000;
		List<ConfigItem> config = new ArrayList<>();
		config.add(new ConfigItem("url", "public", null, null, null, null));
		IntStream.range(0, itemCount)
			.forEach(i -> config.add(new ConfigItem("item" + i, "public", null, null, null, null)));
		config.add(computed("shared", "all" + placeholders("item", itemCount)));
		List<Operation> steps = new ArrayList<>();
		for (int i = 0; i < stepCount; i++) {
			config.add(computed("token" + i, "{#login" + i + ".body.$.token}"));
			steps.add(step("login" + i, "{url}/login", new Header("X-Items", null, "{shared}")));
		}
		Operation operation = step("getStatus", "{url}/status",
				new Header("X-Tokens", null, placeholders("token", stepCount)));

		HttpServer system = startASystemThatGivesATokenToEachRequest();
		try {
			String url = "http://127.0.0.1:" + system.getAddress().getPort();
			ConnectorParts parts = new ConnectorParts(Map.of("url", url), Set.of(url), Map::of, LIMITS, Optional::empty);
			run.run(operation, steps.subList(0, 1), config, parts);

			List<RunOutcome> outcomes = new ArrayList<>();
			assertKeepsLessThan(20 * MB, () -> {
				outcomes.add(run.run(operation, steps, config, parts));
				return outcomes;
			});
			RunOutcome.Sent sent = assertInstanceOf(RunOutcome.Sent.class, outcomes.getFirst());
			assertEquals(stepCount + 1L, sent.requests().stream().filter(request -> request.reason() == null).count(),
					"the successful requests");
		}
		finally {
			system.stop(0);
		}
	}

	/** Each request gets the status code 200 and a JSON body with the field {@code token}. */
	private static HttpServer startASystemThatGivesATokenToEachRequest() throws IOException {
		HttpServer system = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		system.createContext("/", exchange -> {
			try (exchange) {
				exchange.getRequestBody().readAllBytes();
				byte[] body = "{\"token\": \"blue\"}".getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().set("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, body.length);
				exchange.getResponseBody().write(body);
			}
		});
		system.start();
		return system;
	}

	private static ConfigItem computed(String name, String text) {
		return new ConfigItem(name, "private", null, null, null, text);
	}

	/** @return a placeholder for each item with this name and a number from 0 */
	private static String placeholders(String name, int count) {
		return IntStream.range(0, count).mapToObj(i -> "{" + name + i + "}").collect(Collectors.joining());
	}

	/** Gives the values that it gets for its step items. */
	private record APage(Set<String> itemNames) implements LastRequest<Map<String, String>> {

		@Override
		public Optional<RequestAddress> address() {
			return RequestAddress.of(TICKETS, List.of(), Map.of());
		}

		@Override
		public Result<Map<String, String>> send(StepItemValues stepValues) {
			return new Result<>(stepValues.values(), Answer.OTHER);
		}

	}

	/** Each of these values is valid. */
	private record Kept(Map<String, String> values) implements KeptValues {

		@Override
		public <T> T use(Set<String> items, Send<T> send) {
			return send.send(values, new Keep() {

				@Override
				public void value(String item, String value, int lifetimeSeconds) {
				}

				@Override
				public void drop() {
				}

			});
		}

		@Override
		public void end() {
		}

	}

}
