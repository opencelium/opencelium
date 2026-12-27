package io.opencelium.core.dispatch.job;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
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

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OpenedSecrets;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredConnectors;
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
 * The job message has the data of each connector of the workflow with its effective proxy, and for each node the parts of
 * its invoker operation that the engine uses. It has each secret of a connector only as a ciphertext: a value that core
 * keeps as a secret, a text whose item is protected at the turn of the run, and the password of the effective proxy. A
 * run with a secret that core cannot read or decrypt fails, and the engine gets no job message. The transport gets no
 * usable bytes, so each other run waits and sends nothing.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class JobMessageConnectorIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String STATUS_DESK_FILE = "status-desk.xml";

	private static final String STATUS_DESK_URL = "https://status.example.org";

	private static final String PROXY_URL = "http://proxy.acme.com:3128";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, JobMessageConnectorIntegrationTest.class, () -> dataDir);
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

	@Autowired
	EngineKeys engineKeys;

	private final String apiKey = "Key-" + UUID.randomUUID();

	@BeforeEach
	void removeTheGlobalProxyAndResetTheTransport() {
		SettingsRequests.set(mvc, "proxy.servers", "[]");
		jobMessages.reset();
		jobMessages.changeEach(_ -> new byte[0]);
	}

	/**
	 * The node {@code createCI_1} is in an IF in a LOOP. The invoker of {@code updateTicket_1} does not have the operation
	 * of the node. The owner of the workflow has only {@code execute} on the first connector, and no access to its invoker.
	 */
	@Test
	void startGivesTheEngineEachConnectorAndTheOperationOfEachNodeWhenTheWorkflowHasTwoConnectors() {
		LoggedInUser owner = aMember();
		LoggedInUser connectorOwner = aMember();
		String issues = makeAConnector(connectorOwner, InvokerFiles.paginationExample(), Map.of());
		String tickets = makeAConnector(owner, InvokerFiles.defaultValues(), Map.of());
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", issues);
		ObjectNode workflow = WorkflowFixture.withEachNodeType(issues, tickets);
		((ObjectNode) workflow.at("/draft/nodes/getTickets_1")).put("operation", "searchIssues");
		((ObjectNode) workflow.at("/draft/nodes/createCI_1")).put("operation", "listTickets");

		RunAssertions.assertWaiting(start(owner, make(owner, workflow)));

		JobMessage message = open();
		assertThat(message.connectors()).as("the connectors").containsOnlyKeys(issues, tickets);
		assertThat(message.connectors().get(issues)).as("the first connector").satisfies(connector -> {
			assertThat(connector.acceptedAddresses()).containsExactly("https://tracker.example.com:443");
			assertThat(connector.tlsCertificateCheck()).as("the TLS certificate check").isTrue();
			assertThat(connector.proxy()).as("the proxy").isNull();
		});
		assertThat(message.connectors().get(tickets).publicValues()).as("the values of the second connector")
			.isEqualTo(Map.of("url", "https://desk.example.com", "greeting", "  Grüezi  mitenand  "));
		assertThat(message.operations()).as("the operations").containsOnlyKeys("getTickets_1", "createCI_1");
		Operation searchIssues = message.operations().get("getTickets_1");
		assertThat(searchIssues.pagination())
			.isEqualTo(new Pagination("offset", "startAt", null, null, null, "body.$.issues", "body.$.total", null));
		assertThat(searchIssues.request().params()).as("the parameter with the start value")
			.extracting(Parameter::name, Parameter::value)
			.containsExactly(tuple("startAt", new BigDecimal("0")));
		assertThat(message.operations().get("createCI_1").responses().getFirst().errorIfs()).as("the error conditions")
			.containsExactly(new ErrorCondition("body.$.error", null, "tab\tline\nreturn\rend", null),
					new ErrorCondition(null, null, null, "say \"no\" & <stop> 'now'"));
	}

	/** Core keeps the value as the make wrote it: as a text in the first case, and as a secret in the second one. */
	@ParameterizedTest(name = "from {0} to {1}")
	@CsvSource({ "public, protected", "protected, public" })
	void startEncryptsTheValueWhenTheInvokerChangedTheAccessOfItsItem(String atTheMake, String atTheStart) {
		LoggedInUser owner = aMember();
		String team = "Team-" + UUID.randomUUID();
		String connector = makeAConnector(owner, statusDesk(atTheMake),
				Map.of("url", STATUS_DESK_URL, "apiKey", apiKey, "team", team));
		String key = make(owner, WorkflowFixture.withNode("getStatus_1", operation(connector)));
		replaceTheInvoker(owner, statusDesk(atTheStart));

		RunAssertions.assertWaiting(start(owner, key));

		OpenedJobMessage opened = opened();
		JobMessage message = opened.message();
		assertThat(message.connectors()).as("the connectors").containsOnlyKeys(connector);
		ConnectorData data = message.connectors().get(connector);
		assertThat(data.publicValues()).as("the public values").isEqualTo(Map.of("url", STATUS_DESK_URL));
		assertThat(data.config()).extracting(ConfigItem::name, ConfigItem::access)
			.containsExactly(tuple("url", "public"), tuple("apiKey", "protected"), tuple("team", "protected"));
		assertThat(JSON.writeValueAsString(message)).as("the opened data").doesNotContain(team, apiKey);
		assertThat(OpenedSecrets.ofItems(opened, connector)).as("the decrypted secrets")
			.isEqualTo(Map.of("apiKey", apiKey, "team", team));
	}

	/** Core still keeps the value of the item {@code team} as a secret of the connector. */
	@Test
	void startLeavesOutTheSecretWhenTheInvokerNoLongerHasItsItem() {
		LoggedInUser owner = aMember();
		String connector = makeAConnector(owner, statusDesk("protected"),
				Map.of("url", STATUS_DESK_URL, "apiKey", apiKey, "team", "Team-" + UUID.randomUUID()));
		String key = make(owner, WorkflowFixture.withNode("getStatus_1", operation(connector)));
		replaceTheInvoker(owner, InvokerFiles.statusDesk("{url}/status", true, ""));

		RunAssertions.assertWaiting(start(owner, key));

		assertThat(OpenedSecrets.ofItems(opened(), connector)).as("the decrypted secrets")
			.isEqualTo(Map.of("apiKey", apiKey));
	}

	/**
	 * A connector has the proxy mode {@code inherit} when its make gives no proxy. The proxy password has a ciphertext of its
	 * own for each connector, because a ciphertext decrypts only at its place.
	 */
	@Test
	void startGivesTheEngineTheGlobalProxyWithItsEncryptedPasswordWhenTwoConnectorsInheritIt() {
		String proxyPassword = aProxyPassword();
		setTheGlobalProxy(PROXY_URL, proxyPassword);
		LoggedInUser owner = aMember();
		Map<String, String> values = Map.of("url", STATUS_DESK_URL, "apiKey", apiKey);
		String first = makeAConnector(owner, statusDesk("public"), values);
		String second = makeAConnector(owner, statusDesk("public"), values);

		RunAssertions.assertWaiting(start(owner, make(owner, WorkflowFixture
			.withNodes(Map.of("getStatus_1", operation(first), "getStatus_2", operation(second))))));

		OpenedJobMessage opened = opened();
		assertThat(opened.message().connectors()).as("the connectors").containsOnlyKeys(first, second);
		assertProxy(opened, first, proxyPassword, List.of("localhost", "*.acme.com"));
		assertProxy(opened, second, proxyPassword, List.of("localhost", "*.acme.com"));
	}

	@Test
	void startGivesTheEngineTheGlobalProxyWithoutALoginWhenItHasOnlyAUrl() {
		SettingsRequests.set(mvc, "proxy.servers", """
				[ { "id": "main", "url": "%s" } ]
				""".formatted(PROXY_URL));
		LoggedInUser owner = aMember();
		String connector = makeAConnector(owner, statusDesk("public"), Map.of("url", STATUS_DESK_URL, "apiKey", apiKey));

		RunAssertions.assertWaiting(
				start(owner, make(owner, WorkflowFixture.withNode("getStatus_1", operation(connector)))));

		JobMessage message = open();
		assertThat(message.connectors()).as("the connectors").containsOnlyKeys(connector);
		assertThat(message.connectors().get(connector).proxy()).as("the proxy")
			.isEqualTo(new ProxyData(PROXY_URL, null, null, List.of()));
	}

	@Test
	void startGivesTheEngineTheOwnProxyWithItsEncryptedPasswordWhenAGlobalProxyIsSetToo() {
		setTheGlobalProxy("http://global.acme.com:3128", aProxyPassword());
		String ownPassword = aProxyPassword();
		LoggedInUser owner = aMember();
		String connector = makeAConnectorWithItsOwnProxy(owner, ownPassword);

		RunAssertions.assertWaiting(
				start(owner, make(owner, WorkflowFixture.withNode("getStatus_1", operation(connector)))));

		OpenedJobMessage opened = opened();
		assertThat(opened.message().connectors()).as("the connectors").containsOnlyKeys(connector);
		assertProxy(opened, connector, ownPassword, List.of());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("secretsThatCoreCannotRead")
	void startFailsWithDataNotReadableWhenCoreCannotReadASecret(BiConsumer<MongoTemplate, String> damage)
			throws JSONException {
		LoggedInUser owner = aMember();
		String connector = makeAConnectorWithItsOwnProxy(owner, aProxyPassword());
		String key = make(owner, WorkflowFixture.withNode("getStatus_1", operation(connector)));
		damage.accept(mongo, connector);

		Map<String, Object> failed = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), key);

		RunAssertions.assertFailed(failed, """
				[ { "code": "data-not-readable" } ]
				""");
		assertThat(jobMessages.all()).as("the job messages of the failed run").isEmpty();
		MvcTestResult read = RunRequests.read(mvc, owner.sessionJwt(), (String) failed.get("run"));
		assertThat(read).as("the read of the owner").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read of the owner").isEqualTo(failed);
	}

	static Stream<Named<BiConsumer<MongoTemplate, String>>> secretsThatCoreCannotRead() {
		return Stream.of(
				Named.of("a damaged value", (mongo, connector) -> StoredConnectors.damageSecret(mongo,
						StoredConnectors.secretIdOf(mongo, connector, "apiKey"))),
				Named.of("a missing value", (mongo, connector) -> StoredConnectors.removeSecret(mongo,
						StoredConnectors.secretIdOf(mongo, connector, "apiKey"))),
				Named.of("a damaged proxy password", (mongo, connector) -> StoredConnectors.damageSecret(mongo,
						StoredConnectors.proxySecretIdOf(mongo, connector))));
	}

	/** With this mode, the credentials of a connector never go through the proxy of the tenant admin. */
	@Test
	void startGivesTheEngineNoProxyWhenTheConnectorHasTheModeNoneAndAGlobalProxyIsSet() {
		SettingsRequests.set(mvc, "proxy.servers", """
				[ { "id": "main", "url": "http://proxy.acme.com:3128" } ]
				""");
		LoggedInUser owner = aMember();
		ObjectNode body = ConnectorRequests.body("Desk " + UUID.randomUUID(),
				InvokerChanges.upload(mvc, owner, STATUS_DESK_FILE, statusDesk("public")),
				Map.of("url", STATUS_DESK_URL, "apiKey", apiKey));
		body.putObject("proxy").put("mode", "none");
		String connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));

		RunAssertions.assertWaiting(
				start(owner, make(owner, WorkflowFixture.withNode("getStatus_1", operation(connector)))));

		JobMessage message = open();
		assertThat(message.connectors()).as("the connectors").containsOnlyKeys(connector);
		assertThat(message.connectors().get(connector).proxy()).as("the proxy").isNull();
	}

	/**
	 * The owner of the workflow can have no access to the invoker, and a text of an operation can be a credential or very
	 * long. So the job message has only the parts of an operation that the engine uses.
	 */
	@Test
	void startLeavesOutThePartsOfAnOperationThatTheEngineDoesNotUseWhenANodeNamesIt() {
		LoggedInUser owner = aMember();
		String connector = makeAConnector(owner, """
				<invoker formatVersion="1">
				  <name>Issue Tracker</name>
				  <config><item name="url" access="public" required="true">https://tracker.example.com</item></config>
				  <operations test="searchIssues">
				    <operation id="searchIssues" name="Unused name">
				      <description>Unused description</description>
				      <request method="GET" url="{url}/unused-path">
				        <headers><header name="X-Unused">Unused header</header></headers>
				        <params>
				          <param name="startAt" in="query" type="integer">0</param>
				          <param name="unusedParameter" in="query" type="string">Unused value</param>
				        </params>
				      </request>
				      <pagination kind="offset" param="startAt" items="body.$.issues" total="body.$.total"/>
				      <responses>
				        <response status="200"><errorIf path="body.$.error" exists="true"/></response>
				      </responses>
				    </operation>
				  </operations>
				</invoker>
				""", Map.of());
		String node = operation(connector).replace("getStatus", "searchIssues");

		RunAssertions.assertWaiting(start(owner, make(owner, WorkflowFixture.withNode("getIssues_1", node))));

		JobMessage message = open();
		Operation operation = message.operations().get("getIssues_1");
		assertThat(operation).as("the operation").isNotNull();
		assertThat(operation.pagination())
			.isEqualTo(new Pagination("offset", "startAt", null, null, null, "body.$.issues", "body.$.total", null));
		assertThat(operation.responses()).as("the responses").hasSize(1);
		assertThat(operation.responses().getFirst().status()).isEqualTo("200");
		assertThat(operation.responses().getFirst().errorIfs())
			.containsExactly(new ErrorCondition("body.$.error", true, null, null));
		assertThat(JSON.writeValueAsString(message.operations())).as("the operations")
			.doesNotContainIgnoringCase("unused");
	}

	/**
	 * The text of an error condition has 1 MB, and 110 nodes name its operation. The bytes of such a job message are small,
	 * but the engine would need the memory for all texts. The first start shows that 1 node with this text is permitted.
	 */
	@Test
	void startFailsWithJobMessageTooLargeWhenManyNodesNameAnOperationWithALongText() throws JSONException {
		LoggedInUser owner = aMember();
		String text = "x".repeat(1024 * 1024);
		String connector = makeAConnector(owner, InvokerFiles.paginationExample()
			.replace("<response status=\"200\"/>",
					"<response status=\"200\"><errorIf contains=\"" + text + "\"/></response>"), Map.of());
		String node = operation(connector).replace("getStatus", "listProjects");
		RunAssertions.assertWaiting(start(owner, make(owner, WorkflowFixture.withNode("getProjects_1", node))));
		assertThat(jobMessages.single()).as("the job message with 1 node").isNotEmpty();
		jobMessages.reset();
		Map<String, String> nodes = new LinkedHashMap<>();
		IntStream.rangeClosed(1, 110).forEach(number -> nodes.put("getProjects_" + number, node));

		ObjectNode workflow = WorkflowFixture.withNodes(nodes).put("name", "Sync many projects");

		Map<String, Object> failed = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), make(owner, workflow));

		RunAssertions.assertFailed(failed, """
				[ { "code": "job-message-too-large" } ]
				""");
		assertThat((String) RunAssertions.errorsOfAFailed(failed).getFirst().get("message")).as("the message")
			.contains("100 MB");
		assertThat(jobMessages.all()).as("the job messages of the failed run").isEmpty();
	}

	/** The invoker {@code Status Desk} with 1 more item, {@code team}. */
	private static String statusDesk(String accessOfTeam) {
		return InvokerFiles.statusDesk("{url}/status", true, "<item name=\"team\" access=\"" + accessOfTeam + "\"/>");
	}

	private void replaceTheInvoker(LoggedInUser owner, String invokerFile) {
		assertThat(InvokerRequests.keysOf(InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile(STATUS_DESK_FILE, invokerFile))))
			.as("the changed invoker").hasSize(1);
	}

	private static String aProxyPassword() {
		return "Pw-" + UUID.randomUUID();
	}

	private void setTheGlobalProxy(String url, String password) {
		SettingsRequests.set(mvc, "proxy.servers", """
				[ { "id": "main", "url": "%s", "username": "oc-proxy", "password": "%s",
				    "no-proxy-hosts": ["localhost", "*.acme.com"] } ]
				""".formatted(url, password));
	}

	/** The connector has the proxy {@link #PROXY_URL}, and the data has its proxy password only as a ciphertext. */
	private static void assertProxy(OpenedJobMessage opened, String connector, String password,
			List<String> noProxyHosts) {
		assertThat(opened.message().connectors().get(connector).proxy()).as("the proxy")
			.extracting(ProxyData::url, ProxyData::username, ProxyData::noProxyHosts)
			.containsExactly(PROXY_URL, "oc-proxy", noProxyHosts);
		assertThat(JSON.writeValueAsString(opened.message())).as("the opened data").doesNotContain(password);
		assertThat(OpenedSecrets.proxyPasswordOf(opened, connector)).as("the decrypted proxy password")
			.isEqualTo(password);
	}

	/** Makes a connector from a new invoker, with the proxy URL {@link #PROXY_URL} and a value for each required item. */
	private String makeAConnectorWithItsOwnProxy(LoggedInUser owner, String proxyPassword) {
		ObjectNode body = ConnectorRequests.body("Desk " + UUID.randomUUID(),
				InvokerChanges.upload(mvc, owner, STATUS_DESK_FILE, statusDesk("public")),
				Map.of("url", STATUS_DESK_URL, "apiKey", apiKey));
		body.set("proxy", ConnectorRequests.proxy("own", PROXY_URL, "oc-proxy", proxyPassword));
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	/** Makes a connector from a new invoker, without a proxy of its own. */
	private String makeAConnector(LoggedInUser owner, String invokerFile, Map<String, String> values) {
		String invoker = InvokerChanges.upload(mvc, owner, STATUS_DESK_FILE, invokerFile);
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk " + UUID.randomUUID(), invoker, values).toString()));
	}

	private static String operation(String connector) {
		return """
				{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET", "url": "{url}/status" }
				""".formatted(connector);
	}

	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private MvcTestResult start(LoggedInUser owner, String key) {
		return RunRequests.start(mvc, owner.sessionJwt(), key);
	}

	/** The only job message since the last reset, as the engine opens it. */
	private OpenedJobMessage opened() {
		return new JobMessageOpen(engineKeys).open(jobMessages.single()).orElseThrow();
	}

	private JobMessage open() {
		return opened().message();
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
