package io.opencelium.core.settings;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.settings.SettingList.ItemField;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.UserRequests;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A session JWT stays valid until it expires, also after the delete or the lock of its admin and after the removal of
 * the role {@code ADMIN}. The settings API gives access to the login of the whole installation, for example with an LDAP
 * directory whose role map gives {@code ADMIN}, so it reads the sender from the database for each request. A deleted
 * sender gets the status code 401, the header {@code WWW-Authenticate} and no body, as for a request without a valid
 * token. A locked admin and an OpenCelium user without the stored role {@code ADMIN} get {@code access-denied}. A
 * refused change changes no setting. The rule is the same for the read, the templates and the change.
 * <p>
 * The setting rule of a change can call another system and take a long time, for example the binds of an LDAP
 * directory. A sender that is deleted or locked during that time gets the same answer, and core keeps no setting and no
 * secret. The setting {@code remote.accounts} of the test has a setting rule that runs a step of the case.
 * <p>
 * Each case logs in its own new admin. Then the default admin deletes, locks or changes that admin through the
 * endpoints of the OpenCelium users.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SettingsStoredSenderTest {

	private static final String ACCESS_DENIED = "access-denied";

	private static final List<String> SETTINGS_OF_EACH_OWNER = List.of("settings", "tenant_settings");

	private static final String SECRETS = "secrets";

	/** A valid change of an installation setting and a valid change of a tenant setting: each has its own rule. */
	static final List<String> CHANGE_OF_EACH_OWNER = List.of(SettingsRequests.changeBody("broker.port", "5673"),
			SettingsRequests.changeBody("proxy.servers",
					"[{\"id\": \"global\", \"url\": \"http://proxy.example.com:3128\"}]"));

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SettingsStoredSenderTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	RuleWithAStep rule;

	@BeforeEach
	void removeTheSettingsOfAnotherTest() {
		mongo.getCollection(SECRETS).deleteMany(new Document());
		SETTINGS_OF_EACH_OWNER.forEach(collection -> mongo.getCollection(collection).deleteMany(new Document()));
	}

	@ParameterizedTest
	@FieldSource("CHANGE_OF_EACH_OWNER")
	void patchGivesStatus401WithoutABodyAndChangesNoSettingWhenTheAdminWasDeletedAfterItsLogin(String body) {
		LoggedInUser admin = logInANewAdmin();
		delete(admin);

		MvcTestResult change = SettingsRequests.change(mvc, admin.sessionJwt(), body);

		assertDeletedSenderAnswer(change);
		assertNoSettingIsStored();
	}

	@ParameterizedTest
	@FieldSource("CHANGE_OF_EACH_OWNER")
	void patchGivesAccessDeniedAndChangesNoSettingWhenTheAdminWasLockedAfterItsLogin(String body) {
		LoggedInUser admin = logInANewAdmin();
		change(admin, "{\"locked\": true}");

		MvcTestResult change = SettingsRequests.change(mvc, admin.sessionJwt(), body);

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertNoSettingIsStored();
	}

	@ParameterizedTest
	@FieldSource("CHANGE_OF_EACH_OWNER")
	void patchGivesAccessDeniedAndChangesNoSettingWhenTheAdminLostTheRoleAfterItsLogin(String body) {
		LoggedInUser admin = logInANewAdmin();
		change(admin, "{\"roles\": [\"MEMBER\"]}");

		MvcTestResult change = SettingsRequests.change(mvc, admin.sessionJwt(), body);

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertNoSettingIsStored();
	}

	@AfterEach
	void removeTheStepOfTheSettingRule() {
		rule.step = () -> {
		};
	}

	@Test
	void patchGivesStatus401AndKeepsNoSettingAndNoSecretWhenTheAdminIsDeletedWhileTheSettingRuleRuns() {
		LoggedInUser admin = logInANewAdmin();
		rule.step = () -> delete(admin);

		MvcTestResult change = SettingsRequests.change(mvc, admin.sessionJwt(), changeOfAnAccountWithASecret());

		assertDeletedSenderAnswer(change);
		assertNoSettingIsStored();
		assertNoSecretIsStored();
	}

	@Test
	void patchGivesAccessDeniedAndKeepsNoSettingAndNoSecretWhenTheAdminIsLockedWhileTheSettingRuleRuns() {
		LoggedInUser admin = logInANewAdmin();
		rule.step = () -> change(admin, "{\"locked\": true}");

		MvcTestResult change = SettingsRequests.change(mvc, admin.sessionJwt(), changeOfAnAccountWithASecret());

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertNoSettingIsStored();
		assertNoSecretIsStored();
	}

	@Test
	void patchKeepsTheSettingAndItsSecretWhenTheAdminIsStillAnUnlockedAdminAfterTheSettingRule() {
		assertThat(SettingsRequests.change(mvc, logInANewAdmin().sessionJwt(), changeOfAnAccountWithASecret()))
			.hasStatusOk();

		assertThat(mongo.getCollection(SECRETS).countDocuments()).as("the stored secrets").isEqualTo(1);
	}

	/** The bodies of the refused changes are valid, so that only the sender is the cause of a refusal. */
	@ParameterizedTest
	@FieldSource("CHANGE_OF_EACH_OWNER")
	void patchChangesTheSettingWhenTheAdminIsStillAnUnlockedAdmin(String body) {
		assertThat(SettingsRequests.change(mvc, logInANewAdmin().sessionJwt(), body)).hasStatusOk();
	}

	@Test
	void getGivesStatus401WithoutABodyWhenTheAdminWasDeletedAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		delete(admin);

		assertDeletedSenderAnswer(SettingsRequests.read(mvc, admin.sessionJwt()));
		assertDeletedSenderAnswer(SettingsRequests.templates(mvc, admin.sessionJwt()));
	}

	@Test
	void getGivesAccessDeniedWhenTheAdminWasLockedAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		change(admin, "{\"locked\": true}");

		LoginRequests.assertProblem(SettingsRequests.read(mvc, admin.sessionJwt()), HttpStatus.FORBIDDEN,
				ACCESS_DENIED);
		LoginRequests.assertProblem(SettingsRequests.templates(mvc, admin.sessionJwt()), HttpStatus.FORBIDDEN,
				ACCESS_DENIED);
	}

	private LoggedInUser logInANewAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private void delete(LoggedInUser user) {
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId()))
			.as("the delete of the admin").hasStatus(HttpStatus.NO_CONTENT);
	}

	private void change(LoggedInUser user, String body) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(), body))
			.as("the change of the admin").hasStatusOk();
	}

	private static String changeOfAnAccountWithASecret() {
		return SettingsRequests.changeBody("remote.accounts", "[{\"id\": \"a\", \"address\":"
				+ " \"https://a.example.com\", \"password\": \"Pw-" + UUID.randomUUID() + "\"}]");
	}

	/** The answer to a request without a valid token: 401, the header {@code WWW-Authenticate} and no body. */
	private static void assertDeletedSenderAnswer(MvcTestResult answer) {
		assertThat(answer).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(answer).bodyText().isEmpty();
	}

	private void assertNoSettingIsStored() {
		assertThat(SETTINGS_OF_EACH_OWNER).as("the collections with the stored settings")
			.allSatisfy(collection -> assertThat(mongo.getCollection(collection).countDocuments()).isZero());
	}

	private void assertNoSecretIsStored() {
		assertThat(mongo.getCollection(SECRETS).countDocuments()).as("the stored secrets").isZero();
	}

	/** Accepts each value after the step of the case, which runs as another request on its own thread. */
	static final class RuleWithAStep implements SettingRule {

		private volatile Runnable step = () -> {
		};

		@Override
		public boolean validate(Object value) {
			CompletableFuture.runAsync(step).join();
			return true;
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class SettingWithARuleOfTheTest {

		@Bean
		RuleWithAStep ruleWithAStep() {
			return new RuleWithAStep();
		}

		@Bean
		SettingDefinition remoteAccountsSetting(RuleWithAStep rule) {
			SettingList accounts = new SettingList(List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
					new ItemField("address", SettingType.TEXT, null, 1, 200),
					new ItemField("password", SettingType.SECRET, null, 1, 100)), "id", "password", "address");
			return new SettingDefinition("remote.accounts", SettingType.LIST, List.of(), 0, 5, accounts, rule);
		}

	}

}
