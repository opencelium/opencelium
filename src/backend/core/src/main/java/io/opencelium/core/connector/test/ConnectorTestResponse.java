package io.opencelium.core.connector.test;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.shared.TestResultResponse;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "ConnectorTestResponse", description = "The response to a test of a connector: the result of the test"
		+ " and the list of its requests. Each field is in the body, also a field with null. The response holds no value"
		+ " of an item, no header and no body of the external system.")
record ConnectorTestResponse(@Schema(description = TestResultResponse.STATUS_DESCRIPTION) String status,
		@Schema(description = TestResultResponse.TESTED_AT_DESCRIPTION) String testedAt,
		@Schema(description = TestResultResponse.REASON_DESCRIPTION) String reason,
		@Schema(description = TestResultResponse.STATUS_CODE_DESCRIPTION) Integer statusCode,
		@Schema(description = TestResultResponse.STEP_DESCRIPTION) String step,
		@Schema(description = TestResultResponse.MESSAGE_DESCRIPTION) String message,
		@Schema(description = "Each request of the test in its order: each authentication step that the test request"
				+ " needs, also a step that a kept value made unnecessary, and the test request. After a repeat because"
				+ " of the status code 401 of a kept value, the requests of the first attempt come first and the"
				+ " requests of the repeat follow. The read and the list do not show this field.")
		List<TestStepResponse> steps) {

	static ConnectorTestResponse of(TestResult result, List<TestStep> steps) {
		TestResultResponse shared = TestResultResponse.of(result);
		return new ConnectorTestResponse(shared.status(), shared.testedAt(), shared.reason(), shared.statusCode(),
				shared.step(), shared.message(), steps.stream().map(TestStepResponse::of).toList());
	}

	/** Without the message: it can name a path, and the filter of a path can hold a credential. */
	@Override
	public String toString() {
		return "ConnectorTestResponse[status=" + status + ", testedAt=" + testedAt + ", reason=" + reason
				+ ", statusCode=" + statusCode + ", step=" + step + ", steps=" + steps + "]";
	}

}
