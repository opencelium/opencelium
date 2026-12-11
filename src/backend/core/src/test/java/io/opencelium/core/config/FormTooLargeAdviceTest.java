package io.opencelium.core.config;

import org.apache.tomcat.util.http.InvalidParameterException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The servlet container refuses to read a form body above its limit. That request gets the status code 413 and the
 * error {@code body-too-large}, and the response names no part of the text of the refusal. Each other refusal of the
 * container to read the parameters goes on to the default handling.
 */
class FormTooLargeAdviceTest {

	private final FormTooLargeAdvice advice = new FormTooLargeAdvice();

	@Test
	void refuseGivesBodyTooLargeWhenTheContainerRefusedABodyThatIsTooLarge() {
		InvalidParameterException refusal = new InvalidParameterException("internal text of the container",
				HttpStatus.CONTENT_TOO_LARGE.value());

		ResponseEntity<ProblemDetail> response = advice.refuse(refusal);

		assertThat(response.getStatusCode()).as("the status code").isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
		ProblemDetail problem = response.getBody();
		assertThat(problem).as("the problem").isNotNull();
		assertThat(problem.getStatus()).as("the status code of the problem").isEqualTo(413);
		assertThat(problem.getProperties()).as("the properties of the problem").containsEntry("code", "body-too-large");
		assertThat(problem.getDetail()).as("the detail").isNotBlank().doesNotContain("internal text");
	}

	@Test
	void refuseThrowsTheRefusalAgainWhenTheContainerRefusedForAnotherReason() {
		InvalidParameterException refusal = new InvalidParameterException("internal text of the container");

		assertThatThrownBy(() -> advice.refuse(refusal)).isSameAs(refusal);
	}

}
