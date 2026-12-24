package io.opencelium.execution.testsupport.fixture;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

/** The JSON values of a run, from the JSON text that a test shows. */
public final class JsonFixture {

	/** Gives a value as the value of an answer has it: a number keeps each digit. */
	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private JsonFixture() {
	}

	/** @return the value of the JSON text: a map, a list, a text, a number, a boolean or {@code null} */
	public static Object valueOf(String json) {
		try {
			return JSON.readValue(json, Object.class);
		}
		catch (JsonProcessingException notJson) {
			throw new IllegalArgumentException("This text is not JSON: " + json, notJson);
		}
	}

}
