package io.opencelium.core.connector.values;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The values of a connector as core keeps them. A log line can show the text of a record, so the text of the stored
 * values shows no stored text: a stored text can be the value of an item that the invoker protects now, and each
 * other stored text can be an address of the external system.
 */
class StoredValuesTest {

	@Test
	void toStringShowsNoStoredTextWhenATextIsTheValueOfAnItemThatIsProtectedNow() {
		String team = "Key-" + UUID.randomUUID();
		StoredValues stored = new StoredValues(Map.of("url", "https://desk.example.org", "team", team),
				Set.of("apiKey"));

		assertThat(stored.toString()).as("the text of the stored values").doesNotContain(team)
			.doesNotContain("https://desk.example.org");
	}

}
