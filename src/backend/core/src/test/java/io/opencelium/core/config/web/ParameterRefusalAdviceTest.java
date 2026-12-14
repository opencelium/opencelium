package io.opencelium.core.config.web;

import org.apache.tomcat.util.http.InvalidParameterException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The servlet container refuses to read the parameters or the form body of a request: a form body above its limit, a
 * value with a broken escape, or too many parameters. The text of such a refusal can hold the name and the value of a
 * parameter, for example a password. A body that is too large gets the status code 413 and the error
 * {@code body-too-large}, and each other refusal gets 400 and {@code bad-request}. Neither the response nor the log
 * line holds the text of the refusal.
 */
@ExtendWith(OutputCaptureExtension.class)
class ParameterRefusalAdviceTest {

	private static final String TEXT = "Parameter [password] with value [Secret-Value-1%zz] has been ignored";

	private final ParameterRefusalAdvice advice = new ParameterRefusalAdvice();

	@Test
	void refuseGivesBodyTooLargeWhenTheContainerRefusedABodyThatIsTooLarge(CapturedOutput output) {
		ResponseEntity<ProblemDetail> response = advice
			.refuse(new InvalidParameterException(TEXT, HttpStatus.CONTENT_TOO_LARGE.value()));

		assertProblem(response, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(output).as("the log").contains("body-too-large").doesNotContain("Secret-Value-1");
	}

	@Test
	void refuseGivesBadRequestWhenTheContainerRefusedAValueWithABrokenEscape(CapturedOutput output) {
		ResponseEntity<ProblemDetail> response = advice
			.refuse(new InvalidParameterException(TEXT, HttpStatus.BAD_REQUEST.value()));

		assertProblem(response, HttpStatus.BAD_REQUEST, "bad-request");
		assertThat(output).as("the log").contains("bad-request").doesNotContain("Secret-Value-1");
	}

	private static void assertProblem(ResponseEntity<ProblemDetail> response, HttpStatus status, String code) {
		assertThat(response.getStatusCode()).as("the status code").isEqualTo(status);
		ProblemDetail problem = response.getBody();
		assertThat(problem).as("the problem").isNotNull();
		assertThat(problem.getStatus()).as("the status code of the problem").isEqualTo(status.value());
		assertThat(problem.getProperties()).as("the properties of the problem").containsEntry("code", code);
		assertThat(problem.getDetail()).as("the detail").isNotBlank().doesNotContain("Secret-Value-1");
	}

}
