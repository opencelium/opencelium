package io.opencelium.core.connector.test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.connector.values.StoredValues;
import io.opencelium.core.connector.variables.FilledConnector;
import io.opencelium.execution.testsupport.fixture.HashCodes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The values for the test request of a connector have the stored text of each public item. An OpenCelium user chooses the
 * names of the items, and many of them with 1 hash code do not make this slow.
 */
class RequestValuesTest {

	@Test
	void ofEndsInAShortTimeWhenManyPublicItemsHaveOneHashCode() {
		Map<String, String> texts = HashCodes.textsWithOneHashCode(131_072)
			.collect(Collectors.toMap(Function.identity(), name -> "blue"));
		List<ConfigItem> config = texts.keySet()
			.stream()
			.map(name -> new ConfigItem(name, "public", null, null, null, null))
			.toList();
		ConnectorForTest connector = new ConnectorForTest("connector-1", "anna", "invoker-1", 30, true,
				new StoredValues(texts, Set.of()), Set.of(), Set.of(), 1, Map::of, ConnectorProxy.INHERIT, () -> null);

		RequestValues values = assertTimeoutPreemptively(Duration.ofSeconds(5),
				() -> RequestValues.of(config, new FilledConnector.Filled(texts, Map.of(), Set.of()), connector,
						Map::of));

		assertThat(values.publicValues()).as("the public values").isEqualTo(texts);
	}

}
