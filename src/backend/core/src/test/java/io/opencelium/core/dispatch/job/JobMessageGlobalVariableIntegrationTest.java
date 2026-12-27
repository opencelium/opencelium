package io.opencelium.core.dispatch.job;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.transport.GlobalVariableData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OpenedSecrets;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The job message has the value of each global variable that a node of the workflow names, as it is at the start of the run.
 * It has a secret global variable only as a ciphertext, with the addresses of the secret. For a workflow with a raw
 * request node, it also has the global proxy of the tenant, with its password as a ciphertext. A run with a secret that core
 * cannot read or decrypt fails, and the engine gets no job message. A secret that the run does not need has no effect. The
 * transport gets no usable bytes, so each other run waits and sends nothing.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class JobMessageGlobalVariableIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String PROXY_URL = "http://proxy.acme.com:3128";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, JobMessageGlobalVariableIntegrationTest.class, () -> dataDir);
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

	@Autowired
	RecordedJobMessages jobMessages;

	@Autowired
	EngineKeys engineKeys;

	private LoggedInUser owner;

	@BeforeEach
	void removeTheGlobalProxyAndResetTheTransport() {
		SettingsRequests.set(mvc, "proxy.servers", "[]");
		resetTheTransport();
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** The owner also has a global variable that no node names. */
	@Test
	void startGivesTheEngineTheValueOfEachGlobalVariableThatANodeNamesWhenTheValuesHaveEachJsonType() {
		Map<String, String> values = Map.of(aName(), "\"Größe 日本\"", aName(), "1234567890123456789012345678.901234",
				aName(), "1234567890123456789012345678901234", aName(), "false", aName(), "null", aName(),
				"[ 1, [ null, {} ] ]", aName(), "{ \"$max\": 5, \"a.b\": { \"\": \"empty key\" } }");
		values.forEach((name, value) -> make(owner, GlobalVariableRequests.body(name, value)));
		make(owner, GlobalVariableRequests.body(aName(), "\"not used\""));
		String texts = JSON.writeValueAsString(values.keySet().stream().map(name -> "{#global." + name + "}").toList());

		start(owner, makeWorkflow(WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets", "request": { "body": %s } }
				""".formatted(texts))));

		JobMessage message = opened().message();
		assertThat(message.globalVariables()).as("the global variables").containsOnlyKeys(values.keySet());
		values.forEach((name, value) -> {
			GlobalVariableData data = message.globalVariables().get(name);
			assertThat(GlobalVariableRequests.json(JSON.writeValueAsString(data.value()))).as("the value of %s", name)
				.isEqualTo(GlobalVariableRequests.json(value));
			assertThat(data.secret()).as("the ciphertext of a global variable that is not secret").isNull();
			assertThat(data.addresses()).as("the addresses of a global variable that is not secret").isEmpty();
		});
	}

	/** The owner of the workflow has only {@code execute}, and the sender has only {@code execute} on the workflow. */
	@Test
	void startGivesTheEngineTheValueWhenTheOwnerHasExecuteAndTheSenderHasNoAccessToTheGlobalVariable() {
		LoggedInUser variableOwner = aMember();
		LoggedInUser sender = aMember();
		String name = aName();
		String variable = make(variableOwner, GlobalVariableRequests.body(name, "\"Support\""));
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, owner, "execute", variable);
		String key = makeWorkflow(requestWithTheHeader(name));
		shareTheWorkflow(key, sender);

		start(sender, key);

		assertValue(name, "Support");
	}

	/** Only the database has the new role of the owner: the sender is a member, and the owner does not log in again. */
	@Test
	void startGivesTheEngineTheValueWhenTheStoredOwnerHasTheRoleAdminAndNoAclEntryOnTheGlobalVariable() {
		LoggedInUser variableOwner = aMember();
		LoggedInUser sender = aMember();
		String name = aName();
		String variable = make(variableOwner, GlobalVariableRequests.body(name, "\"Support\""));
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, owner, "execute", variable);
		String key = makeWorkflow(requestWithTheHeader(name));
		shareTheWorkflow(key, sender);
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, owner, "none", variable);
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), owner.userId(),
				"{\"roles\": [\"ADMIN\", \"MEMBER\"]}"))
			.as("the change of the roles").hasStatusOk();

		start(sender, key);

		assertValue(name, "Support");
	}

	/** The workflow limit can name only a workflow that exists, so the workflow gets its reference after the make. */
	@Test
	void startGivesTheEngineTheValueWhenTheWorkflowLimitHasTheWorkflow() {
		String key = makeWorkflow(WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				"""));
		String name = aName();
		make(owner, GlobalVariableRequests.limitedBody(name, "\"Support\"", key));
		assertThat(WorkflowRequests.change(mvc, owner.sessionJwt(), key, "\"1\"", requestWithTheHeader(name).toString()))
			.as("the change of the workflow").hasStatusOk();

		start(owner, key);

		assertValue(name, "Support");
	}

	@Test
	void startGivesOnlyTheLaterRunTheNewValueWhenTheOwnerChangesTheGlobalVariableBetweenTwoStarts() {
		String name = aName();
		String variable = make(owner, GlobalVariableRequests.body(name, "\"before\""));
		String key = makeWorkflow(requestWithTheHeader(name));
		byte[] earlier = start(owner, key);
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable, "\"1\"", "{ \"value\": \"after\" }"))
			.as("the change of the global variable").hasStatusOk();

		byte[] later = start(owner, key);

		assertThat(jobMessages.all()).as("the job messages of 2 runs").hasSize(2);
		assertThat(open(earlier).message().globalVariables()).as("the values of the earlier run")
			.isEqualTo(Map.of(name, new GlobalVariableData("before", null, Set.of())));
		assertThat(open(later).message().globalVariables()).as("the values of the later run")
			.isEqualTo(Map.of(name, new GlobalVariableData("after", null, Set.of())));
	}

	/** Each secret has its own addresses, in the form of the accepted addresses of a connector. */
	@Test
	void startGivesTheEngineEachSecretGlobalVariableOnlyAsACiphertextWithItsAddressesWhenHeadersNameTwo() {
		String chatName = aName();
		String chatToken = aSecret();
		String mailName = aName();
		String mailToken = aSecret();
		make(owner, GlobalVariableRequests.secretBody(chatName, chatToken, "https://chat.example.com"));
		make(owner, GlobalVariableRequests.secretBody(mailName, mailToken, "https://mail.example.com",
				"http://localhost:8080"));

		start(owner, makeWorkflow(WorkflowFixture.withNodes(Map.of(
				"chat_1", requestWithTheCredential("https://chat.example.com/messages", chatName),
				"mail_1", requestWithTheCredential("https://mail.example.com/reports", mailName)))));

		OpenedJobMessage opened = opened();
		Map<String, GlobalVariableData> variables = opened.message().globalVariables();
		assertThat(variables).as("the global variables").containsOnlyKeys(chatName, mailName);
		assertThat(variables.get(chatName).value()).as("the value beside the ciphertext").isNull();
		assertThat(variables.get(chatName).addresses()).as("the addresses of the first secret")
			.containsExactly("https://chat.example.com:443");
		assertThat(variables.get(mailName).addresses()).as("the addresses of the second secret")
			.containsExactlyInAnyOrder("https://mail.example.com:443", "http://localhost:8080");
		assertShowsNo(opened, chatToken, mailToken);
		assertThat(OpenedSecrets.ofGlobalVariable(opened, chatName)).as("the first secret").isEqualTo(chatToken);
		assertThat(OpenedSecrets.ofGlobalVariable(opened, mailName)).as("the second secret").isEqualTo(mailToken);
	}

	/**
	 * The connector has the proxy mode {@code inherit}, so its requests use the global proxy too. A ciphertext decrypts only
	 * at its place, so the raw requests need a ciphertext of their own.
	 */
	@Test
	void startGivesTheRawRequestsTheGlobalProxyWithItsEncryptedPasswordOnlyAfterTheTenantAdminSetsIt() {
		String key = makeWorkflow(
				WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, owner)));
		start(owner, key);
		assertThat(opened().message().globalProxy()).as("the global proxy before the tenant admin sets it").isNull();
		resetTheTransport();
		String password = aSecret();
		setTheGlobalProxy(password);

		start(owner, key);

		OpenedJobMessage opened = opened();
		assertThat(opened.message().globalProxy()).as("the global proxy").isNotNull()
			.extracting(ProxyData::url, ProxyData::username, ProxyData::noProxyHosts)
			.containsExactly(PROXY_URL, "oc-proxy", List.of("localhost", "*.acme.com"));
		assertShowsNo(opened, password);
		assertThat(OpenedSecrets.ofTheGlobalProxy(opened)).as("the password for the raw requests").isEqualTo(password);
		String connector = opened.message().connectors().keySet().iterator().next();
		assertThat(OpenedSecrets.proxyPasswordOf(opened, connector)).as("the password for the connector")
			.isEqualTo(password);
	}

	@Test
	void startGivesTheEngineTheGlobalProxyWithoutALoginWhenItHasOnlyAUrl() {
		SettingsRequests.set(mvc, "proxy.servers", """
				[ { "id": "main", "url": "%s" } ]
				""".formatted(PROXY_URL));

		start(owner, makeWorkflow(WorkflowFixture.withEachSetting()));

		assertThat(opened().message().globalProxy()).as("the global proxy")
			.isEqualTo(new ProxyData(PROXY_URL, null, null, List.of()));
	}

	/**
	 * The connector has the proxy mode {@code none}, and in the second workflow the raw request is in a branch of a
	 * Parallel.
	 */
	@Test
	void startGivesTheEngineTheGlobalProxyOnlyWhenTheWorkflowHasARawRequest() {
		String connector = makeAConnectorWithoutAProxy();
		setTheGlobalProxy(aSecret());

		byte[] withoutARawRequest = start(owner, makeWorkflow(withoutARawRequest(connector)));
		byte[] withARawRequest = start(owner, makeWorkflow(WorkflowFixture.withEachNodeType(connector)));

		assertThat(open(withoutARawRequest).message().globalProxy()).as("the global proxy without a raw request")
			.isNull();
		assertThat(open(withARawRequest).message().globalProxy())
			.as("the global proxy with a raw request in a block").isNotNull();
	}

	/** The connector has the proxy mode {@code none}, so the first run does not use the damaged password. */
	@Test
	void startFailsBecauseOfTheDamagedPasswordOfTheGlobalProxyOnlyWhenTheWorkflowHasARawRequest()
			throws JSONException {
		String connector = makeAConnectorWithoutAProxy();
		StoredConnectors.damageSecret(mongo, setTheGlobalProxy(aSecret()));

		start(owner, makeWorkflow(withoutARawRequest(connector)));
		Map<String, Object> failed = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(),
				makeWorkflow(WorkflowFixture.withEachNodeType(connector)));

		RunAssertions.assertFailed(failed, """
				[ { "code": "data-not-readable" } ]
				""");
		assertThat(jobMessages.all()).as("the job messages, only of the first run").hasSize(1);
	}

	/** The secrets of a run of a raw request node that core cannot read. */
	enum NotReadable {

		DAMAGED_GLOBAL_VARIABLE,

		MISSING_GLOBAL_VARIABLE,

		DAMAGED_PASSWORD_OF_THE_GLOBAL_PROXY

	}

	@ParameterizedTest
	@EnumSource
	void startFailsWithDataNotReadableWhenCoreCannotReadASecretOfARawRequest(NotReadable state) throws JSONException {
		String name = aName();
		String variable = make(owner, GlobalVariableRequests.secretBody(name, aSecret(), "https://chat.example.com"));
		String key = makeWorkflow(WorkflowFixture.withNode("chat_1",
				requestWithTheCredential("https://chat.example.com/messages", name)));
		StoredGlobalVariables stored = storedGlobalVariables();
		String proxyPassword = setTheGlobalProxy(aSecret());
		switch (state) {
			case DAMAGED_GLOBAL_VARIABLE -> StoredConnectors.damageSecret(mongo, stored.secretIdOf(variable));
			case MISSING_GLOBAL_VARIABLE -> StoredConnectors.removeSecret(mongo, stored.secretIdOf(variable));
			case DAMAGED_PASSWORD_OF_THE_GLOBAL_PROXY -> StoredConnectors.damageSecret(mongo, proxyPassword);
		}

		Map<String, Object> failed = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);

		RunAssertions.assertFailed(failed, """
				[ { "code": "data-not-readable" } ]
				""");
		assertThat(jobMessages.all()).as("the job messages of the failed run").isEmpty();
	}

	private void resetTheTransport() {
		jobMessages.reset();
		jobMessages.changeEach(_ -> new byte[0]);
	}

	/** The only global variable of the job message has the text as its value. */
	private void assertValue(String name, String value) {
		assertThat(opened().message().globalVariables()).as("the global variables")
			.isEqualTo(Map.of(name, new GlobalVariableData(value, null, Set.of())));
	}

	/** Neither the bytes of the only job message nor the data after the open have the plaintext of a secret. */
	private void assertShowsNo(OpenedJobMessage opened, String... plaintexts) {
		assertThat(JSON.writeValueAsString(opened.message())).as("the opened data").doesNotContain(plaintexts);
		for (String plaintext : plaintexts) {
			assertThat(Bytes.contains(jobMessages.single(), plaintext.getBytes(StandardCharsets.UTF_8)))
				.as("a secret in the bytes").isFalse();
		}
	}

	private static String aName() {
		return GlobalVariableRequests.aName();
	}

	private static String aSecret() {
		return "Pw-" + UUID.randomUUID();
	}

	private static ObjectNode requestWithTheHeader(String name) {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets",
				  "request": { "header": { "X-Team": "{#global.%s}" } } }
				""".formatted(name));
	}

	private static String requestWithTheCredential(String url, String name) {
		return """
				{ "type": "request", "method": "POST", "url": "%s",
				  "request": { "header": { "Authorization": "Bearer {#global.%s}" } } }
				""".formatted(url, name);
	}

	/** Sets the global proxy as the tenant admin does it, and gives the ID of the secret that is its password. */
	private String setTheGlobalProxy(String password) {
		Set<String> before = storedGlobalVariables().secretIds();
		SettingsRequests.set(mvc, "proxy.servers", """
				[ { "id": "main", "url": "%s", "username": "oc-proxy", "password": "%s",
				    "no-proxy-hosts": ["localhost", "*.acme.com"] } ]
				""".formatted(PROXY_URL, password));
		Set<String> added = storedGlobalVariables().secretIds();
		added.removeAll(before);
		assertThat(added).as("the new secrets of the global proxy").hasSize(1);
		return added.iterator().next();
	}

	private StoredGlobalVariables storedGlobalVariables() {
		return new StoredGlobalVariables(mongo, tenantRunner, secrets);
	}

	/** Makes a connector of the owner whose requests use no proxy, also when the tenant has a global one. */
	private String makeAConnectorWithoutAProxy() {
		ObjectNode body = ConnectorRequests.body("Desk", ConnectorRequests.uploadTheConnectorDesk(mvc, owner),
				Map.of("apiKey", aSecret()));
		body.set("proxy", ConnectorRequests.proxy("none", null, null, null));
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	private static ObjectNode withoutARawRequest(String connector) {
		return WorkflowFixture.withNode("getTickets_1", """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets" }
				""".formatted(connector));
	}

	/** Makes the global variable, which core must keep, and gives its key. */
	private String make(LoggedInUser user, ObjectNode body) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, user.sessionJwt(), body.toString()));
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String makeWorkflow(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private void shareTheWorkflow(String key, LoggedInUser user) {
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), key,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), "execute")))
			.as("the share of the workflow").hasStatusOk();
	}

	/**
	 * Starts the workflow, and the run must wait. Then waits for the job message of the run and gives it, so a later change of
	 * the test has no effect on it.
	 */
	private byte[] start(LoggedInUser sender, String key) {
		MvcTestResult start = RunRequests.start(mvc, sender.sessionJwt(), key);
		RunAssertions.assertWaiting(start);
		return jobMessages.awaitTheOneOf(RunRequests.runOf(start));
	}

	/** The only job message since the last reset, as the engine opens it. */
	private OpenedJobMessage opened() {
		return open(jobMessages.single());
	}

	private OpenedJobMessage open(byte[] jobMessage) {
		return new JobMessageOpen(engineKeys).open(jobMessage).orElseThrow();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
