package io.opencelium.execution.testsupport.fixture;

import java.util.List;
import java.util.Optional;
import java.util.function.LongFunction;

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

	/** @return an empty list in other lists, with this number of levels in all; the outer list is the first level */
	public static List<Object> listsInEachOther(int levels) {
		List<Object> lists = List.of();
		for (int level = 1; level < levels; level++) {
			lists = List.of(lists);
		}
		return lists;
	}

	/** @return the compact JSON text of {@link #listsInEachOther} */
	public static String textOfListsInEachOther(int levels) {
		return "[".repeat(levels) + "]".repeat(levels);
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

	/**
	 * @param json the JSON object with the value of each input of a script
	 * @return the inputs as a script engine asks for them, without a look at its limit
	 */
	public static LongFunction<Optional<String>> inputsOf(String json) {
		return _ -> Optional.of(json);
	}

}
