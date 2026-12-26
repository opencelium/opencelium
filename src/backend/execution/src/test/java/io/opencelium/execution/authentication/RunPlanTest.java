package io.opencelium.execution.authentication;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Request;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.request.RequestItemNames;
import io.opencelium.execution.request.SharedConnector;
import io.opencelium.execution.testsupport.fixture.HashCodes;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The plan of a run gives the authentication steps that the request of the operation needs, each after the steps that
 * its request needs, and the request of the operation last. A request needs a step when it names a step item of the
 * step in a header, a parameter or a body field, or through a chain of computed items, and when the request of a needed
 * step does. Steps that no step reference orders keep the order of the invoker list. The steps that 1 request needs come in
 * the order of its step items, and then of its computed items. A step reference to a step that the list lacks gives no step, and a cycle of step references gives each step of it once. Each needed step has the paths
 * of the step items that a request names, and no other path.
 * <p>
 * A step item that the plan gets as kept needs no step and has no path: the plan has no step that only kept items need,
 * and it keeps a step that another item of the request needs. A step item with a lifetime gives the lifetime of the
 * invoker, and the path of the number in the response when the lifetime is a step reference.
 * <p>
 * An invoker can have many step items whose names or paths have 1 hash code. They do not make a plan slow.
 * <p>
 * The config of the tests has the step items {@code accessToken} and {@code tokenType} of the step {@code login},
 * {@code sessionId} of {@code session}, {@code exchangedToken} of {@code exchange}, {@code ghostToken} of a step that no
 * list has, and the computed items {@code bearer} (<code>Bearer {accessToken}</code>) and {@code outer}
 * (<code>{bearer}</code>).
 */
class RunPlanTest {

	private static final List<ConfigItem> CONFIG = List.of(item("url", "public"),
			stepItem("accessToken", "{#login.body.$.access_token}"), stepItem("tokenType", "{#login.body.$.token_type}"),
			stepItem("sessionId", "{#session.body.$.session}"),
			stepItem("exchangedToken", "{#exchange.body.$.access_token}"),
			stepItem("ghostToken", "{#ghost.body.$.access_token}"), computed("bearer", "Bearer {accessToken}"),
			computed("outer", "{bearer}"));

	@Test
	void ofGivesTheStepsInTheOrderOfTheStepReferencesWhenTheRequestOfAStepNamesAStepItemOfAnotherStep() {
		Operation operation = getWithHeader("Bearer {exchangedToken}");

		RunPlan plan = planOf(operation, List.of(step("exchange", "{sessionId}"), step("session", null)), CONFIG);

		assertEquals(Arrays.asList("session", "exchange", null), idsOf(plan));
	}

	@Test
	void ofKeepsTheOrderOfTheListWhenNoStepReferenceSeparatesTheNeededSteps() {
		Operation operation = getWithHeader("{exchangedToken} {sessionId}");

		RunPlan plan = planOf(operation, List.of(step("exchange", null), step("session", null)), CONFIG);

		assertEquals(Arrays.asList("exchange", "session", null), idsOf(plan));
	}

	@Test
	void ofGivesNoStepThatNoRequestNamesWhenTheListHasMoreSteps() {
		Operation operation = getWithHeader("Bearer {accessToken}");

		RunPlan plan = planOf(operation, List.of(step("session", null), step("login", null)), CONFIG);

		assertEquals(Arrays.asList("login", null), idsOf(plan));
	}

	@Test
	void ofGivesOnlyTheOperationWhenTheStepReferenceNamesAStepThatTheListLacks() {
		Operation operation = getWithHeader("Bearer {ghostToken}");

		RunPlan plan = planOf(operation, List.of(step("login", null)), CONFIG);

		assertEquals(Arrays.asList((String) null), idsOf(plan));
	}

	@Test
	void ofGivesTheStepWhenTheOperationNamesTheStepItemInABodyField() {
		Body body = new Body("application/json", "object", null,
				List.of(new Field("token", null, "string", null, false, null, null, null, "{accessToken}")), null);
		Operation operation = new Operation("post", null, null,
				new Request("POST", "{url}/tickets", List.of(), List.of(), body), null, List.of());

		RunPlan plan = planOf(operation, List.of(step("login", null)), CONFIG);

		assertEquals(Arrays.asList("login", null), idsOf(plan));
	}

	/** The header names {@code outer}, which names {@code bearer}, which names the step item. */
	@Test
	void ofGivesTheStepWhenTheOperationNamesTheStepItemThroughAChainOfComputedItems() {
		RunPlan plan = planOf(getWithHeader("{outer}"), List.of(step("login", null)), CONFIG);

		assertEquals(Arrays.asList("login", null), idsOf(plan));
	}

	/** A chain that is much longer than the stack of a thread allows for a search with recursion. */
	@Test
	void ofGivesTheStepWhenAChainOfFiftyThousandComputedItemsEndsWithAStepItem() {
		int length = 50_000;
		List<ConfigItem> config = new ArrayList<>(CONFIG);
		for (int i = 0; i < length; i++) {
			config.add(computed("chain" + i, i == length - 1 ? "{accessToken}" : "{chain" + (i + 1) + "}"));
		}

		RunPlan plan = assertTimeoutPreemptively(Duration.ofSeconds(30),
				() -> planOf(getWithHeader("{chain0}"), List.of(step("login", null)), config));

		assertEquals(Arrays.asList("login", null), idsOf(plan));
	}

	/** The list has the steps in the wrong order, so only the shared item puts {@code login} and {@code session} first. */
	@Test
	void ofGivesEachStepOfASharedComputedItemBeforeAllStepsThatNameTheItem() {
		List<ConfigItem> config = new ArrayList<>(CONFIG);
		config.add(stepItem("refreshedToken", "{#refresh.body.$.token}"));
		config.add(computed("shared", "{sessionId}{accessToken}"));

		RunPlan plan = planOf(getWithHeader("{exchangedToken}{refreshedToken}"), List.of(step("refresh", "{shared}"),
				step("exchange", "{shared}"), step("login", null), step("session", null)), config);

		assertEquals(Arrays.asList("session", "login", "refresh", "exchange", null), idsOf(plan));
	}

	/** {@code exchange} and {@code session} name the shared item, and {@code exchange} also needs {@code session}. */
	@Test
	void ofGivesTheStepOfASharedComputedItemFirstWhenAStepThatNamesItNeedsAnotherOne() {
		RunPlan plan = planOf(getWithHeader("{exchangedToken}"), List.of(step("exchange", "{bearer}{sessionId}"),
				step("session", "{bearer}"), step("login", null)), CONFIG);

		assertEquals(Arrays.asList("login", "session", "exchange", null), idsOf(plan));
	}

	/** The header names the computed item before the step item. */
	@Test
	void ofGivesTheStepOfAStepItemBeforeTheStepOfAComputedItemWhenARequestNamesBoth() {
		RunPlan plan = planOf(getWithHeader("{exchangedToken}"),
				List.of(step("exchange", "{bearer}{sessionId}"), step("login", null), step("session", null)), CONFIG);

		assertEquals(Arrays.asList("session", "login", "exchange", null), idsOf(plan));
	}

	/**
	 * The header names {@code outer} and then {@code other}. The step item of {@code other} is nearer to the header, but the
	 * plan goes through all items of {@code outer} first.
	 */
	@Test
	void ofGivesAllStepsOfAComputedItemBeforeTheStepsOfTheNextOne() {
		List<ConfigItem> config = new ArrayList<>(CONFIG);
		config.add(computed("other", "{sessionId}"));

		RunPlan plan = planOf(getWithHeader("{exchangedToken}"),
				List.of(step("exchange", "{outer}{other}"), step("session", null), step("login", null)), config);

		assertEquals(Arrays.asList("login", "session", "exchange", null), idsOf(plan));
	}

	/**
	 * {@code exchange} and the last request name the kept item through the same computed items, and {@code session} names
	 * none.
	 */
	@Test
	void ofNotesEachRequestThatNamesAKeptItemThroughASharedComputedItem() {
		RunPlan plan = planOf(getWithHeader("{exchangedToken}{sessionId}{outer}"),
				List.of(step("exchange", "{outer}"), step("session", null)), CONFIG, Set.of("accessToken"));

		assertEquals(Arrays.asList("exchange", null),
				plan.requests().stream().filter(RunPlanTest::namesAKeptItem).map(RunPlan.Planned::stepId).toList());
	}

	/** The 2 needed steps name the kept item of {@code login} through 1 computed item. */
	@Test
	void keptStepsGivesTheStepOnceWhenManyRequestsNameItsKeptItemThroughASharedComputedItem() {
		Operation operation = getWithHeader("{exchangedToken}{sessionId}");
		List<Operation> steps = List.of(step("exchange", "{bearer}"), step("session", "{bearer}"), step("login", null));

		List<RunPlan.Planned> kept = planOf(operation, steps, CONFIG, Set.of("accessToken"))
			.keptSteps(planOf(operation, steps, CONFIG));

		assertEquals(List.of("login"), kept.stream().map(RunPlan.Planned::stepId).toList());
	}

	/**
	 * The request of {@code session} names a step item of {@code exchange}, and the request of {@code exchange} names
	 * a step item of {@code session}.
	 */
	@Test
	void ofGivesEachStepOnceAndEndsWhenTheStepReferencesMakeACycle() {
		Operation operation = getWithHeader("{exchangedToken}");

		RunPlan plan = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> planOf(operation,
				List.of(step("session", "{exchangedToken}"), step("exchange", "{sessionId}")), CONFIG));

		List<String> ids = idsOf(plan);
		assertAll(() -> assertEquals(3, ids.size(), "the requests of the plan"),
				() -> assertEquals(Set.of("session", "exchange"), Set.copyOf(ids.subList(0, 2)), "the steps"),
				() -> assertNull(ids.get(2), "the last request is the operation"));
	}

	@Test
	void ofGivesTheStepWithTheStepItemThatTheRequestNamesAndNoOtherStepItemOfTheStep() {
		RunPlan plan = planOf(getWithHeader("Bearer {accessToken}"), List.of(step("login", null)), CONFIG);

		RunPlan.Planned login = plan.requests().get(0);
		assertAll(() -> assertEquals(Map.of("accessToken", InvokerPath.parse("body.$.access_token")), login.itemPaths()),
				() -> assertEquals(List.of(InvokerPath.parse("body.$.access_token")), login.valuePaths()),
				() -> assertEquals(Map.of(), plan.requests().get(1).itemPaths()));
	}

	@Test
	void ofGivesEachPathOnceWhenTwoStepItemsHaveTheSamePath() {
		List<ConfigItem> config = new ArrayList<>(CONFIG);
		config.add(stepItem("sameToken", "{#login.body.$.access_token}"));

		RunPlan plan = planOf(getWithHeader("{accessToken} {sameToken}"), List.of(step("login", null)), config);

		RunPlan.Planned login = plan.requests().get(0);
		assertAll(() -> assertEquals(List.of("accessToken", "sameToken"), List.copyOf(login.itemPaths().keySet())),
				() -> assertEquals(List.of(InvokerPath.parse("body.$.access_token")), login.valuePaths()));
	}

	@Test
	void ofGivesOnlyTheOperationWhenTheStepItemThatTheRequestNamesIsKept() {
		RunPlan plan = planOf(getWithHeader("Bearer {accessToken}"), List.of(step("login", null)), CONFIG,
				Set.of("accessToken"));

		assertEquals(Arrays.asList((String) null), idsOf(plan));
	}

	/** The request names {@code accessToken}, which is kept, and {@code tokenType}, which is not. */
	@Test
	void ofKeepsTheStepWithThePathOfTheItemThatIsNotKeptWhenTheRequestNamesAKeptItemOfTheSameStep() {
		RunPlan plan = planOf(getWithHeader("{tokenType} {accessToken}"), List.of(step("login", null)), CONFIG,
				Set.of("accessToken"));

		assertEquals(Arrays.asList("login", null), idsOf(plan));
		assertEquals(Map.of("tokenType", InvokerPath.parse("body.$.token_type")), plan.requests().get(0).itemPaths());
	}

	/**
	 * The request of the operation names {@code exchangedToken}, and the request of {@code exchange} names
	 * {@code sessionId}. With {@code exchangedToken} kept, no step is needed. With only {@code sessionId} kept, the plan
	 * has {@code exchange} and not {@code session}.
	 */
	@Test
	void ofGivesNoStepThatOnlyAKeptItemNeedsWhenTheRequestOfANeededStepNamesAKeptItem() {
		Operation operation = getWithHeader("Bearer {exchangedToken}");
		List<Operation> steps = List.of(step("session", null), step("exchange", "{sessionId}"));

		assertAll(
				() -> assertEquals(Arrays.asList((String) null),
						idsOf(planOf(operation, steps, CONFIG, Set.of("exchangedToken"))), "the item is kept"),
				() -> assertEquals(Arrays.asList("exchange", null),
						idsOf(planOf(operation, steps, CONFIG, Set.of("sessionId"))), "only the session is kept"));
	}

	@Test
	void ofGivesTheLifetimeOfEachNamedStepItemWithOneAndTheNamesAndThePathsOfThem() {
		List<ConfigItem> config = new ArrayList<>(CONFIG);
		config.add(stepItem("fixedToken", "{#login.body.$.fixed}", 3600));
		config.add(stepItem("shortToken", "{#login.body.$.short}", "{#login.body.$.expires_in}"));
		config.add(stepItem("foreignToken", "{#login.body.$.foreign}", "{#exchange.body.$.expires_in}"));

		RunPlan plan = planOf(getWithHeader("{accessToken} {fixedToken} {shortToken} {foreignToken}"),
				List.of(step("login", null)), config);

		RunPlan.Planned login = plan.requests().get(0);
		assertAll(
				() -> assertEquals(Map.of("fixedToken", new ItemLifetime.Seconds(3600), "shortToken",
						new ItemLifetime.FromResponse(InvokerPath.parse("body.$.expires_in"))), login.lifetimes()),
				() -> assertEquals(List.of(InvokerPath.parse("body.$.expires_in")), login.lifetimePaths()),
				() -> assertEquals(Set.of("fixedToken", "shortToken"), plan.lifetimeItems()),
				() -> assertEquals(Map.of(), plan.last().lifetimes()));
	}

	@Test
	void ofGivesNoLifetimeAndNoLifetimeItemWhenTheItemIsKept() {
		List<ConfigItem> config = new ArrayList<>(CONFIG);
		config.add(stepItem("fixedToken", "{#login.body.$.fixed}", 3600));

		RunPlan plan = planOf(getWithHeader("{fixedToken}"), List.of(step("login", null)), config,
				Set.of("fixedToken"));

		assertAll(() -> assertEquals(Set.of(), plan.lifetimeItems()), () -> assertEquals(1, plan.requests().size()));
	}

	@Test
	void ofEndsInAShortTimeWhenManyNamesOfKeptStepItemsHaveOneHashCode() {
		Set<String> names = HashCodes.textsWithOneHashCode(131_072).collect(Collectors.toSet());
		List<ConfigItem> config = names.stream().map(name -> stepItem(name, "{#login.body.$.token}")).toList();

		RunPlan plan = assertTimeoutPreemptively(Duration.ofSeconds(5),
				() -> RunPlan.of(names, connectorWith(List.of(step("login", null)), config), names));

		assertAll(() -> assertEquals(Arrays.asList((String) null), idsOf(plan)),
				() -> assertEquals(names, plan.last().keptItems()));
	}

	@Test
	void valuePathsEndsInAShortTimeWhenManyPathsOfAStepHaveOneHashCode() {
		Set<String> names = HashCodes.textsWithOneHashCode(131_072).collect(Collectors.toSet());
		List<ConfigItem> config = names.stream().map(name -> stepItem(name, "{#login.body.$." + name + "}")).toList();
		RunPlan plan = RunPlan.of(names, connectorWith(List.of(step("login", null)), config), Set.of());

		List<InvokerPath> paths = assertTimeoutPreemptively(Duration.ofSeconds(5),
				() -> plan.steps().getFirst().valuePaths());

		assertEquals(names.size(), paths.size());
	}

	/**
	 * A list compares the 2 plans for each of its pages. A comparison of each step with each kept item needs some seconds
	 * here, and 1 look-up for each step needs some milliseconds.
	 */
	@Test
	void keptStepsEndsInAShortTimeWhenManyStepsHaveAKeptValue() {
		List<Operation> steps = new ArrayList<>();
		List<ConfigItem> config = new ArrayList<>();
		for (int i = 0; i < 40_000; i++) {
			steps.add(step("login" + i, null));
			config.add(stepItem("token" + i, "{#login" + i + ".body.$.token}"));
		}
		Set<String> tokens = config.stream().map(ConfigItem::name).collect(Collectors.toSet());
		SharedConnector connector = connectorWith(steps, config);
		RunPlan withoutKept = RunPlan.of(tokens, connector, Set.of());
		RunPlan plan = RunPlan.of(tokens, connector, tokens);

		List<RunPlan.Planned> kept = assertTimeoutPreemptively(Duration.ofSeconds(1), () -> plan.keptSteps(withoutKept));

		assertEquals(withoutKept.steps(), kept);
	}

	/** The plan of a run whose last request is the operation, without kept values. */
	private static RunPlan planOf(Operation operation, List<Operation> steps, List<ConfigItem> config) {
		return planOf(operation, steps, config, Set.of());
	}

	/** @param kept the names of the step items whose values the run already has */
	private static RunPlan planOf(Operation operation, List<Operation> steps, List<ConfigItem> config,
			Set<String> kept) {
		return RunPlan.of(RequestItemNames.of(operation.request()), connectorWith(steps, config), kept);
	}

	/** A plan reads no value and no address of the connector. */
	private static SharedConnector connectorWith(List<Operation> steps, List<ConfigItem> config) {
		return new SharedConnector(config, steps, Map.of(), Set.of());
	}

	private static boolean namesAKeptItem(RunPlan.Planned request) {
		return !request.keptItems().isEmpty();
	}

	/** The step ID of each request of the plan in its order; {@code null} for the operation. */
	private static List<String> idsOf(RunPlan plan) {
		return plan.requests().stream().map(RunPlan.Planned::stepId).toList();
	}

	/** The operation <code>GET {url}/status</code> with the header {@code Authorization}. */
	private static Operation getWithHeader(String authorization) {
		return new Operation("getStatus", null, null, new Request("GET", "{url}/status", List.of(),
				List.of(new Header("Authorization", null, authorization)), null), null, List.of());
	}

	/** An authentication step with the header {@code X-Session}, or without a header when the value is {@code null}. */
	private static Operation step(String id, String headerValue) {
		List<Header> headers = headerValue == null ? List.of() : List.of(new Header("X-Session", null, headerValue));
		return new Operation(id, null, null, new Request("POST", "{url}/" + id, List.of(), headers, null), null,
				List.of());
	}

	private static ConfigItem item(String name, String access) {
		return new ConfigItem(name, access, null, null, null, null);
	}

	private static ConfigItem computed(String name, String text) {
		return new ConfigItem(name, "private", null, null, null, text);
	}

	private static ConfigItem stepItem(String name, String stepReference) {
		return new ConfigItem(name, "private", null, null, null, stepReference);
	}

	/** A step item with a lifetime: a number of seconds or a step reference to the response of a step. */
	private static ConfigItem stepItem(String name, String stepReference, Object lifetime) {
		return new ConfigItem(name, "private", null, null, lifetime, stepReference);
	}

}
