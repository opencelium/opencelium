package io.opencelium.core.connector.runs;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.connector.ConnectorLimits.Pace;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.core.authz.RunOwner;
import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.store.ConnectorForRun;
import io.opencelium.core.connector.store.ConnectorService;
import io.opencelium.core.connector.values.ConnectorValues;
import io.opencelium.core.connector.values.StoredValues;
import io.opencelium.core.connector.variables.ConnectorReferences;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.InvokerRunParts;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.proxy.EffectiveProxyService;
import io.opencelium.core.proxy.ProxyForRun;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariable;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

/**
 * The data of the connectors of 1 start has a limit, so that a workflow with many large connectors cannot use the memory of
 * core. After the limit, the start gets no more data, but still each reason against a connector. All connectors of a start
 * get the same global proxy, also when an admin changes it during the start.
 * <p>
 * A secret counts before core reads it, with its item name, the shortest ciphertext and 100 bytes. A value that core keeps
 * as a text of a protected item counts with its length.
 * <p>
 * Each connector has the invoker {@code invoker-1} with the public item {@code text}, which is required, if a test does not
 * say another config.
 */
class RunConnectorsTest {

	private static final String INVOKER = "invoker-1";

	private static final int NO_LIMIT = Integer.MAX_VALUE;

	private final RunOwner owner = mock(RunOwner.class);

	private final ConnectorService connectors = mock(ConnectorService.class);

	private final InvokerItems invokerItems = mock(InvokerItems.class);

	private final EffectiveProxyService proxies = mock(EffectiveProxyService.class);

	private final ConnectorGlobalVariables globalVariables = mock(ConnectorGlobalVariables.class);

	private final RunConnectors runConnectors = new RunConnectors(connectors, invokerItems, new ConnectorValues(),
			new ConnectorReferences(globalVariables), proxies);

	@BeforeEach
	void theOwnerCanUseEachConnectorAndEachOneInheritsTheProxy() {
		given(connectors.invokerKeysForRun(any(), anyCollection())).willAnswer(call -> call
			.<Collection<String>>getArgument(1)
			.stream()
			.collect(Collectors.toMap(Function.identity(), _ -> INVOKER)));
		given(invokerItems.runPartsWithoutAccessLevel(any(), any()))
			.willReturn(new InvokerRunParts(List.of(new InvokerItem("text", ItemAccess.PUBLIC, true, null)),
					List.of(new ConfigItem("text", "public", null, null, null, null)), List.of(), List.of(), Map.of()));
		given(proxies.readGlobalProxy()).willReturn(Optional.empty());
		given(proxies.effectiveProxyForRun(any(), any(), any(), any(), any()))
			.willAnswer(call -> call.<Supplier<Optional<ProxyForRun>>>getArgument(4).get());
	}

	/** The data of a connector has a little more than its text, so 2 texts of 10,000 characters are below 25,000 bytes. */
	@Test
	void findForRunKeepsNoMoreDataAndStillFindsAMissingValueWhenTheDataIsAboveTheLimit() {
		theDatabaseHas(connector("a", "x".repeat(10_000)), connector("b", "x".repeat(10_000)),
				connector("c", "x".repeat(10_000)), connector("d", "x"), connector("e", null));
		RunGathering run = run(25_000, "a", "b", "c", "d", "e");

		Map<String, RunConnector> first = runConnectors.findForRun(run, List.of("a", "b", "c"), NO_LIMIT);
		Map<String, RunConnector> second = runConnectors.findForRun(run, List.of("d", "e"), NO_LIMIT);

		assertThat(first.get("a")).isInstanceOf(RunConnector.Usable.class);
		assertThat(first.get("b")).isInstanceOf(RunConnector.Usable.class);
		assertThat(first.get("c")).as("the connector that goes above the limit").isEqualTo(new RunConnector.AboveLimit());
		assertThat(second.get("d")).as("a small connector after the limit").isEqualTo(new RunConnector.AboveLimit());
		assertThat(second.get("e")).as("a connector without its required value after the limit")
			.isEqualTo(new RunConnector.ValuesMissing(List.of("text")));
	}

	@Test
	void findForRunGivesTheLimitsOnlyWhenTheConnectorHasThem() {
		ConnectorLimits limits = new ConnectorLimits(5, new Pace(100, 60));
		theDatabaseHas(new ConnectorForRun("a", "anna", 30, true, new StoredValues(Map.of("text", "x"), Set.of()),
				List.of(), ConnectorProxy.INHERIT, Map.of(), null, limits), connector("b", "x"));

		Map<String, RunConnector> found = runConnectors.findForRun(run(10_000, "a", "b"), List.of("a", "b"), NO_LIMIT);

		assertThat(limitsOf(found.get("a"))).as("the limits of the first connector").isEqualTo(limits);
		assertThat(limitsOf(found.get("b"))).as("the limits of a connector without them").isNull();
	}

	/** 200 addresses with 15 bytes of JSON each: as text they are far below the limit, but not in memory. */
	@Test
	void findForRunKeepsNoDataWhenManyShortAddressesNeedMoreMemoryThanTheLimit() {
		List<String> addresses = IntStream.range(100, 300).mapToObj(number -> "http://a" + number).toList();
		theDatabaseHas(new ConnectorForRun("a", "anna", 30, true, new StoredValues(Map.of("text", "x"), Set.of()),
				addresses, ConnectorProxy.INHERIT, Map.of(), null, null));

		assertThat(runConnectors.findForRun(run(10_000, "a"), List.of("a"), NO_LIMIT))
			.isEqualTo(Map.of("a", new RunConnector.AboveLimit()));
		assertThat(runConnectors.findForRun(run(30_000, "a"), List.of("a"), NO_LIMIT).get("a"))
			.isInstanceOf(RunConnector.Usable.class);
	}

	/** The first read shows that the config of the items alone is below the limit. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("connectorsWithSecrets")
	void findForRunKeepsNoDataWhenTheSecretsOfAConnectorNeedMoreMemoryThanTheLimit(String description,
			List<String> items, ConnectorForRun connector, int limit) {
		given(invokerItems.runPartsWithoutAccessLevel(any(), any())).willReturn(invokerWithProtected(items));

		theDatabaseHas(connector("a", null));
		assertThat(runConnectors.findForRun(run(limit, "a"), List.of("a"), NO_LIMIT).get("a"))
			.as("the connector without a value").isInstanceOf(RunConnector.Usable.class);

		theDatabaseHas(connector);
		assertThat(runConnectors.findForRun(run(limit, "a"), List.of("a"), NO_LIMIT)).as(description)
			.isEqualTo(Map.of("a", new RunConnector.AboveLimit()));
		assertThat(runConnectors.findForRun(run(4 * limit, "a"), List.of("a"), NO_LIMIT).get("a"))
			.as("the same connector with a high limit").isInstanceOf(RunConnector.Usable.class);
	}

	/** The config of 200 items has approximately 20,000 bytes, and their secrets count approximately 30,000 bytes more. */
	static Stream<Arguments> connectorsWithSecrets() {
		Map<String, SecretReference> secrets = IntStream.range(100, 300)
			.mapToObj(number -> "s" + number)
			.collect(Collectors.toMap(Function.identity(),
					item -> new SecretReference(TenantId.of("acme"), "id-of-" + item)));
		return Stream.of(
				arguments("200 secrets with short names", List.copyOf(secrets.keySet()),
						new ConnectorForRun("a", "anna", 30, true, new StoredValues(Map.of(), secrets.keySet()),
								List.of(), ConnectorProxy.INHERIT, secrets, null, null),
						35_000),
				arguments("a long text of an item that is protected now", List.of("text"),
						connector("a", "x".repeat(10_000)), 5_000));
	}

	@Test
	void findForRunGivesEachConnectorTheSameGlobalProxyWhenAnAdminChangesItDuringTheStart() {
		ProxyData before = new ProxyData("http://before.acme.com:3128", null, null, List.of());
		given(proxies.readGlobalProxy()).willReturn(Optional.of(new ProxyForRun(before, null)),
				Optional.of(new ProxyForRun(new ProxyData("http://after.acme.com:3128", null, null, List.of()), null)));
		theDatabaseHas(connector("a", "x"), connector("b", "x"), connector("c", "x"));
		RunGathering run = run(NO_LIMIT, "a", "b", "c");

		Map<String, RunConnector> first = runConnectors.findForRun(run, List.of("a", "b"), NO_LIMIT);
		Map<String, RunConnector> second = runConnectors.findForRun(run, List.of("c"), NO_LIMIT);

		assertThat(List.of(first.get("a"), first.get("b"), second.get("c"))).allSatisfy(
				found -> assertThat(((RunConnector.Usable) found).data().proxy()).isEqualTo(before));
	}

	/**
	 * The value of 20,000 characters is below the limit, but not together with the 2 connectors that have it. A change
	 * of the global variable between the 2 calls has no effect, because the run reads it 1 time.
	 */
	@Test
	void findForRunReadsTheGlobalVariablesOneTimeAndStillFindsAReferenceThatIsNotUsableWhenTheyAreAboveTheLimit() {
		given(connectors.globalVariablesForRun(any(), anyCollection()))
			.willReturn(Map.of("anna", Set.of("long", "gone")));
		given(globalVariables.findForOwners(any(), any())).willAnswer(call -> {
			String value = "x".repeat(20_000);
			boolean kept = call.<Predicate<String>>getArgument(1).test(value);
			ConnectorGlobalVariable answer = kept ? new ConnectorGlobalVariable.Text(value, "")
					: new ConnectorGlobalVariable.AboveLimit();
			return Map.of("anna", Map.of("long", answer, "gone", new ConnectorGlobalVariable.NotUsable()));
		});
		theDatabaseHas(connector("a", "{#global.long}"), connector("b", "{#global.long}"),
				connector("c", "{#global.gone}"));
		RunGathering run = run(50_000, "a", "b", "c");

		Map<String, RunConnector> first = runConnectors.findForRun(run, List.of("a", "b"), NO_LIMIT);
		Map<String, RunConnector> second = runConnectors.findForRun(run, List.of("c"), NO_LIMIT);

		assertThat(((RunConnector.Usable) first.get("a")).data().publicValues())
			.isEqualTo(Map.of("text", "x".repeat(20_000)));
		assertThat(first.get("b")).as("the connector that goes above the limit")
			.isEqualTo(new RunConnector.AboveLimit());
		assertThat(second.get("c")).as("the broken reference after the limit")
			.isEqualTo(new RunConnector.GlobalVariableNotUsable("text", "gone"));
		assertThat(runConnectors.findForRun(run(10_000, "a"), List.of("a"), NO_LIMIT))
			.as("a run whose limit is below the value alone").isEqualTo(Map.of("a", new RunConnector.AboveLimit()));
		then(globalVariables).should(times(2)).findForOwners(any(), any());
	}

	@Test
	void findForRunGivesNotUsableWhenTheConnectorIsDeletedAfterTheReadOfItsAccess() {
		theDatabaseHas();

		assertThat(runConnectors.findForRun(run(NO_LIMIT, "a"), List.of("a"), NO_LIMIT))
			.isEqualTo(Map.of("a", new RunConnector.NotUsable()));
	}

	/** The read gives the connectors in this order, and only the ones among the keys. */
	private void theDatabaseHas(ConnectorForRun... stored) {
		willAnswer(call -> {
			Collection<String> keys = call.getArgument(0);
			Consumer<ConnectorForRun> action = call.getArgument(1);
			Arrays.stream(stored).filter(connector -> keys.contains(connector.key())).forEach(action);
			return null;
		}).given(connectors).forEachForRun(anyCollection(), any());
	}

	private RunGathering run(long maxBytes, String... keys) {
		return new RunGathering(owner,
				Arrays.stream(keys).collect(Collectors.toMap(Function.identity(), _ -> Set.<String>of())), maxBytes);
	}

	private static @Nullable ConnectorLimits limitsOf(RunConnector connector) {
		assertThat(connector).isInstanceOf(RunConnector.Usable.class);
		return ((RunConnector.Usable) connector).data().limits();
	}

	private static ConnectorForRun connector(String key, String text) {
		return new ConnectorForRun(key, "anna", 30, true,
				new StoredValues(text == null ? Map.of() : Map.of("text", text), Set.of()), List.of(),
				ConnectorProxy.INHERIT, Map.of(), null, null);
	}

	/** The items are not required. */
	private static InvokerRunParts invokerWithProtected(List<String> items) {
		return new InvokerRunParts(
				items.stream().map(item -> new InvokerItem(item, ItemAccess.PROTECTED, false, null)).toList(),
				items.stream().map(item -> new ConfigItem(item, "protected", null, null, null, null)).toList(),
				List.of(), List.of(), Map.of());
	}

}
