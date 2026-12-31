package io.opencelium.execution.testsupport.assertion;

import java.util.List;

import io.opencelium.common.transport.RequestCounts;
import io.opencelium.execution.node.FailedPart;
import io.opencelium.execution.node.NodeResult;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/// The result of a node that sends its list in parts.
public final class SplitAssertions {

	private SplitAssertions() {
	}

	public static NodeResult.Divided divided(NodeResult result) {
		return assertInstanceOf(NodeResult.Divided.class, result);
	}

	/// An error is for example `request 1 STATUS_CODE 404`, `request 0 STATUS_CODE 403 login` or
	/// `request 1 element 4 ELEMENT_TOO_LARGE`.
	public static void assertDivided(int total, int done, int failed, List<String> errors, NodeResult result) {
		NodeResult.Divided divided = divided(result);
		assertAll(() -> assertEquals(new RequestCounts(total, done, failed), divided.requests(), "the requests"),
				() -> assertEquals(errors, divided.errors().stream().map(SplitAssertions::textOf).toList(), "the errors"));
	}

	private static String textOf(FailedPart error) {
		return "request " + error.request() + (error.element() == null ? "" : " element " + error.element()) + " "
				+ error.code() + (error.statusCode() == null ? "" : " " + error.statusCode())
				+ (error.step() == null ? "" : " " + error.step());
	}

}
