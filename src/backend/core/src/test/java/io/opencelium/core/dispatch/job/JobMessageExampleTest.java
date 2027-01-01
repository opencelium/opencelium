package io.opencelium.core.dispatch.job;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.GlobalVariableData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.common.transport.RunSettings;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.JobMessageChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OpenedSecrets;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Shows the job message of a run, because a person cannot read an encrypted one. A test starts a workflow and prints the
 * bytes that core gives the transport, and then the data that the engine finds in them:
 * {@code ./gradlew :core:test --tests "*JobMessageExampleTest" --info}. To see another job message, change the workflow
 * or a setting. The test prints only a hash of the key of a run, so that 2 keys can be compared.
 * <p>
 * Each run gives the transport 1 job message, at its turn after the start. Before the open, only the format number and
 * the run ID are readable. After it, the job message has each node and the order of the last saved workflow, the
 * applied settings, and the limits of the run, which are the installation settings at the turn of the run. It also has
 * the data of each connector, with each secret as a ciphertext, and the invoker operation that a node names. It has the
 * value of each global variable that a node names, and the global proxy for the raw request nodes. A test prints the
 * ciphertext of a secret before and after the decryption; the secret is a new random value of the test. A run that
 * fails at the checks gives the transport nothing.
 * <p>
 * The engine gets no bytes, if a test does not say it, so no run sends a request to the addresses in its workflow.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class JobMessageExampleTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** The settings that limit a run, with their default values. */
	private static final RunLimits DEFAULT_LIMITS = new RunLimits(20, 5, 1000, 500, 5, 10_000, 5, 128, 24, 3);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, JobMessageExampleTest.class, () -> dataDir);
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
	RecordedJobMessages jobMessages;

	/** The keys that the engine of core has. */
	@Autowired
	EngineKeys engineKeys;

	@BeforeEach
	void resetTheSettingsAndTheTransport() {
		mongo.getCollection("settings").deleteMany(new Document());
		SettingsRequests.set(mvc, "proxy.servers", "[]");
		jobMessages.reset();
		jobMessages.changeEach(_ -> new byte[0]);
	}

	@Test
	void startGivesTheEngineEachNodeTheSettingsAndTheLimitsWhenTheWorkflowHasEachNodeType() throws JSONException {
		LoggedInUser owner = aMember();
		ObjectNode workflow = WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, owner));
		workflow.set("settings", WorkflowFixture.withEachSetting().get("settings"));

		Map<String, Object> run = start(owner, make(owner, workflow));

		OpenedJobMessage opened = openAndPrint(jobMessages.single());
		JobMessage message = opened.message();
		assertThat(message.run()).as("the run ID").isEqualTo(run.get("run"));
		assertThat(message.tenant()).as("the tenant").isEqualTo(TenantId.SELF_HOST);
		assertThat(message.startedBy()).as("the kind of the sender").isEqualTo("user");
		assertThat(message.startBefore()).as("the latest start time")
			.isEqualTo(Instant.parse((String) run.get("startBefore")));
		JSONAssert.assertEquals("the nodes", workflow.at("/draft/nodes").toString(),
				JSON.writeValueAsString(message.nodes()), JSONCompareMode.STRICT);
		assertThat(message.order()).as("the order")
			.containsExactly(new OrderEntry.Step("getTickets_1"),
					new OrderEntry.Loop("loop_1", List.of(new OrderEntry.If("if_1",
							List.of(new OrderEntry.Step("createCI_1"),
									new OrderEntry.Parallel("parallel_1",
											List.of(List.of(new OrderEntry.Step("updateTicket_1")),
													List.of(new OrderEntry.Step("request_1"))))),
							List.of()))));
		assertThat(message.settings()).as("the settings").isEqualTo(new RunSettings("Europe/Berlin", 600, true));
		assertThat(message.limits()).as("the limits").isEqualTo(DEFAULT_LIMITS);
	}

	/** The invoker has 2 authentication steps, and each value of the connector is a new one. */
	@Test
	void startGivesTheEngineTheConnectorWithEncryptedSecretsWhenANodeUsesIt() {
		LoggedInUser owner = aMember();
		String username = "User-" + UUID.randomUUID();
		String password = "Pw-" + UUID.randomUUID();
		String proxyPassword = "Pw-" + UUID.randomUUID();
		ObjectNode body = ConnectorRequests.body("Users",
				InvokerChanges.upload(mvc, owner, "token-desk.xml", InvokerFiles.authenticationExample()),
				Map.of("url", "https://users.example.org", "username", username, "password", password));
		body.put("timeoutSeconds", 45).put("tlsCertificateCheck", false);
		body.set("proxy", ConnectorRequests.proxy("own", "http://proxy.acme.com:3128", "oc-proxy", proxyPassword));
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));

		start(owner, make(owner, WorkflowFixture.withNode("getUsers_1", """
				{ "type": "operation", "connector": "%s", "operation": "getUsers", "method": "GET", "url": "{url}/users" }
				""".formatted(key))));

		OpenedJobMessage opened = openAndPrint(jobMessages.single());
		assertThat(opened.message().connectors()).as("the connectors").containsOnlyKeys(key);
		ConnectorData connector = opened.message().connectors().get(key);
		assertThat(connector.publicValues()).as("the values").isEqualTo(Map.of("url", "https://users.example.org"));
		assertThat(connector.acceptedAddresses()).as("the addresses").containsExactly("https://users.example.org:443");
		assertThat(connector.timeoutSeconds()).as("the time limit").isEqualTo(45);
		assertThat(connector.tlsCertificateCheck()).as("the TLS certificate check").isFalse();
		assertThat(connector.config())
			.extracting(ConfigItem::name, ConfigItem::access, ConfigItem::lifetime, ConfigItem::value)
			.containsExactly(tuple("url", "public", null, null), tuple("username", "protected", null, null),
					tuple("password", "protected", null, null),
					tuple("sessionID", "private", null, "{#method-A.body.$.sessionID}"),
					tuple("group", "private", null, "{#method-A.body.$.admin}"),
					tuple("token", "private", 3600, "{#method-B.header.$.Authorization}"));
		assertThat(connector.authentication()).extracting(Operation::id).containsExactly("method-A", "method-B");
		Operation first = connector.authentication().getFirst();
		assertThat(first.request().url()).isEqualTo("{url}/oauth2/token");
		assertThat(first.request().schema().fields()).extracting(Field::name, Field::value)
			.containsExactly(tuple("username", "{username}"), tuple("password", "{password}"));
		assertThat(connector.authentication().getLast().responses().getFirst().errorIfs())
			.containsExactly(new ErrorCondition("body.$.error", true, null, null));
		assertThat(connector.proxy().url()).as("the proxy URL").isEqualTo("http://proxy.acme.com:3128");
		assertThat(connector.proxy().username()).as("the proxy username").isEqualTo("oc-proxy");
		assertThat(connector.proxy().noProxyHosts()).as("the hosts without the proxy").isEmpty();
		assertThat(JSON.writeValueAsString(opened.message())).as("the opened data")
			.doesNotContain(username, password, proxyPassword);
		Map<String, String> secrets = OpenedSecrets.ofItems(opened, key);
		System.out.println("The password of the connector in the job message: " + connector.secrets().get("password")
				+ "\nThe same password after the decryption: " + secrets.get("password") + "\n");
		assertThat(secrets).as("the decrypted secrets").isEqualTo(Map.of("username", username, "password", password));
		assertThat(OpenedSecrets.proxyPasswordOf(opened, key)).as("the decrypted proxy password").isEqualTo(proxyPassword);
	}

	/** The number has 34 digits, the most that core accepts for a value of a global variable. */
	@Test
	void startGivesTheEngineTheGlobalVariablesAndTheGlobalProxyWhenARawRequestUsesThem() {
		LoggedInUser owner = aMember();
		String limit = GlobalVariableRequests.aName();
		makeVariable(owner, GlobalVariableRequests.body(limit, "1234567890123456789012345678.901234"));
		String chatToken = GlobalVariableRequests.aName();
		String token = "Token-" + UUID.randomUUID();
		makeVariable(owner, GlobalVariableRequests.secretBody(chatToken, token, "https://chat.example.com"));
		String proxyPassword = "Pw-" + UUID.randomUUID();
		SettingsRequests.set(mvc, "proxy.servers", """
				[ { "id": "main", "url": "http://proxy.acme.com:3128", "username": "oc-proxy", "password": "%s",
				    "no-proxy-hosts": ["localhost"] } ]
				""".formatted(proxyPassword));

		start(owner, make(owner, WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://chat.example.com/messages",
				  "request": { "header": { "Authorization": "Bearer {#global.%s}" }, "body": { "limit": "{#global.%s}" } } }
				""".formatted(chatToken, limit))));

		OpenedJobMessage opened = openAndPrint(jobMessages.single());
		Map<String, GlobalVariableData> variables = opened.message().globalVariables();
		assertThat(variables).as("the global variables").containsOnlyKeys(limit, chatToken);
		assertThat(variables.get(limit)).as("the global variable that is not secret").isEqualTo(
				new GlobalVariableData(new BigDecimal("1234567890123456789012345678.901234"), null, Set.of()));
		assertThat(variables.get(chatToken).value()).as("the value of the secret").isNull();
		assertThat(variables.get(chatToken).addresses()).as("the addresses of the secret")
			.containsExactly("https://chat.example.com:443");
		assertThat(opened.message().globalProxy()).as("the global proxy").isNotNull()
			.extracting(ProxyData::url, ProxyData::username, ProxyData::noProxyHosts)
			.containsExactly("http://proxy.acme.com:3128", "oc-proxy", List.of("localhost"));
		assertThat(JSON.writeValueAsString(opened.message())).as("the opened data").doesNotContain(token, proxyPassword);
		String decrypted = OpenedSecrets.ofGlobalVariable(opened, chatToken);
		System.out.println("The secret global variable in the job message: " + variables.get(chatToken).secret()
				+ "\nThe same secret after the decryption: " + decrypted + "\n");
		assertThat(decrypted).as("the decrypted secret").isEqualTo(token);
		assertThat(OpenedSecrets.ofTheGlobalProxy(opened)).as("the decrypted proxy password").isEqualTo(proxyPassword);
	}

	@Test
	void startGivesTheTransportOnlyAReadableFormatNumberAndRunIdWhenAPersonReadsTheBytes() {
		LoggedInUser owner = aMember();
		String key = make(owner, WorkflowFixture.withEachSetting());

		String run = (String) start(owner, key).get("run");

		byte[] jobMessage = jobMessages.single();
		assertThat(new String(jobMessage, StandardCharsets.ISO_8859_1)).matches("(?s)1\\W+" + run + ".*")
			.doesNotContain("request_1")
			.doesNotContain("api.example.com")
			.doesNotContain("Europe/Berlin")
			.doesNotContain(TenantId.SELF_HOST.value());
		assertThat(Bytes.contains(jobMessage, keyOf(open(jobMessage)))).as("the key of the run in the bytes").isFalse();
	}

	@Test
	void startGivesAnotherKeyAndOtherBytesWhenTheWorkflowStartsAgain() {
		LoggedInUser owner = aMember();
		String key = make(owner, WorkflowFixture.withEachSetting());

		byte[] first = startAndAwaitTheJobMessage(owner, key);
		byte[] second = startAndAwaitTheJobMessage(owner, key);

		assertThat(jobMessages.all()).as("the job messages of 2 runs").hasSize(2);
		assertThat(first).as("the bytes of the first run").isNotEqualTo(second);
		assertThat(keyOf(openAndPrint(first))).as("the key of the first run").isNotEqualTo(keyOf(openAndPrint(second)));
	}

	/** The longest run time of the workflow is 7,200 seconds. An installation admin permits 1 hour. */
	@Test
	void startGivesTheEngineTheFullLogAndTheAdminLimitWhenTheLongestRunTimeOfTheWorkflowIsAboveIt() {
		LoggedInUser owner = aMember();
		String key = make(owner, WorkflowFixture.withSettings("""
				{ "timeZone": "Asia/Tokyo", "maxDurationSeconds": 7200, "fullLog": { "enabled": true } }
				"""));
		SettingsRequests.set(mvc, "runs.max-duration-hours", "1");

		start(owner, key);

		assertThat(open(jobMessages.single()).message().settings()).isEqualTo(new RunSettings("Asia/Tokyo", 3600, true));
	}

	@Test
	void startGivesTheEngineTheDefaultsWhenTheWorkflowHasOnlyATimeZone() {
		LoggedInUser owner = aMember();
		String key = make(owner, WorkflowFixture.withSettings("""
				{ "timeZone": "Asia/Tokyo" }
				"""));

		start(owner, key);

		assertThat(open(jobMessages.single()).message().settings())
			.isEqualTo(new RunSettings("Asia/Tokyo", 86_400, false));
	}

	@Test
	void startGivesTheEngineTheNewLimitsWhenAnAdminChangedTheSettings() {
		LoggedInUser owner = aMember();
		String key = make(owner, WorkflowFixture.withEachSetting());
		byte[] earlier = startAndAwaitTheJobMessage(owner, key);
		SettingsRequests.set(mvc, "runs.max-response-size-mb", "50");
		SettingsRequests.set(mvc, "runs.max-path-seconds", "30");
		SettingsRequests.set(mvc, "runs.max-path-memory-mb", "512");
		SettingsRequests.set(mvc, "runs.max-expression-memory-mb", "64");
		SettingsRequests.set(mvc, "runs.max-expression-seconds", "40");
		SettingsRequests.set(mvc, "runs.max-pages", "700");
		SettingsRequests.set(mvc, "runs.max-script-seconds", "45");
		SettingsRequests.set(mvc, "runs.max-script-memory-mb", "256");
		SettingsRequests.set(mvc, "runs.max-downtime-hours", "2");
		SettingsRequests.set(mvc, "runs.max-crashes", "4");

		byte[] later = startAndAwaitTheJobMessage(owner, key);

		assertThat(jobMessages.all()).as("the job messages of 2 runs").hasSize(2);
		assertThat(open(earlier).message().limits()).as("the limits of the earlier run")
			.isEqualTo(DEFAULT_LIMITS);
		assertThat(open(later).message().limits()).as("the limits of the later run")
			.isEqualTo(new RunLimits(50, 30, 512, 64, 40, 700, 45, 256, 2, 4));
	}

	/** The first run shows that the workflow gives a job message while the owner can use its connector. */
	@Test
	void startGivesTheTransportNothingWhenTheRunFailsAtTheChecks() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String key = make(owner, WorkflowFixture.withEachNodeType(connector));
		assertThat(startAndAwaitTheJobMessage(owner, key)).as("the job message before the delete of the connector")
			.isNotEmpty();
		assertThat(ConnectorRequests.delete(mvc, owner.sessionJwt(), connector)).as("the delete of the connector")
			.hasStatus(HttpStatus.NO_CONTENT);

		Map<String, Object> failed = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);

		assertThat(RunAssertions.errorsOfAFailed(failed)).as("the errors of the checks").isNotEmpty();
		assertThat(jobMessages.all()).as("the job messages after the failed run").hasSize(1);
	}

	/** Prints the run record of a job message that a person changed: another value of 1 encrypted byte. */
	@Test
	void readGivesTheRefusedRunWhenAPersonChangesOneByte() {
		LoggedInUser owner = aMember();
		String key = make(owner, WorkflowFixture.withEachSetting());
		jobMessages.changeEach(JobMessageChanges::changeTheEncryptedPart);

		String run = (String) start(owner, key).get("run");
		jobMessages.awaitTheOneOf(run);

		MvcTestResult read = RunRequests.read(mvc, owner.sessionJwt(), run);
		System.out.println("The run record after a change of 1 byte:\n" + LoginRequests.bodyOf(read) + "\n");
		assertThat(read).hasStatusOk().bodyJson().extractingPath("$.errors[*].code").asArray()
			.containsExactly("job-message-refused");
	}

	/** Prints the bytes, which are readable only at their start, and then the data in them. */
	private OpenedJobMessage openAndPrint(byte[] jobMessage) {
		System.out.println("The job message before the open, " + jobMessage.length + " bytes:\n"
				+ new String(jobMessage, StandardCharsets.US_ASCII).replaceAll("[^\\x20-\\x7e]", ".") + "\n");
		OpenedJobMessage opened = open(jobMessage);
		JobMessage message = opened.message();
		System.out.println("The job message after the open:"
				+ "\n  run: " + message.run()
				+ "\n  tenant: " + message.tenant()
				+ "\n  startedBy: " + message.startedBy()
				+ "\n  startBefore: " + message.startBefore()
				+ "\n  nodes: " + JSON.writerWithDefaultPrettyPrinter().writeValueAsString(message.nodes())
				+ "\n  order: " + message.order()
				+ "\n  connectors: " + JSON.writerWithDefaultPrettyPrinter().writeValueAsString(message.connectors())
				+ "\n  operations: " + JSON.writerWithDefaultPrettyPrinter().writeValueAsString(message.operations())
				+ "\n  globalVariables: "
				+ JSON.writerWithDefaultPrettyPrinter().writeValueAsString(message.globalVariables())
				+ "\n  globalProxy: " + JSON.writerWithDefaultPrettyPrinter().writeValueAsString(message.globalProxy())
				+ "\n  settings: " + message.settings()
				+ "\n  limits: " + message.limits()
				+ "\n  SHA-256 of the key of the run: " + hashOf(keyOf(opened)) + "\n");
		return opened;
	}

	private OpenedJobMessage open(byte[] jobMessage) {
		return new JobMessageOpen(engineKeys).open(jobMessage)
			.orElseThrow(() -> new AssertionError("The engine of core refuses the job message."));
	}

	private static byte[] keyOf(OpenedJobMessage opened) {
		return opened.key().secretKey().getEncoded();
	}

	private static String hashOf(byte[] key) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Makes the workflow with a workflow name of its own, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflow.put("name", "Sync " + UUID.randomUUID()).toString()));
	}

	private void makeVariable(LoggedInUser owner, ObjectNode body) {
		GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	/** Starts the workflow, which must give a run, and gives the job message that core makes after the response. */
	private byte[] startAndAwaitTheJobMessage(LoggedInUser owner, String key) {
		return jobMessages.awaitTheOneOf((String) start(owner, key).get("run"));
	}

	/** The fields of the run record of a start, which core must keep. */
	private Map<String, Object> start(LoggedInUser owner, String key) {
		MvcTestResult start = RunRequests.start(mvc, owner.sessionJwt(), key);
		assertThat(start).as("the start of the workflow").hasStatus(HttpStatus.CREATED);
		return WorkflowRequests.fieldsOf(start);
	}

	/** Records each job message between core and the transport of the application. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
