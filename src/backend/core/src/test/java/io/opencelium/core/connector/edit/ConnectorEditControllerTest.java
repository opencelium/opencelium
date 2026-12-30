package io.opencelium.core.connector.edit;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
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

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.invoker.items.InvokerItems;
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

/**
 * The endpoint of the change of the fields, {@code PATCH /api/connectors/{key}}, reads a body with the media type
 * {@code application/merge-patch+json} or {@code application/json}. A body with another media type gets the status
 * code 415 and the error {@code unsupported-media-type}. A body of an accepted media type that the JSON parser refuses
 * gets 400 and the error {@code invalid-connector-body}, with a fixed text: the text of the parser can quote a value of
 * the body. A body larger than 256 KB (262,144 bytes) gets 413 and the error {@code body-too-large}, the fixed limit of
 * each connector endpoint. Core refuses each of these bodies before it reads a connector, so no response and no log
 * line holds a value of the body.
 * <p>
 * The slice has the endpoints and each component of the connectors, with an OpenCelium user in the security context.
 * The items of the invoker, the secret storage, the usernames, the access control, the share service and the database
 * are mocks: no case of the slice reads or keeps a connector. It has no security filter chain and no tenant.
 */
@WebMvcTest(controllers = ConnectorEditController.class,
		// The application has no Spring Security user with a generated password, and the slice has none too.
		excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class,
		// The change has components that are not web components, and the slice has each of them.
		includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
				pattern = "io\\.opencelium\\.core\\.connector\\..*"),
		// The tenant filter needs the tenant runner, and the slice runs without filters.
		excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
				pattern = "io\\.opencelium\\.core\\.tenant\\..*"))
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class ConnectorEditControllerTest {

	/** The limit of the body of a connector endpoint: 256 KB. */
	private static final int LIMIT_BYTES = 256 * 1024;

	/** The connector key of each request; the slice reads no connector. */
	private static final String KEY = "6f1c2a";

	/** The header {@code If-Match} of each request: the revision number of a make. */
	private static final String FIRST_ETAG = "\"1\"";

	private static final UserPrincipal OWNER = new UserPrincipal("user-1", TenantId.SELF_HOST, "session-1", Set.of());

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

	@BeforeEach
	void logInTheOwner() {
		SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(OWNER, null, List.of()));
	}

	@AfterEach
	void logOut() {
		SecurityContextHolder.clearContext();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { MediaType.TEXT_PLAIN_VALUE, MediaType.APPLICATION_XML_VALUE,
			MediaType.APPLICATION_FORM_URLENCODED_VALUE })
	void changeFieldsGivesUnsupportedMediaTypeWithoutAValueOfTheBodyWhenTheBodyIsNotJson(String mediaType,
			CapturedOutput output) {
		String name = "Desk " + InvokerFiles.marker();

		MvcTestResult change = ConnectorRequests.changeFields(mvc, "unused-in-the-slice", KEY, FIRST_ETAG,
				MediaType.parseMediaType(mediaType), nameBody(name).getBytes(StandardCharsets.UTF_8));

		LoginRequests.assertProblem(change, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(name);
		assertThat(output.getAll()).as("the log").doesNotContain(name);
	}

	/**
	 * The JSON parser of Spring reads each media type {@code application/*+json}, but the change accepts only the 2
	 * media types of a JSON merge patch and of JSON.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "application/vnd.api+json", MediaType.APPLICATION_PROBLEM_JSON_VALUE })
	void changeFieldsGivesUnsupportedMediaTypeWithoutAValueOfTheBodyWhenTheBodyIsJsonOfAnotherMediaType(
			String mediaType, CapturedOutput output) {
		String name = "Desk " + InvokerFiles.marker();

		MvcTestResult change = ConnectorRequests.changeFields(mvc, "unused-in-the-slice", KEY, FIRST_ETAG,
				MediaType.parseMediaType(mediaType), nameBody(name).getBytes(StandardCharsets.UTF_8));

		LoginRequests.assertProblem(change, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(name);
		assertThat(output.getAll()).as("the log").doesNotContain(name);
	}

	/**
	 * The JSON parser reads the body only for an accepted media type, so its refusal shows that the endpoint accepts
	 * the media type. The JSON parser names the token that it cannot read: here a name without quotes.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("acceptedMediaTypes")
	void changeFieldsGivesInvalidConnectorBodyWithAFixedTextWhenTheJsonParserRefusesABodyOfAnAcceptedMediaType(
			MediaType mediaType, CapturedOutput output) {
		String marker = InvokerFiles.marker();

		MvcTestResult change = ConnectorRequests.changeFields(mvc, "unused-in-the-slice", KEY, FIRST_ETAG, mediaType,
				("{\"name\": " + marker + "}").getBytes(StandardCharsets.UTF_8));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-connector-body");
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("acceptedMediaTypes")
	void changeFieldsGivesBodyTooLargeWithoutAValueOfTheBodyWhenTheBodyIsOneByteAboveTheLimitOf256Kb(
			MediaType mediaType, CapturedOutput output) {
		String name = "Desk " + InvokerFiles.marker();

		MvcTestResult change = ConnectorRequests.changeFields(mvc, "unused-in-the-slice", KEY, FIRST_ETAG, mediaType,
				padded(nameBody(name), LIMIT_BYTES + 1));

		LoginRequests.assertProblem(change, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(name);
		assertThat(output.getAll()).as("the log").doesNotContain(name);
	}

	static Stream<MediaType> acceptedMediaTypes() {
		return Stream.of(ConnectorRequests.MERGE_PATCH_JSON, MediaType.APPLICATION_JSON);
	}

	/** A body of a change of the name only; the name must need no JSON escape. */
	private static String nameBody(String name) {
		return "{\"name\": \"" + name + "\"}";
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
