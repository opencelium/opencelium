package io.opencelium.execution.data;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.ValueAnswer.Missing;
import io.opencelium.execution.ocel.ValueAnswer.Value;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fixture.RunFixture;
import io.opencelium.execution.testsupport.fixture.RunStartFixture;

import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertKeepsLessThan;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * An expression reads an item of a connector with a placeholder, for example <code>{url}</code>:
 * <ul>
 * <li>An {@code operation} node gets the value of a public item of its own connector, in each round of a LOOP.</li>
 * <li>Each other item gives no item. The engine gives the run only the public items that have a value, so the run knows
 * nothing about a protected, a private or an unknown item, a value in the secret storage, and an item without a
 * value.</li>
 * <li>Each other type of node has no connector, so each item gives no item.</li>
 * <li>A value of the run is only data: a text in it that looks like a placeholder stays that text, also when the node has
 * an item with that name.</li>
 * <li>The nodes with 1 connector share its values, so many nodes with many items do not fill the memory.</li>
 * </ul>
 */
class ExecutionDataItemTest {

	private static final Missing NO_ITEM = new Missing(MissingReason.NO_ITEM);

	private static final String CMDB = "https://cmdb.example.com";

	private static final String TICKETS = "https://tickets.example.com";

	/**
	 * The nodes {@code getTicket_1}, {@code createCI_1} and {@code updateCI_1} are {@code operation} nodes, and
	 * {@code raw_1} is a {@code request} node.
	 */
	private static final List<OrderEntry> ORDER = List.of(new Step("getTicket_1"), new Step("createCI_1"),
			new Step("raw_1"), new If("if_1", List.of(new Step("skipped_1")), List.of()),
			new Loop("loop_1", List.of(new Step("updateCI_1"))),
			new Parallel("parallel_1", List.of(List.of(new Step("branch_1")), List.of(new Step("branch_2")))));

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "{1} in {0}")
	@CsvSource({ "createCI_1, url, https://cmdb.example.com", "createCI_1, user, opencelium",
			"getTicket_1, url, https://tickets.example.com" })
	void answerGivesTheValueWhenAnOperationNodeReadsAPublicItemOfItsConnector(String node, String item,
			String expected) {
		RunFixture run = runWithTwoConnectors();

		assertEquals(new Value(expected, false), run.askItem(node, item));
	}

	@ParameterizedTest(name = "round {0}")
	@ValueSource(ints = { 0, 1 })
	void answerGivesTheValueInEachRoundWhenTheOperationNodeIsInALoop(int round) {
		RunFixture run = runWithTwoConnectors().loopStarts("loop_1", List.of(), "[1, 2]");

		assertEquals(new Value(CMDB, false), run.askItem("updateCI_1", List.of(round), "url"));
	}

	/** The connector has the protected item {@code password}, which the engine does not give to the run. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "password", "unknown" })
	void answerGivesNoItemWhenTheItemIsNoPublicItemWithAValue(String item) {
		RunFixture run = runWithTwoConnectors();

		assertAll(() -> assertEquals(NO_ITEM, run.askItem("createCI_1", item)),
				() -> assertEquals(new Value(CMDB, false), run.askItem("createCI_1", "url")));
	}

	/** Only the connector of {@code createCI_1} has the item {@code user}. */
	@Test
	void answerGivesNoItemWhenOnlyTheConnectorOfAnotherNodeHasTheItem() {
		RunFixture run = runWithTwoConnectors();

		assertAll(() -> assertEquals(NO_ITEM, run.askItem("getTicket_1", "user")),
				() -> assertEquals(new Value("opencelium", false), run.askItem("createCI_1", "user")));
	}

	/** An operation node before this node and one after it have the item. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "raw_1", "if_1", "loop_1", "parallel_1" })
	void answerGivesNoItemWhenTheNodeIsNoOperationNode(String node) {
		RunFixture run = runWithTwoConnectors();

		assertAll(() -> assertEquals(NO_ITEM, run.askItem(node, "url")),
				() -> assertEquals(new Value(CMDB, false), run.askItem("createCI_1", "url")));
	}

	/** The node that asks has a public item {@code url} with a value, which the answer must not have. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#getTicket_1.rs.body.$.title}", "{#webhook.body.$.title}", "{#global.title}" })
	void answerGivesTheSameTextWhenATextOfTheRunLooksLikeAPlaceholder(String reference) {
		RunFixture run = RunStartFixture.aStart(Map.of("createCI_1", List.of(reference)))
			.withOrder(ORDER)
			.withWebhook(new WebhookRequest(Map.of(), Map.of("Content-Type", List.of("application/json")),
					"{\"title\": \"{url}\"}"))
			.withGlobalVariable("title", "{url}")
			.withPublicValues("createCI_1", Map.of("url", CMDB))
			.run(THREADS)
			.nodeEnds("getTicket_1", json("{\"title\": \"{url}\"}"));

		assertEquals(new Value("{url}", false), run.ask("createCI_1", reference));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{user}", "{#global.limit}" })
	void answerGivesTheSameTextWhenTheValueOfAnItemLooksLikeAPlaceholderOrAReference(String text) {
		RunFixture run = RunStartFixture.aStart()
			.withOrder(ORDER)
			.withGlobalVariable("limit", 50)
			.withPublicValues("createCI_1", Map.of("note", text, "user", "opencelium"))
			.run(THREADS);

		assertEquals(new Value(text, false), run.askItem("createCI_1", "note"));
	}

	/** With 1 copy for each node, the values need approximately 40 MB. */
	@Test
	void theRunKeepsTheValues1TimeWhenManyNodesHave1ConnectorWithManyItems() {
		Map<String, String> values = IntStream.range(0, 5_000)
			.boxed()
			.collect(Collectors.toMap(i -> "item" + i, _ -> "blue"));
		RunStartFixture start = RunStartFixture.aStart();
		IntStream.rangeClosed(1, 200).forEach(i -> start.withPublicValues("getTicket_" + i, values));

		assertKeepsLessThan(10 * MB, () -> new ExecutionData(THREADS, start.build()));
	}

	/** @return a run in which {@code createCI_1} and {@code updateCI_1} have 1 connector and {@code getTicket_1} another */
	private static RunFixture runWithTwoConnectors() {
		Map<String, String> cmdb = Map.of("url", CMDB, "user", "opencelium");
		return RunStartFixture.aStart()
			.withOrder(ORDER)
			.withPublicValues("getTicket_1", Map.of("url", TICKETS))
			.withPublicValues("createCI_1", cmdb)
			.withPublicValues("updateCI_1", cmdb)
			.run(THREADS);
	}

}
