package io.opencelium.core.variables.connectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

import org.junit.jupiter.api.Test;

import io.opencelium.core.variables.store.GlobalVariableForConnector;
import io.opencelium.core.variables.store.GlobalVariablesForConnectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

/// The connectors of 1 run can have different owners, and their global variables together can be too large for the
/// memory.
class ConnectorGlobalVariablesTest {

	private static final Map<String, Set<String>> NAMES = Map.of("anna", Set.of("team", "port", "token"), "bea",
			Set.of("team", "port", "unknown"));

	private final GlobalVariablesForConnectors stored = mock(GlobalVariablesForConnectors.class);

	private final ConnectorGlobalVariables variables = new ConnectorGlobalVariables(stored);

	@Test
	void findForOwnersCountsEachTextOneTimeAndGivesEachOwnerItsOwnAnswerWhenTwoOwnersNameTheSameGlobalVariable() {
		theDatabaseHas();
		List<String> counted = new ArrayList<>();

		assertThat(variables.findForOwners(NAMES, counted::add)).isEqualTo(Map.of(
				"anna", Map.of("team", new ConnectorGlobalVariable.Text("blue", ""), "port",
						new ConnectorGlobalVariable.Text("8443", ""), "token", new ConnectorGlobalVariable.Secret("")),
				"bea", Map.of("team", new ConnectorGlobalVariable.Text("blue", ""), "port",
						new ConnectorGlobalVariable.NotUsable(), "unknown", new ConnectorGlobalVariable.NotUsable())));
		assertThat(counted).containsExactly("blue", "8443");
	}

	@Test
	void findForOwnersGivesNoTextAndStillFindsANameThatIsNotUsableWhenTheCallerKeepsNoMoreText() {
		theDatabaseHas();

		assertThat(variables.findForOwners(NAMES, "blue"::equals)).isEqualTo(Map.of(
				"anna", Map.of("team", new ConnectorGlobalVariable.Text("blue", ""), "port",
						new ConnectorGlobalVariable.AboveLimit(), "token", new ConnectorGlobalVariable.Secret("")),
				"bea", Map.of("team", new ConnectorGlobalVariable.Text("blue", ""), "port",
						new ConnectorGlobalVariable.NotUsable(), "unknown", new ConnectorGlobalVariable.NotUsable())));
	}

	@Test
	void valueIdsWithoutAccessLevelGivesTheEmptyValueIdForANameWhenNoGlobalVariableHasIt() {
		given(stored.valueIdsWithoutAccessLevel(Set.of("team", "unknown"))).willReturn(Map.of("team", "id-1"));

		assertThat(variables.valueIdsWithoutAccessLevel(Set.of("team", "unknown")))
			.isEqualTo(Map.of("team", "id-1", "unknown", ""));
	}

	/// Only `anna` can use `port` and the secret `token`.
	private void theDatabaseHas() {
		willAnswer(call -> {
			BiConsumer<GlobalVariableForConnector, Set<String>> action = call.getArgument(1);
			action.accept(new GlobalVariableForConnector("team", false, "blue", ""), Set.of("anna", "bea"));
			action.accept(new GlobalVariableForConnector("port", false, 8443, ""), Set.of("anna"));
			action.accept(new GlobalVariableForConnector("token", true, null, ""), Set.of("anna"));
			return null;
		}).given(stored).forEachUsableByOwners(eq(NAMES), any());
	}

}
