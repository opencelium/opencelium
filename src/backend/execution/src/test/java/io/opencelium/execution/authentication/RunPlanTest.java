package io.opencelium.execution.authentication;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Request;
import io.opencelium.execution.path.InvokerPath;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The plan of a run gives the authentication steps that the request of the operation needs, each after the steps that
 * its request needs, and the request of the operation last. A request needs a step when it names a step item of the
 * step in a header, a parameter or a body field, or through a chain of computed items, and when the request of a needed
 * step does. Steps that no step reference orders keep the order of the invoker list, a step reference to a step that the
 * list lacks gives no step, and a cycle of step references gives each step of it once. Each needed step has the paths
 * of the step items that a request names, and no other path.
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

		RunPlan plan = RunPlan.of(operation, List.of(step("exchange", "{sessionId}"), step("session", null)), CONFIG);

		assertEquals(Arrays.asList("session", "exchange", null), idsOf(plan));
	}

	@Test
	void ofKeepsTheOrderOfTheListWhenNoStepReferenceSeparatesTheNeededSteps() {
		Operation operation = getWithHeader("{exchangedToken} {sessionId}");

		RunPlan plan = RunPlan.of(operation, List.of(step("exchange", null), step("session", null)), CONFIG);

		assertEquals(Arrays.asList("exchange", "session", null), idsOf(plan));
	}

	@Test
	void ofGivesNoStepThatNoRequestNamesWhenTheListHasMoreSteps() {
		Operation operation = getWithHeader("Bearer {accessToken}");

		RunPlan plan = RunPlan.of(operation, List.of(step("session", null), step("login", null)), CONFIG);

		assertEquals(Arrays.asList("login", null), idsOf(plan));
	}

	@Test
	void ofGivesOnlyTheOperationWhenTheStepReferenceNamesAStepThatTheListLacks() {
		Operation operation = getWithHeader("Bearer {ghostToken}");

		RunPlan plan = RunPlan.of(operation, List.of(step("login", null)), CONFIG);

		assertEquals(Arrays.asList((String) null), idsOf(plan));
	}

	@Test
	void ofGivesTheStepWhenTheOperationNamesTheStepItemInABodyField() {
		Body body = new Body("application/json", "object", null,
				List.of(new Field("token", null, "string", null, false, null, null, null, "{accessToken}")), null);
		Operation operation = new Operation("post", null, null,
				new Request("POST", "{url}/tickets", List.of(), List.of(), body), null, List.of());

		RunPlan plan = RunPlan.of(operation, List.of(step("login", null)), CONFIG);

		assertEquals(Arrays.asList("login", null), idsOf(plan));
	}

	/** The header names {@code outer}, which names {@code bearer}, which names the step item. */
	@Test
	void ofGivesTheStepWhenTheOperationNamesTheStepItemThroughAChainOfComputedItems() {
		RunPlan plan = RunPlan.of(getWithHeader("{outer}"), List.of(step("login", null)), CONFIG);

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
				() -> RunPlan.of(getWithHeader("{chain0}"), List.of(step("login", null)), config));

		assertEquals(Arrays.asList("login", null), idsOf(plan));
	}

	/**
	 * The request of {@code session} names a step item of {@code exchange}, and the request of {@code exchange} names
	 * a step item of {@code session}.
	 */
	@Test
	void ofGivesEachStepOnceAndEndsWhenTheStepReferencesMakeACycle() {
		Operation operation = getWithHeader("{exchangedToken}");

		RunPlan plan = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> RunPlan.of(operation,
				List.of(step("session", "{exchangedToken}"), step("exchange", "{sessionId}")), CONFIG));

		List<String> ids = idsOf(plan);
		assertAll(() -> assertEquals(3, ids.size(), "the requests of the plan"),
				() -> assertEquals(Set.of("session", "exchange"), Set.copyOf(ids.subList(0, 2)), "the steps"),
				() -> assertNull(ids.get(2), "the last request is the operation"));
	}

	@Test
	void ofGivesTheStepWithTheStepItemThatTheRequestNamesAndNoOtherStepItemOfTheStep() {
		RunPlan plan = RunPlan.of(getWithHeader("Bearer {accessToken}"), List.of(step("login", null)), CONFIG);

		RunPlan.Planned login = plan.requests().get(0);
		assertAll(() -> assertEquals(Map.of("accessToken", InvokerPath.parse("body.$.access_token")), login.itemPaths()),
				() -> assertEquals(List.of(InvokerPath.parse("body.$.access_token")), login.valuePaths()),
				() -> assertEquals(Map.of(), plan.requests().get(1).itemPaths()));
	}

	@Test
	void ofGivesEachPathOnceWhenTwoStepItemsHaveTheSamePath() {
		List<ConfigItem> config = new ArrayList<>(CONFIG);
		config.add(stepItem("sameToken", "{#login.body.$.access_token}"));

		RunPlan plan = RunPlan.of(getWithHeader("{accessToken} {sameToken}"), List.of(step("login", null)), config);

		RunPlan.Planned login = plan.requests().get(0);
		assertAll(() -> assertEquals(List.of("accessToken", "sameToken"), List.copyOf(login.itemPaths().keySet())),
				() -> assertEquals(List.of(InvokerPath.parse("body.$.access_token")), login.valuePaths()));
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

}
