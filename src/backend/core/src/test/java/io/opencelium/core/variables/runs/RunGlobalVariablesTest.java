package io.opencelium.core.variables.runs;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.GlobalVariableData;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.variables.store.GlobalVariableForRun;
import io.opencelium.core.variables.store.GlobalVariableService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

/**
 * The global variables of 1 start get the rest that the connectors left of the limit of the run, so that a workflow that
 * names many large global variables cannot use the memory of core. After the limit, the start gets no more data, but still
 * each name that the run cannot use.
 * <p>
 * A secret counts before core reads it, with the shortest ciphertext. A secret, an address and a value that is not secret
 * count 100 bytes more, because they need more memory than their text. Each value inside a list or an object, at each
 * level, counts 100 bytes more too. A secret is always only a secret reference here.
 */
class RunGlobalVariablesTest {

	private static final String WORKFLOW = "workflow-1";

	private static final long NO_LIMIT = Long.MAX_VALUE;

	private final RunOwner owner = mock(RunOwner.class);

	private final GlobalVariableService variables = mock(GlobalVariableService.class);

	private final RunGlobalVariables runGlobalVariables = new RunGlobalVariables(variables);

	/** A global variable has a little more than its text, so 2 texts of 10,000 characters are below 25,000 bytes. */
	@Test
	void findForRunKeepsNoMoreDataAndStillFindsANameThatIsNotUsableWhenTheDataIsAboveTheLimit() {
		theRunCanUse(variable("a", "x".repeat(10_000)), variable("b", "x".repeat(10_000)),
				variable("c", "x".repeat(10_000)), variable("d", "x"));

		Map<String, RunGlobalVariable> found = runGlobalVariables.findForRun(owner, WORKFLOW,
				List.of("a", "b", "c", "d", "e"), 25_000);

		assertThat(found).containsOnlyKeys("a", "b", "c", "d", "e");
		assertThat(found.get("a")).isInstanceOf(RunGlobalVariable.Usable.class);
		assertThat(found.get("b")).isInstanceOf(RunGlobalVariable.Usable.class);
		assertThat(found.get("c")).as("the global variable that goes above the limit")
			.isEqualTo(new RunGlobalVariable.AboveLimit());
		assertThat(found.get("d")).as("a small global variable after the limit")
			.isEqualTo(new RunGlobalVariable.AboveLimit());
		assertThat(found.get("e")).as("a name that the run cannot use, after the limit")
			.isEqualTo(new RunGlobalVariable.NotUsable());
	}

	/** The rest is below 0 when the connectors are already above the limit. */
	@ParameterizedTest
	@ValueSource(longs = { 0, -1 })
	void findForRunKeepsNoDataAndStillFindsANameThatIsNotUsableWhenTheConnectorsLeftNothing(long rest) {
		theRunCanUse(variable("a", "x"));

		assertThat(runGlobalVariables.findForRun(owner, WORKFLOW, List.of("a", "b"), rest))
			.isEqualTo(Map.of("a", new RunGlobalVariable.AboveLimit(), "b", new RunGlobalVariable.NotUsable()));
	}

	/** As text, the global variables are below the limit, but not in memory. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("manyShortParts")
	void findForRunKeepsNotAllDataWhenManyShortPartsNeedMoreMemoryThanTheLimit(String description,
			List<GlobalVariableForRun> stored, long limit) {
		theRunCanUse(stored.toArray(GlobalVariableForRun[]::new));
		List<String> names = stored.stream().map(GlobalVariableForRun::name).toList();

		assertThat(runGlobalVariables.findForRun(owner, WORKFLOW, names, limit).values()).as(description)
			.contains(new RunGlobalVariable.AboveLimit());
		assertThat(runGlobalVariables.findForRun(owner, WORKFLOW, names, 4 * limit).values())
			.as("the same global variables with a high limit").hasSize(stored.size())
			.allSatisfy(found -> assertThat(found).isInstanceOf(RunGlobalVariable.Usable.class));
	}

	/**
	 * The first ones have approximately 22,000 bytes as text with their ciphertexts. They are above their limit only when
	 * the secret and the address both count 100 bytes more: 1 of the 2 alone gives approximately 42,000 bytes. The second
	 * one has approximately 4,000 bytes as text, and the third ones have approximately 10,000 bytes.
	 * <p>
	 * Each of the last 2 has approximately 600 bytes as text, and more than 20,000 bytes with 100 bytes for each value
	 * inside it. The nested one has 10 values at the first level, 10 at the second and 200 at the third, so a count without
	 * the third level gives approximately 3,000 bytes.
	 */
	static Stream<Arguments> manyShortParts() {
		return Stream.of(
				arguments("200 secrets with 1 address each",
						numbers().mapToObj(number -> secret("s" + number, List.of("https://a:443"))).toList(), 46_000L),
				arguments("1 secret with 200 addresses",
						List.of(secret("s", numbers().mapToObj(number -> "http://a" + number + ":80").toList())),
						10_000L),
				arguments("200 values that are not secret",
						numbers().mapToObj(number -> variable("v" + number, 5)).toList(), 15_000L),
				arguments("1 list with 200 empty objects",
						List.of(variable("v", Collections.nCopies(200, Map.of()))), 10_000L),
				arguments("1 object with 200 numbers at its third level",
						List.of(variable("v", IntStream.range(10, 20)
							.boxed()
							.collect(Collectors.toMap(number -> "k" + number,
									_ -> Map.of("ids", Collections.nCopies(20, 5)))))),
						10_000L));
	}

	@Test
	void findForRunGivesTheValueOrOnlyTheSecretReferenceWithItsAddressesWhenTheRunCanUseTheGlobalVariables() {
		GlobalVariableForRun token = secret("token", List.of("https://chat.example.com:443", "http://localhost:8080"));
		theRunCanUse(variable("team", "Support"), variable("nothing", null), token);

		assertThat(runGlobalVariables.findForRun(owner, WORKFLOW, List.of("team", "nothing", "token"), NO_LIMIT))
			.isEqualTo(Map.of(
					"team", new RunGlobalVariable.Usable(new GlobalVariableData("Support", null, Set.of()), null),
					"nothing", new RunGlobalVariable.Usable(new GlobalVariableData(null, null, Set.of()), null),
					"token", new RunGlobalVariable.Usable(new GlobalVariableData(null, null,
							Set.of("https://chat.example.com:443", "http://localhost:8080")), token.secret())));
	}

	/** A log line can show the text of a record. */
	@Test
	void toStringShowsNoValueWhenAGlobalVariableForARunHasOne() {
		assertThat(variable("team", "Support").toString()).doesNotContain("Support");
		assertThat(new RunGlobalVariable.Usable(new GlobalVariableData("Support", null, Set.of()), null).toString())
			.doesNotContain("Support");
	}

	/**
	 * The read for this owner and this workflow gives the global variables in this order, and only the ones among the
	 * names.
	 */
	private void theRunCanUse(GlobalVariableForRun... stored) {
		willAnswer(call -> {
			Collection<String> names = call.getArgument(2);
			Consumer<GlobalVariableForRun> action = call.getArgument(3);
			Arrays.stream(stored).filter(variable -> names.contains(variable.name())).forEach(action);
			return null;
		}).given(variables).forEachForRun(eq(owner), eq(WORKFLOW), anyCollection(), any());
	}

	private static GlobalVariableForRun variable(String name, Object value) {
		return new GlobalVariableForRun(name, value, null, List.of());
	}

	private static GlobalVariableForRun secret(String name, List<String> addresses) {
		return new GlobalVariableForRun(name, null, new SecretReference(TenantId.of("acme"), "id-of-" + name), addresses);
	}

	/** 200 numbers with 3 digits. */
	private static IntStream numbers() {
		return IntStream.range(100, 300);
	}

}
