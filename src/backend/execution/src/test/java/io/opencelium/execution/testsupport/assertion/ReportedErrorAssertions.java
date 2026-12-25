package io.opencelium.execution.testsupport.assertion;

import java.util.List;
import java.util.stream.Stream;

import io.opencelium.common.transport.ReportedError;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Compares the errors that the engine reports for a run with literals. */
public final class ReportedErrorAssertions {

	private ReportedErrorAssertions() {
	}

	/**
	 * Asserts that the run has exactly these errors, in any order, and that each one has a message. No error shows a text
	 * with {@link NodeAssertions#HIDDEN}, which the tests put into the values of a workflow.
	 *
	 * @param expected the alias, the path and the code of each error, for example
	 *                 {@code createCI_1 /draft/nodes/createCI_1/method incorrect-value}
	 */
	public static void assertErrors(List<ReportedError> errors, String... expected) {
		assertEquals(Stream.of(expected).sorted().toList(),
				errors.stream().map(error -> error.alias() + " " + error.path() + " " + error.code()).sorted().toList());
		assertAll(errors.stream()
			.map(error -> () -> assertAll(
					() -> assertFalse(error.message() == null || error.message().isBlank(), "no message in " + error),
					() -> assertFalse(error.toString().contains(NodeAssertions.HIDDEN),
							"a value of the workflow in " + error))));
	}

}
