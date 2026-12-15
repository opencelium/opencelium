package io.opencelium.core.connector.store;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The text of the body of a make. A log line or an exception can show the text of a body, and the body is not examined
 * yet, so it does not know which value is a protected value: its text shows no value, also no value in a JSON object
 * in the values, and no value of a field outside the body table.
 */
class MakeBodyTest {

	@Test
	void toStringShowsNoValueWhenTheBodyHasValues() {
		String publicValue = "https://desk-" + UUID.randomUUID() + ".example.org";
		String protectedValue = uniqueValue();
		String nestedValue = uniqueValue();
		String misplacedValue = uniqueValue();
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("name", "Desk Prod");
		fields.put("invoker", "invoker-1");
		fields.put("values",
				Map.of("url", publicValue, "apiKey", protectedValue, "team", Map.of("lead", nestedValue)));
		fields.put("apiKey", misplacedValue);

		String text = new MakeBody(fields).toString();

		assertThat(text).as("the text of the body").doesNotContain(publicValue)
			.doesNotContain(protectedValue)
			.doesNotContain(nestedValue)
			.doesNotContain(misplacedValue);
	}

	/** A value that occurs in no other place; letters, digits and hyphens only. */
	private static String uniqueValue() {
		return "Key-" + UUID.randomUUID();
	}

}
