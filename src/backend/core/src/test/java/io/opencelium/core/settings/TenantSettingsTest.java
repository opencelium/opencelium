package io.opencelium.core.settings;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.bson.Document;
import org.bson.types.Binary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.settings.SettingList.ItemField;
import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fixture.UserFixture;

import static io.opencelium.core.testsupport.SettingsRequests.valuePath;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The settings API gives and changes the tenant settings of the current tenant with the installation settings. The
 * tenant admin reads and changes a tenant setting; another OpenCelium user gets {@code access-denied}. Core keeps the
 * tenant settings of the tenant in 1 tenant document of the collection {@code tenant_settings}, with only the values
 * that are different from the default, and never in the collection {@code settings} of the installation settings. The
 * secret of a tenant setting is a secret of the tenant: the secret storage keeps it in the collection
 * {@code tenant_secrets}, and no response, no other document and no log line holds it. A change that removes the item
 * of a secret, or resets the setting, deletes the secret. The tenant settings and the secrets of another tenant are
 * not in the response.
 * <p>
 * A change gives only installation settings or only tenant settings. A change with the 2 gets the status code 400,
 * and core changes nothing and keeps no secret.
 * <p>
 * The tenant settings of the cases are settings of the test, in the setting group {@code team}: a text with a default,
 * and a list of accounts at remote systems, each with a password for its address.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class TenantSettingsTest {

	private static final String TENANT_SETTINGS = "tenant_settings";

	private static final String TENANT_SECRETS = "tenant_secrets";

	/** A tenant that is not the self-host tenant; only the plain template writes its documents. */
	private static final String OTHER_TENANT = "other";

	/** The tenant setting of the cases without a secret: a text with the default {@code teal}. */
	private static final String COLOUR = "team.colour";

	private static final String DEFAULT_COLOUR = "teal";

	/** The tenant setting of the cases with a secret: accounts at remote systems, each with a password. */
	private static final String ACCOUNTS = "team.accounts";

	private static final String ADDRESS = "https://a.example.com";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TenantSettingsTest.class, () -> dataDir);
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
	SecretProvider secrets;

	private final String password = "Pw-" + UUID.randomUUID();

	@BeforeEach
	void removeTheSettingsOfAnotherTest() {
		for (String collection : List.of("settings", "secrets", TENANT_SETTINGS, TENANT_SECRETS)) {
			mongo.getCollection(collection).deleteMany(new Document());
		}
	}

	@Test
	void patchKeepsTheTenantSettingInTheTenantDocumentWhenTheTenantAdminChangesIt() {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				colourBody("crimson"));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(COLOUR)).isEqualTo("crimson");
		assertThat(theTenantDocument().toJson()).as("the tenant document").contains("\"crimson\"");
		assertThat(mongo.getCollection("settings").countDocuments()).as("the installation settings").isZero();
	}

	@Test
	void getGivesTheTenantSettingsWithTheInstallationSettingsWhenTheTenantAdminReads() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, colourBody("crimson"))).as("the change of the tenant setting")
			.hasStatusOk();
		assertThat(SettingsRequests.change(mvc, admin, "{\"broker\": {\"port\": 5673}}"))
			.as("the change of the installation setting").hasStatusOk();

		MvcTestResult read = SettingsRequests.read(mvc, admin);

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(valuePath(COLOUR)).isEqualTo("crimson");
		assertThat(read).bodyJson().extractingPath(valuePath("broker.port")).isEqualTo(5673);
		Document tenantDocument = theTenantDocument();
		assertThat(tenantDocument.toJson()).as("the tenant document").contains("\"crimson\"");
		assertThat(tenantDocument).as("the tenant document").doesNotContainKey("broker");
		Document installation = mongo.getCollection("settings").find(new Document("_id", "installation")).first();
		assertThat(installation).as("the document of the installation settings").isNotNull();
		assertThat(installation.getEmbedded(List.of("broker", "port"), Integer.class))
			.as("the field broker.port of the installation settings").isEqualTo(5673);
		assertThat(installation).as("the document of the installation settings").doesNotContainKey("team");
	}

	@Test
	void patchRemovesTheValueFromTheTenantDocumentWhenTheValueIsTheDefault() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, colourBody("crimson"))).as("the change before the reset")
			.hasStatusOk();
		assertThat(theTenantDocument().toJson()).as("the tenant document before the reset").contains("\"crimson\"");

		MvcTestResult change = SettingsRequests.change(mvc, admin, colourBody(DEFAULT_COLOUR));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(COLOUR)).isEqualTo(DEFAULT_COLOUR);
		for (Document tenantDocument : tenantDocuments()) {
			assertThat(tenantDocument.toJson()).as("the tenant document").doesNotContain("crimson")
				.doesNotContain(DEFAULT_COLOUR);
		}
	}

	@Test
	void patchKeepsTheSecretOfATenantSettingInTheSecretStorageOfTheTenant(CapturedOutput output) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				accountsBody(account("a", ADDRESS, password)));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(ACCOUNTS) + "[0]['password']").isEqualTo("****");
		assertThat(change).bodyText().doesNotContain(password);
		String secretId = theOnlyTenantSecretId();
		assertThat(tenantSecret(secretId)).as("the secret of the tenant").isEqualTo(password);
		assertThat(mongo.getCollection("secrets").countDocuments()).as("the secrets of the installation").isZero();
		assertThat(theTenantDocument().toJson()).as("the tenant document").contains(secretId);
		for (String collection : mongo.getCollectionNames()) {
			for (Document document : mongo.getCollection(collection).find()) {
				assertNoPassword(document, collection);
			}
		}
		assertThat(output.getAll()).as("the log").doesNotContain(password);
	}

	@Test
	void patchDeletesTheSecretOfTheTenantWhenTheChangeRemovesItsItem() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, accountsBody(account("a", ADDRESS, password))))
			.as("the change before the removal").hasStatusOk();
		assertThat(tenantSecretIds()).as("the secrets of the tenant before the removal").hasSize(1);

		MvcTestResult change = SettingsRequests.change(mvc, admin, SettingsRequests.changeBody(ACCOUNTS, "[]"));

		assertThat(change).hasStatusOk();
		assertThat(tenantSecretIds()).as("the secrets of the tenant").isEmpty();
	}

	@Test
	void patchDeletesTheSecretOfTheTenantWhenTheChangeResetsTheTenantSetting() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, accountsBody(account("a", ADDRESS, password))))
			.as("the change before the reset").hasStatusOk();
		assertThat(tenantSecretIds()).as("the secrets of the tenant before the reset").hasSize(1);

		MvcTestResult change = SettingsRequests.change(mvc, admin, SettingsRequests.changeBody(ACCOUNTS, "null"));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(ACCOUNTS)).asArray().isEmpty();
		assertThat(tenantSecretIds()).as("the secrets of the tenant").isEmpty();
	}

	/**
	 * The 1 database of the self-host mode can hold the documents of 2 tenants, and the field {@code tenantId} gives
	 * the tenant of a tenant document. The test saves a tenant setting and a secret of a tenant setting for the
	 * self-host tenant, then gives the tenant document and the secret to another tenant with the plain template. The
	 * self-host tenant then reads the defaults, and the documents of the other tenant stay as they are.
	 */
	@Test
	void getGivesTheDefaultsWhenTheTenantSettingsAndTheirSecretAreOfAnotherTenant() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, "{\"team\": {\"colour\": \"crimson\", \"accounts\": ["
				+ account("a", ADDRESS, password) + "]}}"))
			.as("the change of the self-host tenant").hasStatusOk();
		assertThat(theTenantDocument().toJson()).as("the tenant document of the change").contains("\"crimson\"");
		String secretId = theOnlyTenantSecretId();
		giveToAnotherTenant(TENANT_SETTINGS);
		giveToAnotherTenant(TENANT_SECRETS);

		MvcTestResult read = SettingsRequests.read(mvc, admin);

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(valuePath(COLOUR)).isEqualTo(DEFAULT_COLOUR);
		assertThat(read).bodyJson().extractingPath(valuePath(ACCOUNTS)).asArray().isEmpty();
		assertThat(read).bodyText().doesNotContain("crimson").doesNotContain(secretId).doesNotContain(password);
		Document ofTheOtherTenant = new Document(TenantDocument.TENANT_ID, OTHER_TENANT);
		assertThat(mongo.getCollection(TENANT_SETTINGS).countDocuments(ofTheOtherTenant))
			.as("the tenant documents of the other tenant").isOne();
		assertThat(mongo.getCollection(TENANT_SECRETS).countDocuments(new Document("_id", secretId)
			.append(TenantDocument.TENANT_ID, OTHER_TENANT))).as("the secret of the other tenant").isOne();
	}

	@Test
	void patchGivesAccessDeniedAndKeepsTheTenantSettingWhenTheUserIsNotTheTenantAdmin() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, colourBody("crimson"))).as("the change of the tenant admin")
			.hasStatusOk();
		assertThat(theTenantDocument().toJson()).as("the tenant document before the request").contains("\"crimson\"");

		MvcTestResult change = SettingsRequests.change(mvc, sessionJwtOfANewUser("tina"), colourBody("olive"));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(theTenantDocument().toJson()).as("the tenant document").contains("\"crimson\"")
			.doesNotContain("olive");
	}

	@Test
	void getGivesAccessDeniedWithoutTheTenantSettingsWhenTheUserIsNotTheTenantAdmin() {
		assertThat(SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), colourBody("crimson")))
			.as("the change of the tenant admin").hasStatusOk();
		assertThat(theTenantDocument().toJson()).as("the tenant document before the request").contains("\"crimson\"");

		MvcTestResult read = SettingsRequests.read(mvc, sessionJwtOfANewUser("tom"));

		LoginRequests.assertProblem(read, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(read).bodyText().doesNotContain("crimson").doesNotContain("colour");
	}

	@Test
	void patchGivesStatus400AndChangesNothingWhenTheChangeHasAnInstallationSettingAndATenantSetting() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = SettingsRequests.change(mvc, admin,
				"{\"broker\": {\"port\": 5673}, \"team\": {\"colour\": \"crimson\"}}");

		assertThat(change).hasStatus(HttpStatus.BAD_REQUEST);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(valuePath("broker.port")).isEqualTo(5672);
		assertThat(read).bodyJson().extractingPath(valuePath(COLOUR)).isEqualTo(DEFAULT_COLOUR);
		assertThat(mongo.getCollection("settings").countDocuments()).as("the installation settings").isZero();
		assertThat(tenantDocuments()).as("the tenant documents").isEmpty();
	}

	@Test
	void patchGivesStatus400AndKeepsNoSecretWhenTheChangeHasASecretOfTheInstallationAndASecretOfTheTenant() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String brokerPassword = "Pw-" + UUID.randomUUID();
		String body = "{\"broker\": {\"password\": \"" + brokerPassword + "\"}, \"team\": {\"accounts\": ["
				+ account("a", ADDRESS, password) + "]}}";

		MvcTestResult change = SettingsRequests.change(mvc, admin, body);

		assertThat(change).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(change).bodyText().doesNotContain(brokerPassword).doesNotContain(password);
		assertThat(mongo.getCollection("secrets").countDocuments()).as("the secrets of the installation").isZero();
		assertThat(tenantSecretIds()).as("the secrets of the tenant").isEmpty();
		assertThat(mongo.getCollection("settings").countDocuments()).as("the installation settings").isZero();
		assertThat(tenantDocuments()).as("the tenant documents").isEmpty();
	}

	/** The body of a change of the colour of the team. */
	private static String colourBody(String colour) {
		return SettingsRequests.changeBody(COLOUR, "\"" + colour + "\"");
	}

	/** The body of a change of the accounts of the team. */
	private static String accountsBody(String... accounts) {
		return SettingsRequests.changeBody(ACCOUNTS, "[" + String.join(", ", accounts) + "]");
	}

	/** The JSON object of an account; the values must need no JSON escape. */
	private static String account(String id, String address, String password) {
		return "{\"id\": \"" + id + "\", \"address\": \"" + address + "\", \"password\": \"" + password + "\"}";
	}

	/** The session JWT of a new OpenCelium user without a role, who is not the tenant admin. */
	private String sessionJwtOfANewUser(String username) {
		String userPassword = "Pw-" + UUID.randomUUID();
		UserFixture.aUser(username, userPassword).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, userPassword);
		assertThat(login).as("the login of a user without a role").hasStatusOk();
		return LoginRequests.sessionJwtOf(login);
	}

	/** Gives each document of the self-host tenant in the collection to the other tenant, with the plain template. */
	private void giveToAnotherTenant(String collection) {
		mongo.getCollection(collection).updateMany(new Document(TenantDocument.TENANT_ID, TenantId.SELF_HOST.value()),
				new Document("$set", new Document(TenantDocument.TENANT_ID, OTHER_TENANT)));
	}

	/** The tenant documents of the self-host tenant in the collection of the tenant settings. */
	private List<Document> tenantDocuments() {
		List<Document> found = new ArrayList<>();
		mongo.getCollection(TENANT_SETTINGS)
			.find(new Document(TenantDocument.TENANT_ID, TenantId.SELF_HOST.value()))
			.forEach(found::add);
		return found;
	}

	/** The 1 tenant document of the tenant settings of the self-host tenant; the assertion fails without exactly 1. */
	private Document theTenantDocument() {
		List<Document> found = tenantDocuments();
		assertThat(found).as("the tenant documents of the tenant settings").hasSize(1);
		return found.get(0);
	}

	/** The ID of the 1 secret of the self-host tenant; the assertion fails when the tenant has another number. */
	private String theOnlyTenantSecretId() {
		List<String> ids = tenantSecretIds();
		assertThat(ids).as("the secrets of the tenant").hasSize(1);
		return ids.get(0);
	}

	/** The ID of each secret of the self-host tenant, the document ID in the collection of the tenant secrets. */
	private List<String> tenantSecretIds() {
		List<String> ids = new ArrayList<>();
		mongo.getCollection(TENANT_SECRETS)
			.find(new Document(TenantDocument.TENANT_ID, TenantId.SELF_HOST.value()))
			.forEach(secret -> ids.add(secret.getString("_id")));
		return ids;
	}

	/** The value of a secret of the self-host tenant, which the secret storage decrypts. */
	private String tenantSecret(String id) {
		byte[] value = TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> secrets.read(new SecretReference(TenantId.SELF_HOST, id)));
		return new String(value, StandardCharsets.UTF_8);
	}

	/** Each value of the document, also inside a subdocument, a list or as bytes, does not hold the password. */
	private void assertNoPassword(Object value, String place) {
		if (value instanceof Document document) {
			document.forEach((key, field) -> assertNoPassword(field, place + "." + key));
		}
		else if (value instanceof List<?> list) {
			list.forEach(item -> assertNoPassword(item, place));
		}
		else if (value instanceof String text) {
			assertThat(text).as(place).doesNotContain(password);
		}
		else if (value instanceof Binary binary) {
			assertThat(Bytes.contains(binary.getData(), password.getBytes(StandardCharsets.UTF_8))).as(place).isFalse();
		}
	}

	/** The tenant settings of the test: the colour of the team, and the accounts of the team with a password each. */
	@TestConfiguration(proxyBeanMethods = false)
	static class TenantSettingsOfTheTest {

		@Bean
		SettingDefinition teamColourSetting() {
			return new SettingDefinition(COLOUR, SettingType.TEXT, DEFAULT_COLOUR, 1, 20, null, null,
					SettingOwner.TENANT);
		}

		@Bean
		SettingDefinition teamAccountsSetting() {
			SettingList accounts = new SettingList(List.of(new ItemField("id", SettingType.TEXT, null, 1, 20),
					new ItemField("address", SettingType.TEXT, null, 1, 200),
					new ItemField("password", SettingType.SECRET, null, 1, 100)), "id", "password", "address");
			return new SettingDefinition(ACCOUNTS, SettingType.LIST, List.of(), 0, 5, accounts, null,
					SettingOwner.TENANT);
		}

	}

}
