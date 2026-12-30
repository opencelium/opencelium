package io.opencelium.core.connector.store;

import java.time.Instant;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.connector.shared.TestReason;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.shared.TestStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

/** The stored form of the result of a connector test. */
class StoredTestTest {

	private static final TestResult OK = new TestResult(TestStatus.OK, Instant.parse("2026-12-16T08:30:00Z"), null, 200,
			null, null);

	/** The message can name the path of an error condition, and a filter in the path can hold a credential. */
	@Test
	void toStringShowsTheReasonAndNoPartOfTheMessageWhenTheTestFailed() {
		String value = "user-in-the-filter";
		TestResult result = new TestResult(TestStatus.DOWN, Instant.parse("2026-12-16T08:30:00Z"),
				TestReason.ERROR_CONDITION, 200, null, "It applies at body.$.errors[?(@.user == '" + value + "')].");

		String text = ConnectorDocument.StoredTest.of(result, 3, Map.of()).toString();

		assertThat(text).contains("error-condition").doesNotContain(value);
	}

	@Test
	void resultForGivesTheResultWhenTheInvokerAndEachGlobalVariableAreAsTheTestUsedThem() {
		ConnectorDocument.StoredTest stored = ConnectorDocument.StoredTest.of(OK, 3,
				Map.of("deskUrl", "id-1", "deskTeam", "id-2"));

		assertThat(stored.resultFor(3L, Map.of("deskTeam", "id-2", "deskUrl", "id-1"))).isEqualTo(OK);
	}

	@ParameterizedTest
	@MethodSource("statesAfterAChange")
	void resultForGivesNotTestedWhenTheInvokerOrAGlobalVariableChangedAfterTheTest(@Nullable Long invokerRevision,
			Map<String, String> valueIds) {
		ConnectorDocument.StoredTest stored = ConnectorDocument.StoredTest.of(OK, 3,
				Map.of("deskUrl", "id-1", "deskTeam", "id-2"));

		assertThat(stored.resultFor(invokerRevision, valueIds)).isEqualTo(TestResult.NOT_TESTED);
	}

	static Stream<Arguments> statesAfterAChange() {
		Map<String, String> sameValues = Map.of("deskUrl", "id-1", "deskTeam", "id-2");
		return Stream.of(
				argumentSet("a new value of the first global variable", 3L,
						Map.of("deskUrl", "id-3", "deskTeam", "id-2")),
				argumentSet("a new value of the second global variable", 3L,
						Map.of("deskUrl", "id-1", "deskTeam", "id-3")),
				argumentSet("a change of the invoker", 4L, sameValues),
				argumentSet("a delete of the invoker", null, sameValues));
	}

	@Test
	void resultForGivesTheResultOnlyWithoutAGlobalVariableWhenTheStoredTestHasNoValueId() {
		ConnectorDocument.StoredTest stored = ConnectorDocument.StoredTest.of(OK, 3, Map.of());

		assertThat(stored.resultFor(3L, Map.of())).isEqualTo(OK);
		assertThat(stored.resultFor(3L, Map.of("deskTeam", ""))).isEqualTo(TestResult.NOT_TESTED);
		assertThat(stored.resultFor(3L, Map.of("deskTeam", "id-1"))).isEqualTo(TestResult.NOT_TESTED);
	}

	/** The empty value ID is the one of a stored global variable that never got a value ID. */
	@Test
	void resultForGivesTheResultOnlyUntilTheNewValueWhenTheTestUsedAnEmptyValueId() {
		ConnectorDocument.StoredTest stored = ConnectorDocument.StoredTest.of(OK, 3, Map.of("deskTeam", ""));

		assertThat(stored.resultFor(3L, Map.of("deskTeam", ""))).isEqualTo(OK);
		assertThat(stored.resultFor(3L, Map.of("deskTeam", "id-1"))).isEqualTo(TestResult.NOT_TESTED);
	}

}
