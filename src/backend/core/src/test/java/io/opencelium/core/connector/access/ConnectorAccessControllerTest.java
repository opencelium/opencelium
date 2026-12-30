package io.opencelium.core.connector.access;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.json.JSONException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Answers;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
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

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.invoker.items.InvokerItems;
import io.opencelium.core.proxy.EffectiveProxyService;
import io.opencelium.core.share.AccessView;
import io.opencelium.core.share.ShareError;
import io.opencelium.core.share.ShareResult;
import io.opencelium.core.share.ShareService;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.variables.connectors.ConnectorGlobalVariables;
import io.opencelium.execution.authentication.AuthenticationRun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

/**
 * The 2 access endpoints of a connector, {@code GET} and {@code PUT /api/connectors/{key}/access}, change the result of
 * the share service into the response. The owner and the ACL entries give the status code 200 and the body
 * {@code {"owner": ..., "entries": [...]}}: 1 item for each ACL entry, with the field {@code user} and the username, or
 * the field {@code everyone} with the value {@code true}, and the field {@code level} in lower case, also
 * {@code execute}. A connector that the share service does not find, a connector key that no connector has or a
 * connector without an access level for the OpenCelium user, gives the response of an unknown connector key: the
 * status code 404 and {@code connector-not-found}. A share that the share service refuses gets the status code 400 and
 * the error code of the refusal.
 * <p>
 * The slice has the endpoints and each component of the connectors, with an OpenCelium user in the security context.
 * The share service, the items of the invoker, the secret storage, the usernames, the access control and the database
 * are mocks: no case of the slice reads or keeps an ACL entry. It has no security filter chain and no tenant.
 */
@WebMvcTest(controllers = ConnectorAccessController.class,
		// The application has no Spring Security user with a generated password, and the slice has none too.
		excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class,
		// The access endpoints use the connectors, which have components that are not web components.
		includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
				pattern = "io\\.opencelium\\.core\\.connector\\..*"),
		// The tenant filter needs the tenant runner, and the slice runs without filters.
		excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
				pattern = "io\\.opencelium\\.core\\.tenant\\..*"))
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
class ConnectorAccessControllerTest {

	/** The connector key of each request; the slice reads no connector. */
	private static final String KEY = "6f1c2a";

	private static final UserPrincipal SENDER = new UserPrincipal("user-1", TenantId.SELF_HOST, "session-1", Set.of());

	/** The owner and 2 ACL entries: 1 for the OpenCelium user ben with execute, 1 for everyone with view. */
	private static final AccessView ACCESS = new AccessView("anna",
			List.of(new AccessView.Entry("ben", false, AccessLevel.EXECUTE),
					new AccessView.Entry(null, true, AccessLevel.VIEW)));

	/** The JSON form of {@link #ACCESS}. */
	private static final String ACCESS_JSON = """
			{
			  "owner": "anna",
			  "entries": [
			    {"user": "ben", "level": "execute"},
			    {"everyone": true, "level": "view"}
			  ]
			}
			""";

	@MockitoBean
	ShareService shares;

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

	@Autowired
	MockMvcTester mvc;

	@BeforeEach
	void logInTheSender() {
		SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(SENDER, null, List.of()));
	}

	@AfterEach
	void logOut() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void readAccessGivesTheOwnerAndEachEntryWithItsLevelInLowerCaseWhenTheShareServiceGivesTheAccess()
			throws JSONException {
		given(shares.read(any(), eq(SENDER), eq(KEY))).willReturn(Optional.of(ACCESS));

		MvcTestResult read = ConnectorRequests.readAccess(mvc, "unused-in-the-slice", KEY);

		assertThat(read).as("the read of the access").hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		JSONAssert.assertEquals("the owner and the ACL entries", ACCESS_JSON, LoginRequests.bodyOf(read),
				JSONCompareMode.STRICT);
	}

	@Test
	void readAccessGivesConnectorNotFoundWhenTheShareServiceFindsNoConnector() {
		given(shares.read(any(), eq(SENDER), eq(KEY))).willReturn(Optional.empty());

		MvcTestResult read = ConnectorRequests.readAccess(mvc, "unused-in-the-slice", KEY);

		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, "connector-not-found");
	}

	@Test
	void shareGivesTheOwnerAndEachEntryWithItsLevelInLowerCaseWhenTheShareServiceShares()
			throws IOException, JSONException {
		given(shares.share(any(), eq(SENDER), eq(KEY), any())).willReturn(new ShareResult.Shared(ACCESS));

		MvcTestResult share = ConnectorRequests.share(mvc, "unused-in-the-slice", KEY,
				InvokerRequests.shareBody("ben", "execute"));

		assertThat(share).as("the share").hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		JSONAssert.assertEquals("the owner and the ACL entries", ACCESS_JSON, LoginRequests.bodyOf(share),
				JSONCompareMode.STRICT);
	}

	@Test
	void shareGivesConnectorNotFoundWhenTheShareServiceFindsNoConnector() throws IOException {
		given(shares.share(any(), eq(SENDER), eq(KEY), any())).willReturn(new ShareResult.NotFound());

		MvcTestResult share = ConnectorRequests.share(mvc, "unused-in-the-slice", KEY,
				InvokerRequests.shareBody("ben", "view"));

		LoginRequests.assertProblem(share, HttpStatus.NOT_FOUND, "connector-not-found");
	}

	@ParameterizedTest(name = "{1}")
	@MethodSource("refusals")
	void shareGivesTheErrorCodeOfTheRefusalWithTheStatusCode400WhenTheShareServiceRefusesTheRequest(ShareError error,
			String code) throws IOException {
		given(shares.share(any(), eq(SENDER), eq(KEY), any())).willReturn(new ShareResult.Refused(error));

		MvcTestResult share = ConnectorRequests.share(mvc, "unused-in-the-slice", KEY,
				InvokerRequests.shareBody("ben", "view"));

		LoginRequests.assertProblem(share, HttpStatus.BAD_REQUEST, code);
	}

	static Stream<Arguments> refusals() {
		return Stream.of(arguments(ShareError.INVALID_ACCESS_REQUEST, "invalid-access-request"),
				arguments(ShareError.UNKNOWN_USER, "unknown-user"),
				arguments(ShareError.AMBIGUOUS_USER, "ambiguous-user"),
				arguments(ShareError.OWNER_ACCESS_ENTRY, "owner-access-entry"));
	}

}
