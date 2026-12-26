package io.opencelium.execution.authentication;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.request.SharedConnector;

import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertAllocatesLessThan;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.step;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Many authentication steps can name 1 computed item, and its text can name many step items. The plan reads the text of
 * this item 1 time for all steps, so its memory grows with the references of the invoker, and not with each pair of a step
 * and a step item.
 * <p>
 * Each test measures the memory that the plan takes for its objects.
 */
class RunPlanLoadTest {

	private static final int COUNT = 1_000;

	/** With 1 list of the needed steps for each step, the plan takes more than 800 MB. */
	@Test
	void ofReadsAComputedItem1TimeWhenManyStepsNameItAndItNamesManyStepItems() {
		SharedConnector connector = connectorWhoseStepsShareAnItem();

		assertPlanAllocatesLessThan(50 * MB, connector, Set.of(), plan -> {
			List<String> ids = plan.steps().stream().map(RunPlan.Planned::stepId).toList();
			assertAll(() -> assertEquals(idsOf("login"), ids.subList(0, COUNT), "the steps of the shared item"),
					() -> assertEquals(idsOf("exchange"), ids.subList(COUNT, ids.size()), "the steps that name it"));
		});
	}

	/** With 1 set of the kept items for each step, the plan takes more than 800 MB. */
	@Test
	void ofReadsAComputedItem1TimeWhenManyStepsNameItAndItNamesManyKeptItems() {
		SharedConnector connector = connectorWhoseStepsShareAnItem();
		Set<String> kept = namesOf("token").collect(Collectors.toSet());

		assertPlanAllocatesLessThan(50 * MB, connector, kept,
				plan -> assertEquals(COUNT, plan.steps().stream().filter(RunPlanLoadTest::namesAKeptItem).count()));
	}

	/**
	 * Each computed item names the next one and a step item, and each step names another one of these computed items. With 1
	 * list of the needed steps for each step, the plan takes more than 500 MB.
	 */
	@Test
	void ofReadsEachComputedItem1TimeWhenManyStepsNameDifferentPartsOf1Chain() {
		List<ConfigItem> config = new ArrayList<>(stepItems("token", "login"));
		config.addAll(stepItems("exchanged", "exchange"));
		IntStream.range(0, COUNT)
			.forEach(i -> config.add(item("chain" + i, "{token" + i + "}" + (i + 1 < COUNT ? "{chain" + (i + 1) + "}" : ""))));
		SharedConnector connector = connectorWith(config, i -> "{chain" + i + "}");

		assertPlanAllocatesLessThan(50 * MB, connector, Set.of(),
				plan -> assertEquals(2 * COUNT, plan.steps().size()));
	}

	/** The last request names a step item of each step {@code exchange}. */
	private static void assertPlanAllocatesLessThan(long bytes, SharedConnector connector, Set<String> kept,
			Consumer<RunPlan> expected) {
		Set<String> exchanged = namesOf("exchanged").collect(Collectors.toSet());
		List<RunPlan> plans = new ArrayList<>();
		assertAllocatesLessThan(bytes, () -> plans.add(RunPlan.of(exchanged, connector, kept)));
		expected.accept(plans.getFirst());
	}

	/** Each step {@code exchange} names the item {@code shared}, which names a step item of each step {@code login}. */
	private static SharedConnector connectorWhoseStepsShareAnItem() {
		List<ConfigItem> config = new ArrayList<>(stepItems("token", "login"));
		config.addAll(stepItems("exchanged", "exchange"));
		config.add(item("shared", namesOf("token").map(name -> "{" + name + "}").collect(Collectors.joining())));
		return connectorWith(config, _ -> "{shared}");
	}

	/** @param header the value of the header of each step {@code exchange}, by its number */
	private static SharedConnector connectorWith(List<ConfigItem> config, IntFunction<String> header) {
		List<Operation> steps = new ArrayList<>();
		IntStream.range(0, COUNT)
			.forEach(i -> steps.add(step("exchange" + i, "{url}/exchange", new Header("X-Token", null, header.apply(i)))));
		IntStream.range(0, COUNT).forEach(i -> steps.add(step("login" + i, "{url}/login")));
		return new SharedConnector(config, steps, Map.of(), Set.of());
	}

	private static boolean namesAKeptItem(RunPlan.Planned request) {
		return !request.keptItems().isEmpty();
	}

	/** @return 1 step item with this name and a number for each step with this ID and the same number */
	private static List<ConfigItem> stepItems(String name, String stepId) {
		return IntStream.range(0, COUNT)
			.mapToObj(i -> item(name + i, "{#" + stepId + i + ".body.$.token}"))
			.toList();
	}

	private static ConfigItem item(String name, String text) {
		return new ConfigItem(name, "private", null, null, null, text);
	}

	private static List<String> idsOf(String stepId) {
		return namesOf(stepId).toList();
	}

	private static Stream<String> namesOf(String name) {
		return IntStream.range(0, COUNT).mapToObj(i -> name + i);
	}

}
