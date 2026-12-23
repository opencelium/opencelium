package io.opencelium.core.workflow.check;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.workflow.store.WorkflowService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The parts of the check endpoint that a request of a full-application test does not reach: how much of a body that is
 * too large the endpoint reads, and the response and the log line of an unexpected error.
 */
@ExtendWith(OutputCaptureExtension.class)
class WorkflowCheckControllerTest {

	/** The largest body: 5 MB. */
	private static final int LIMIT_BYTES = 5_242_880;

	private static final UserPrincipal SENDER = new UserPrincipal("user-1", TenantId.SELF_HOST, "session-1", Set.of());

	/** No test here gets to the workflows: the endpoint refuses each body before that. */
	private final WorkflowCheckController controller = new WorkflowCheckController(mock(WorkflowService.class));

	@Test
	void checkReadsNothingWhenTheContentLengthIsAboveTheLimit() throws IOException {
		InputStream body = new ByteArrayInputStream(new byte[LIMIT_BYTES + 1]);

		ResponseEntity<?> response = controller.check(SENDER, "application/json", LIMIT_BYTES + 1L, body);

		assertProblem(response, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(body.available()).as("the bytes that the endpoint did not read").isEqualTo(LIMIT_BYTES + 1);
	}

	@Test
	void checkReadsOneByteMoreThanTheLimitWhenALargerBodyHasNoContentLength() throws IOException {
		InputStream body = new ByteArrayInputStream(new byte[2 * LIMIT_BYTES]);

		ResponseEntity<?> response = controller.check(SENDER, "application/json", null, body);

		assertProblem(response, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(body.available()).as("the bytes that the endpoint did not read").isEqualTo(LIMIT_BYTES - 1);
	}

	@ParameterizedTest(name = "{0}")
	@NullSource
	@ValueSource(strings = { "text/plain", "application/xml", "application/merge-patch+json", "no media type" })
	void checkGivesStatus415AndReadsNothingWhenTheMediaTypeIsNotJson(String contentType) throws IOException {
		InputStream body = new ByteArrayInputStream(new byte[] { '{', '}' });

		ResponseEntity<?> response = controller.check(SENDER, contentType, 2L, body);

		assertProblem(response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertThat(body.available()).as("the bytes that the endpoint did not read").isEqualTo(2);
	}

	@Test
	void checkFailedShowsOnlyTheClassInTheLogWhenTheExceptionHoldsAValue(CapturedOutput output) {
		String value = "Marker" + UUID.randomUUID();

		ResponseEntity<ProblemDetail> response = controller.checkFailed(new IllegalStateException(value));

		assertProblem(response, HttpStatus.INTERNAL_SERVER_ERROR, "check-failed");
		assertThat(response.getBody().toString()).as("the response").doesNotContain(value);
		assertThat(output.getAll()).as("the log").contains("java.lang.IllegalStateException").doesNotContain(value);
	}

	private static void assertProblem(ResponseEntity<?> response, HttpStatus status, String code) {
		assertThat(response.getStatusCode()).isEqualTo(status);
		assertThat(response.getBody()).isInstanceOfSatisfying(ProblemDetail.class,
				problem -> assertThat(problem.getProperties()).containsEntry("code", code));
	}

}
