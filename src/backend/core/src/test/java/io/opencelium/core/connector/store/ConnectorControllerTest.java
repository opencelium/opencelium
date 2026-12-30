package io.opencelium.core.connector.store;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.json.JSONException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.invoker.items.InvokerItem;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.invoker.items.InvokerParts;
import io.opencelium.core.invoker.items.ItemAccess;
import io.opencelium.core.proxy.EffectiveProxyService;
import io.opencelium.core.share.ShareService;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariables;
import io.opencelium.execution.authentication.AuthenticationRun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

/**
 * The endpoint of the make refuses a body before core keeps anything. A body larger than 256 KB (262,144 bytes) gets
 * the status code 413 and the error {@code body-too-large}. A body with a field that is not in the body table gets 400
 * and the error {@code invalid-connector}, and its field {@code errors} names each such field, also a field with a
 * JSON object. A body that the JSON parser refuses gets 400 and the error {@code invalid-connector-body}, with a
 * fixed text: the text of the parser can quote a value of the body, so no response and no log line holds it. A body
 * with another media type than JSON gets 415 and the error {@code unsupported-media-type}. An unexpected error of the
 * make gets 500 and the error {@code make-failed}, and the log line names only the class of the exception, because
 * the text of an exception can hold a value of the body.
 * <p>
 * The slice has the endpoint and each component of the connectors, with an OpenCelium user in the security context.
 * The items of the invoker, the secret storage, the usernames, the access control, the share service and the database
 * are mocks: no case of the slice keeps a connector. It has no security filter chain and no tenant.
 */
@WebMvcTest(controllers = ConnectorController.class,
		// The application has no Spring Security user with a generated password, and the slice has none too.
		excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class,
		// The make has components that are not web components, and the slice has each of them.
		includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
				pattern = "io\\.opencelium\\.core\\.connector\\..*"),
		// The tenant filter needs the tenant runner, and the slice runs without filters.
		excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
				pattern = "io\\.opencelium\\.core\\.tenant\\..*"))
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class ConnectorControllerTest {

	/** The limit of the body of a make: 256 KB. */
	private static final int LIMIT_BYTES = 256 * 1024;

	private static final String INVOKER_KEY = "invoker-1";

	private static final UserPrincipal OWNER = new UserPrincipal("user-1", TenantId.SELF_HOST, "session-1", Set.of());

	/** The items of the invoker of each body: each body gives the required items a value. */
	private static final List<InvokerItem> ITEMS = List.of(
			new InvokerItem("url", ItemAccess.PUBLIC, true, "https://desk.example.com"),
			new InvokerItem("apiKey", ItemAccess.PROTECTED, true, null));

	@MockitoBean
	InvokerItems invokerItems;

	@MockitoBean
	SecretProvider secrets;

	@MockitoBean
	UsernameLookup users;

	@MockitoBean
	ConnectorGlobalVariables globalVariables;

	@MockitoBean
	ResourceAccess access;

	@MockitoBean
	TenantDocuments tenantDocuments;

	@MockitoBean
	AuthenticationRun authenticationRun;

	@MockitoBean
	Clock clock;

	/** The slice loads the test of a connector, which asks for the effective proxy. */
	@MockitoBean
	EffectiveProxyService proxies;

	/** The slice loads each bean of the connectors, also a bean that creates an index at the start. */
	@MockitoBean(answers = Answers.RETURNS_DEEP_STUBS)
	MongoTemplate mongo;

	/** The slice loads each bean of the connectors, also the access endpoints, which call the share service. */
	@MockitoBean
	ShareService shares;

	@Autowired
	MockMvcTester mvc;

	private final String apiKey = "Key-" + UUID.randomUUID();

	@BeforeEach
	void logInTheOwnerOfAnInvoker() {
		SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(OWNER, null, List.of()));
		given(invokerItems.partsForView(any(), eq(INVOKER_KEY)))
			.willReturn(Optional.of(new InvokerParts(ITEMS, List.of())));
		given(users.usernamesOf(any())).willReturn(Map.of(OWNER.userId(), "alice"));
	}

	@AfterEach
	void logOut() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void makeGivesBodyTooLargeWithoutAValueOfTheBodyWhenTheBodyIsOneByteAboveTheLimitOf256Kb(CapturedOutput output) {
		byte[] body = padded(validBody().toString(), LIMIT_BYTES + 1);

		MvcTestResult make = make(body);

		LoginRequests.assertProblem(make, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(apiKey);
		assertThat(output.getAll()).as("the log").doesNotContain(apiKey);
	}

	/** The body is valid in each other field, so the unknown fields are the only errors. */
	@Test
	void makeGivesInvalidConnectorNamingEachFieldOutsideTheBodyTableWhenTheBodyHasSuchFields(CapturedOutput output) {
		ObjectNode body = validBody();
		body.put("timeoutSecond", 30);
		body.putObject("webhook").put("host", "hook.example.com");

		MvcTestResult make = make(body.toString().getBytes(StandardCharsets.UTF_8));

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-connector");
		List<String> fields = JsonPath.read(LoginRequests.bodyOf(make), "$.errors[*].field");
		assertThat(fields).as("the fields that the errors name").containsExactlyInAnyOrder("timeoutSecond", "webhook");
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(apiKey)
			.doesNotContain("hook.example.com");
		assertThat(output.getAll()).as("the log").doesNotContain(apiKey);
	}

	/**
	 * The JSON parser names the token that it cannot read: here a protected value without quotes. 2 different refused
	 * bodies get the same response, so the response holds a fixed text only.
	 */
	@Test
	void makeGivesInvalidConnectorBodyWithAFixedTextWhenTheJsonParserRefusesTheBody(CapturedOutput output)
			throws JSONException {
		String marker = InvokerFiles.marker();
		String start = "{\"name\": \"Desk Prod\", \"invoker\": \"" + INVOKER_KEY + "\", \"values\": {\"apiKey\": ";
		String unquoted = start + marker + "}}";
		String cut = start + "\"" + marker;

		MvcTestResult first = make(unquoted.getBytes(StandardCharsets.UTF_8));
		MvcTestResult second = make(cut.getBytes(StandardCharsets.UTF_8));

		LoginRequests.assertProblem(first, HttpStatus.BAD_REQUEST, "invalid-connector-body");
		LoginRequests.assertProblem(second, HttpStatus.BAD_REQUEST, "invalid-connector-body");
		JSONAssert.assertEquals(LoginRequests.bodyOf(first), LoginRequests.bodyOf(second), JSONCompareMode.STRICT);
		assertThat(LoginRequests.bodyOf(first)).as("the error response").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	@Test
	void makeGivesUnsupportedMediaTypeWithoutAValueOfTheBodyWhenTheBodyIsNotJson(CapturedOutput output) {
		MvcTestResult make = mvc.post().uri(ConnectorRequests.PATH).contentType(MediaType.TEXT_PLAIN)
			.content(validBody().toString()).exchange();

		LoginRequests.assertProblem(make, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(apiKey);
		assertThat(output.getAll()).as("the log").doesNotContain(apiKey);
	}

	/**
	 * The secret storage fails with a text that holds the protected value of the body, as the text of an exception can.
	 * The response has a fixed text, and the log line names the class of the exception and not its text.
	 */
	@Test
	void makeGivesMakeFailedWithoutTheTextOfTheExceptionWhenTheSecretStorageFails(CapturedOutput output) {
		given(secrets.store(any(), any())).willThrow(new IllegalStateException("The storage refused " + apiKey));

		MvcTestResult make = make(validBody().toString().getBytes(StandardCharsets.UTF_8));

		LoginRequests.assertProblem(make, HttpStatus.INTERNAL_SERVER_ERROR, "make-failed");
		assertThat(LoginRequests.bodyOf(make)).as("the error response").doesNotContain(apiKey);
		assertThat(output.getAll()).as("the log").contains(IllegalStateException.class.getName())
			.doesNotContain(apiKey);
	}

	/** A body of a make whose fields each obey the rules of the body table and the value rules. */
	private ObjectNode validBody() {
		return ConnectorRequests.body("Desk Prod", INVOKER_KEY, Map.of("apiKey", apiKey));
	}

	private MvcTestResult make(byte[] body) {
		return ConnectorRequests.make(mvc, "unused-in-the-slice", body);
	}

	/**
	 * @param json  a JSON object
	 * @param bytes the size of the body, at least the size of the JSON object in UTF-8
	 * @return the JSON object in UTF-8 with spaces after it, so that the body has exactly the number of bytes
	 */
	private static byte[] padded(String json, int bytes) {
		byte[] form = json.getBytes(StandardCharsets.UTF_8);
		assertThat(form.length).as("the size of the JSON object").isLessThanOrEqualTo(bytes);
		byte[] body = Arrays.copyOf(form, bytes);
		Arrays.fill(body, form.length, bytes, (byte) ' ');
		return body;
	}

}
