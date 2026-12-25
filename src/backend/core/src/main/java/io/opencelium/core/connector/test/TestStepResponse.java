package io.opencelium.core.connector.test;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.connector.shared.TestResultResponse;

/**
 * The JSON form of 1 request of a connector test: an entry of the list {@code steps} of the response to a test. Each
 * field is in the body, also a field without a value: it is {@code null} then.
 *
 * @param kind       {@code step} for an authentication step, {@code test} for the test request
 * @param id         the step ID, or the ID of the test operation
 * @param name       the name, or {@code null}
 * @param outcome    {@code ok}, {@code kept} or {@code failed}
 * @param statusCode the status code, or {@code null}
 * @param durationMs the time until the full response in milliseconds, or {@code null}
 * @param reason     the reason of a failed request, or {@code null}
 * @param message    the message of the reason, or {@code null}
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "ConnectorTestStep", description = "1 request of a connector test: an authentication step or the test"
		+ " request. Each field is in the body, also a field with null. The entry holds no value of an item, no header"
		+ " and no body of the external system.")
record TestStepResponse(
		@Schema(description = "step for an authentication step, test for the test request.") String kind,
		@Schema(description = "The step ID of an authentication step, or the ID of the test operation.") String id,
		@Schema(description = "The name of the step or of the test operation; null when the invoker gives none.")
		String name,
		@Schema(description = "ok (the request got a response that is no failure), kept (the test did not send the step,"
				+ " because a kept value stands in for the values of its step items) or failed (the request failed with"
				+ " the reason of the entry; with incorrect-value, core did not send it).") String outcome,
		@Schema(description = "The status code of the response of the external system; null when no response came, and"
				+ " for kept.") Integer statusCode,
		@Schema(description = "The time from the send to the full response in milliseconds; null when no full response"
				+ " came (a connection, TLS certificate, proxy or time limit failure, a response body above the size limit,"
				+ " or incorrect-value), and for kept.") Long durationMs,
		@Schema(description = "The reason of a failed request: " + TestResultResponse.REASON_LIST
				+ "; null for ok and kept.") String reason,
		@Schema(description = "The fixed message of the reason, as the field message of the result gives it; null for ok"
				+ " and kept.") String message) {

	/** @param step the request of the test */
	static TestStepResponse of(TestStep step) {
		return new TestStepResponse(step.kind().text(), step.id(), step.name(), step.outcome().text(),
				step.statusCode(), step.durationMs(), step.reason() == null ? null : step.reason().text(),
				step.message());
	}

	/** Without the name and the message: the response to a test shows each entry in its own text. */
	@Override
	public String toString() {
		return "TestStepResponse[kind=" + kind + ", id=" + id + ", outcome=" + outcome
				+ ", statusCode=" + statusCode + ", durationMs=" + durationMs + ", reason=" + reason + "]";
	}

}
