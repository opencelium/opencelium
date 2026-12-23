package io.opencelium.core.connector.store;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import io.opencelium.core.connector.shared.TestReason;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.shared.TestStatus;

import static org.assertj.core.api.Assertions.assertThat;

/** The stored form of the result of a connector test. */
class StoredTestTest {

	/** The message can name the path of an error condition, and a filter in the path can hold a credential. */
	@Test
	void toStringShowsTheReasonAndNoPartOfTheMessageWhenTheTestFailed() {
		String value = "user-in-the-filter";
		TestResult result = new TestResult(TestStatus.DOWN, Instant.parse("2026-12-16T08:30:00Z"),
				TestReason.ERROR_CONDITION, 200, null, "It applies at body.$.errors[?(@.user == '" + value + "')].");

		String text = ConnectorDocument.StoredTest.of(result, 3).toString();

		assertThat(text).contains("error-condition").doesNotContain(value);
	}

}
