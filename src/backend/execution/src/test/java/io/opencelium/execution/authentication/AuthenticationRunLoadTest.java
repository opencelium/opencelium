package io.opencelium.execution.authentication;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.SharedConnector;
import io.opencelium.execution.request.StepItemValues;

import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertAllocatesLessThan;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.LIMITS;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.step;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A run of the authentication steps for 1 request does not go through all items of the connector. A list has 1 such run
 * for each of its pages, so this work repeats many times. The kept values make each step unnecessary here, so the run
 * sends nothing, and the test measures only the look at the addresses and at the order of the steps.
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
				run.run(new APage(tokens.keySet()), parts, new Kept(tokens), new PageStepValues())));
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
