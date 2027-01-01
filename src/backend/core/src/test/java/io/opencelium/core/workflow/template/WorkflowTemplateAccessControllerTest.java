package io.opencelium.core.workflow.template;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Answers;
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
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.connector.nodes.UsableConnectors;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.share.AccessView;
import io.opencelium.core.share.ShareError;
import io.opencelium.core.share.ShareResult;
import io.opencelium.core.share.ShareService;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.variables.facts.GlobalVariableFacts;
import io.opencelium.core.workflow.TriggersOfWorkflows;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

@WebMvcTest(controllers = WorkflowTemplateAccessController.class,
		excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class,
		includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
				pattern = "io\\.opencelium\\.core\\.workflow\\..*"),
		// The tenant filter needs the tenant runner, and the slice runs without filters.
		excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
				pattern = "io\\.opencelium\\.core\\.tenant\\..*"))
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
class WorkflowTemplateAccessControllerTest {

	private static final String KEY = "a81f3c";

	private static final String NOT_FOUND = "workflow-template-not-found";

	private static final String NO_SESSION_JWT = "unused-in-the-slice";

	private static final UserPrincipal SENDER = new UserPrincipal("user-1", TenantId.SELF_HOST, "session-1", Set.of());

	private static final AccessView ACCESS = new AccessView("anna",
			List.of(new AccessView.Entry(null, true, AccessLevel.VIEW),
					new AccessView.Entry("ben", false, AccessLevel.EDIT)));

	private static final Map<String, Object> ACCESS_FIELDS = Map.of("owner", "anna", "entries",
			List.of(Map.of("everyone", true, "level", "view"), Map.of("user", "ben", "level", "edit")));

	@MockitoBean
	ShareService shares;

	@MockitoBean
	UsernameLookup users;

	@MockitoBean
	SettingReader settings;

	@MockitoBean
	ResourceAccess access;

	@MockitoBean
	TenantDocuments tenantDocuments;

	@MockitoBean
	UsableConnectors connectors;

	@MockitoBean
	GlobalVariableFacts globalVariables;

	@MockitoBean
	TriggersOfWorkflows triggers;

	/// The slice loads each bean of the workflows, also a bean that creates an index at the start.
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
	void readAccessGivesTheOwnerAndEachEntryWithItsLevelInLowerCaseWhenTheSenderHasAdmin() {
		given(shares.read(any(), eq(SENDER), eq(KEY))).willReturn(Optional.of(ACCESS));

		MvcTestResult read = WorkflowTemplateRequests.readAccess(mvc, NO_SESSION_JWT, KEY);

		assertThat(read).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(WorkflowRequests.fieldsOf(read)).isEqualTo(ACCESS_FIELDS);
	}

	@Test
	void readAccessGivesNotFoundWhenTheSenderHasNoAccess() {
		given(shares.read(any(), eq(SENDER), eq(KEY))).willReturn(Optional.empty());

		LoginRequests.assertProblem(WorkflowTemplateRequests.readAccess(mvc, NO_SESSION_JWT, KEY),
				HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	@Test
	void shareGivesTheOwnerAndEachEntryWithItsLevelInLowerCaseWhenCoreAcceptsIt() throws IOException {
		given(shares.share(any(), eq(SENDER), eq(KEY), any())).willReturn(new ShareResult.Shared(ACCESS));

		MvcTestResult share = share();

		assertThat(share).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(WorkflowRequests.fieldsOf(share)).isEqualTo(ACCESS_FIELDS);
	}

	@Test
	void shareGivesNotFoundWhenTheSenderHasNoAccess() throws IOException {
		given(shares.share(any(), eq(SENDER), eq(KEY), any())).willReturn(new ShareResult.NotFound());

		LoginRequests.assertProblem(share(), HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	@ParameterizedTest(name = "{1}")
	@MethodSource("refusals")
	void shareGivesStatus400WithTheErrorCodeWhenCoreRefusesTheEntry(ShareError error, String code)
			throws IOException {
		given(shares.share(any(), eq(SENDER), eq(KEY), any())).willReturn(new ShareResult.Refused(error));

		LoginRequests.assertProblem(share(), HttpStatus.BAD_REQUEST, code);
	}

	static Stream<Arguments> refusals() {
		return Stream.of(arguments(ShareError.INVALID_ACCESS_REQUEST, "invalid-access-request"),
				arguments(ShareError.UNKNOWN_USER, "unknown-user"),
				arguments(ShareError.AMBIGUOUS_USER, "ambiguous-user"),
				arguments(ShareError.OWNER_ACCESS_ENTRY, "owner-access-entry"));
	}

	private MvcTestResult share() {
		return WorkflowTemplateRequests.share(mvc, NO_SESSION_JWT, KEY, InvokerRequests.shareBody("ben", "edit"));
	}

}
