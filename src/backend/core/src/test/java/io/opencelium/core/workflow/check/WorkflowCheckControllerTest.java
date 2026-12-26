package io.opencelium.core.workflow.check;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.store.WorkflowService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * The parts of the check endpoint that a request of a full-application test does not reach: how much of a body that is
 * too large the endpoint reads, and the response and the log line of an unexpected error. Also the JSON form of an error:
 * only the error of an expression has the field {@code position}, the index of the incorrect character from 0.
 * <p>
 * The slice has only the endpoint, without a security filter chain and without a tenant.
 */
@WebMvcTest(controllers = WorkflowCheckController.class,
		// The application has no Spring Security user with a generated password, and the slice has none too.
		excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class,
		// The tenant filter needs the tenant runner, and the slice runs without filters.
		excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
				pattern = "io\\.opencelium\\.core\\.tenant\\..*"))
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class WorkflowCheckControllerTest {

	/** The largest body: 5 MB. */
	private static final int LIMIT_BYTES = 5_242_880;

	private static final UserPrincipal SENDER = new UserPrincipal("user-1", TenantId.SELF_HOST, "session-1", Set.of());

	/** The workflows of the endpoint in the slice. */
	@MockitoBean
	WorkflowService workflows;

	@Autowired
	MockMvcTester mvc;

	/** No call of this controller gets to the workflows: the endpoint refuses each body before that. */
	private final WorkflowCheckController controller = new WorkflowCheckController(mock(WorkflowService.class));

	/** The workflows examine the body with the real rules, as for a new workflow. The parallel has an unknown field. */
	@Test
	void checkGivesThePositionOnlyAtTheErrorOfTheExpressionWhenAnotherNodeIsIncorrectToo() {
		given(workflows.check(any(), any())).willAnswer(check -> Optional.of(WorkflowRules
			.examineNew(check.getArgument(1), new AdminSettings(null, 24, true, 10), UnaryOperator.identity(),
					UnaryOperator.identity(), (_, _) -> Map.of(), Optional.empty())
			.toResponse()));
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", "{ \"type\": \"if\", \"condition\": \"{#webhook.body.$.limit} = 5\" }");
		nodes.put("parallel_1", "{ \"type\": \"parallel\", \"colour\": \"red\" }");

		MvcTestResult check = mvc.post().uri(WorkflowRequests.CHECK_PATH).contentType(MediaType.APPLICATION_JSON)
			.content(WorkflowFixture.withNodes(nodes).toString()).exchange();

		assertThat(check).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(check), "$.errors");
		assertThat(errors).as("the errors").hasSize(2)
			.anySatisfy(error -> assertThat(error).containsOnlyKeys("alias", "path", "code", "message", "position")
				.containsEntry("alias", "if_1")
				.containsEntry("path", "/draft/nodes/if_1/condition")
				.containsEntry("code", "invalid-expression")
				.containsEntry("position", 24))
			.anySatisfy(error -> assertThat(error).containsOnlyKeys("alias", "path", "code", "message")
				.containsEntry("alias", "parallel_1")
				.containsEntry("code", "unknown-field"));
	}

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
