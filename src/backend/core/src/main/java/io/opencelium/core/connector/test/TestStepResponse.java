package io.opencelium.core.connector.test;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.connector.shared.TestResultResponse;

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

	static TestStepResponse of(TestStep step) {
		return new TestStepResponse(step.kind().text(), step.id(), step.name(), step.outcome().text(),
				step.statusCode(), step.durationMs(), step.reason() == null ? null : step.reason().text(),
				step.message());
	}

	/** Without the message: it can name a path, and the filter of a path can hold a credential. */
	@Override
	public String toString() {
		return "TestStepResponse[kind=" + kind + ", id=" + id + ", outcome=" + outcome
				+ ", statusCode=" + statusCode + ", durationMs=" + durationMs + ", reason=" + reason + "]";
	}

}
