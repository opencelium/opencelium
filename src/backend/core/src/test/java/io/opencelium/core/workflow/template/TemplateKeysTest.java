package io.opencelium.core.workflow.template;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.workflow.shared.WorkflowBody;

import static org.assertj.core.api.Assertions.assertThat;

class TemplateKeysTest {

	@Test
	void ofGivesTheKeysInTheirOrderWhenTheBodyIsCorrect() {
		assertThat(TemplateKeys.of(body(List.of("b2e907", "a81f3c"))))
			.contains(new TemplateKeys(List.of("b2e907", "a81f3c")));
	}

	@Test
	void ofGivesEachKey1TimeWhenTheBodyNamesAKey2Times() {
		assertThat(TemplateKeys.of(body(List.of("a81f3c", "b2e907", "a81f3c"))))
			.contains(new TemplateKeys(List.of("a81f3c", "b2e907")));
	}

	@ParameterizedTest(name = "{0} keys")
	@ValueSource(ints = { 1, 100 })
	void ofGivesTheKeysWhenTheBodyHas1To100(int count) {
		assertThat(TemplateKeys.of(body(keys(count)))).contains(new TemplateKeys(keys(count)));
	}

	@ParameterizedTest(name = "{0} keys")
	@ValueSource(ints = { 0, 101 })
	void ofGivesNothingWhenTheNumberOfTheKeysIsOutsideTheLimits(int count) {
		assertThat(TemplateKeys.of(body(keys(count)))).isEmpty();
	}

	@Test
	void ofGivesTheKeysWhen101EntriesName100DifferentKeys() {
		List<String> entries = Stream.concat(keys(100).stream(), Stream.of("key-1")).toList();

		assertThat(TemplateKeys.of(body(entries))).contains(new TemplateKeys(keys(100)));
	}

	@Test
	void ofGivesNothingWhenTheBodyHasNoKeys() {
		assertThat(TemplateKeys.of(new WorkflowBody(Map.of()))).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesThatAreNoListOfTexts")
	void ofGivesNothingWhenTheValueIsNotAListOfTexts(@Nullable Object keys) {
		assertThat(TemplateKeys.of(body(keys))).isEmpty();
	}

	static Stream<@Nullable Object> valuesThatAreNoListOfTexts() {
		return Stream.of(null, "a81f3c", 42, Map.of("key", "a81f3c"), List.of(42), List.of("a81f3c", 42),
				Arrays.asList("a81f3c", null), List.of(List.of("a81f3c")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "Keys", "key", "force" })
	void ofGivesNothingWhenTheBodyHasAnUnknownField(String field) {
		assertThat(TemplateKeys.of(new WorkflowBody(Map.of("keys", List.of("a81f3c"), field, List.of("b2e907")))))
			.isEmpty();
	}

	private static WorkflowBody body(@Nullable Object keys) {
		Map<String, Object> fields = new HashMap<>();
		fields.put("keys", keys);
		return new WorkflowBody(fields);
	}

	private static List<String> keys(int count) {
		return IntStream.rangeClosed(1, count).mapToObj(number -> "key-" + number).toList();
	}

}
