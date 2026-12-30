package io.opencelium.core.connector.nodes;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.WithoutBackgroundWork;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The operation of the connectors for the workflows gives the keys of a list of connector keys on which the sender has
 * the access level {@code execute} or a higher one: the connectors of the sender, and the connectors with an ACL entry
 * for the sender or for all OpenCelium users of the tenant. The highest access level counts. The tenant admin has each
 * connector of the tenant. A connector with only {@code view}, a connector without an access level, a connector of
 * another tenant and an unknown key are not in the result, and a connector that is not in the list is not in it either.
 * <p>
 * The second operation gives, for each connector with {@code execute}, the given item names that are public items of its
 * invoker. The sender needs no access level on the invoker. A protected item, a private item and an unknown name are not
 * in the result, and the result has no public item that the caller did not name. A connector without a public item among
 * the given names has an empty entry, and a connector without {@code execute} has none.
 * <p>
 * A test makes each connector and each ACL entry through the endpoints of the connectors, and calls the operation in
 * the tenant of the self-host mode, as a request of the workflows does.
 */
@MongoIntegrationTest
@WithoutBackgroundWork
@AutoConfigureMockMvc
class UsableConnectorsIntegrationTest {

	private static final String CONNECTORS = "connectors";

	private static final String OTHER_TENANT = "tenant-a";

	private static final String UNKNOWN_KEY = "no-such-connector";

	/** The run queue has the longest interval between 2 looks into the database: 4 seconds. */
	private static final Duration LONGER_THAN_EACH_INTERVAL = Duration.ofSeconds(5);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(20);

	/** An invoker with the protected item {@code url} and the public item {@code host}. */
	private static final String INVOKER_WITH_A_PROTECTED_URL = """
			<invoker formatVersion="1">
			  <name>Protected Desk</name>
			  <config>
			    <item name="host" access="public" required="true"/>
			    <item name="url" access="protected"/>
			  </config>
			  <operations>
			    <operation id="getTicket" name="Get a ticket">
			      <request method="GET" url="{host}/tickets"/>
			      <responses>
			        <response status="200"/>
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, UsableConnectorsIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	UsableConnectors usableConnectors;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@AfterEach
	void clearTheLogin() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void keysWithExecuteGivesTheKeysFromExecuteUpWhenTheSenderHasAnEntryWithEachAccessLevel() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Map<String, String> keys = makeConnectors(owner, "None", "View", "Execute", "Edit", "Delete", "Admin");
		share(owner, keys.get("View"), entryFor(sender, "view"));
		share(owner, keys.get("Execute"), entryFor(sender, "execute"));
		share(owner, keys.get("Edit"), entryFor(sender, "edit"));
		share(owner, keys.get("Delete"), entryFor(sender, "delete"));
		share(owner, keys.get("Admin"), entryFor(sender, "admin"));

		Set<String> usable = keysWithExecute(sender, List.copyOf(keys.values()));

		assertThat(usable).containsExactlyInAnyOrder(keys.get("Execute"), keys.get("Edit"), keys.get("Delete"),
				keys.get("Admin"));
	}

	/** The sender has {@code view} on the connector {@code Both} of its own entry, and {@code execute} as each user. */
	@Test
	void keysWithExecuteUsesTheHighestAccessLevelWhenAnEntryIsForAllOpenCeliumUsers() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Map<String, String> keys = makeConnectors(owner, "View", "Execute", "Both");
		share(owner, keys.get("View"), InvokerRequests.shareWithEveryoneBody("view"));
		share(owner, keys.get("Execute"), InvokerRequests.shareWithEveryoneBody("execute"));
		share(owner, keys.get("Both"), entryFor(sender, "view"));
		share(owner, keys.get("Both"), InvokerRequests.shareWithEveryoneBody("execute"));

		Set<String> usable = keysWithExecute(sender, List.copyOf(keys.values()));

		assertThat(usable).containsExactlyInAnyOrder(keys.get("Execute"), keys.get("Both"));
	}

	/** The owner has 2 connectors, and the list names only 1 of them. */
	@Test
	void keysWithExecuteGivesOnlyTheKeysOfTheListWhenTheSenderOwnsMoreConnectors() {
		LoggedInUser owner = aMember();
		Map<String, String> keys = makeConnectors(owner, "Used", "Unused");

		assertThat(keysWithExecute(owner, List.of(keys.get("Used"), UNKNOWN_KEY))).containsExactly(keys.get("Used"));
		assertThat(keysWithExecute(owner, List.of(UNKNOWN_KEY))).as("only an unknown key").isEmpty();
		assertThat(keysWithExecute(owner, List.of())).as("no key").isEmpty();
	}

	/** The connector has no ACL entry, so only the rule "tenant admin" gives access to another user than the owner. */
	@Test
	void keysWithExecuteGivesTheConnectorOfAnotherOwnerWhenTheSenderIsTheTenantAdmin() {
		String key = makeConnectors(aMember(), "Desk Prod").get("Desk Prod");
		LoggedInUser member = aMember();
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);

		logIn(admin, Roles.ADMIN);
		assertThat(keysWithExecute(admin, List.of(key, UNKNOWN_KEY))).as("the tenant admin").containsExactly(key);
		logIn(member, Roles.MEMBER);
		assertThat(keysWithExecute(member, List.of(key, UNKNOWN_KEY))).as("another member").isEmpty();
	}

	/**
	 * In the self-host mode no request runs for another tenant, so the test moves the stored connector to another
	 * tenant of the same database.
	 */
	@Test
	void keysWithExecuteLeavesTheConnectorOutForTheOwnerAndTheTenantAdminWhenItBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		Map<String, String> keys = makeConnectors(owner, "Here", "There");
		long moved = mongo.getCollection(CONNECTORS)
			.updateOne(new Document("_id", keys.get("There")),
					new Document("$set", new Document("tenantId", OTHER_TENANT)))
			.getModifiedCount();
		assertThat(moved).as("the connectors in the other tenant").isEqualTo(1L);
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);

		assertThat(keysWithExecute(owner, List.copyOf(keys.values()))).as("the owner")
			.containsExactly(keys.get("Here"));
		logIn(admin, Roles.ADMIN);
		assertThat(keysWithExecute(admin, List.copyOf(keys.values()))).as("the tenant admin")
			.containsExactly(keys.get("Here"));
	}

	/** The invoker also has the public items {@code label} and {@code team}, and the test does not name them. */
	@Test
	void publicItemsWithExecuteGivesOnlyTheGivenNamesOfPublicItemsWhenTheInvokerHasItemsOfEachAccess() {
		LoggedInUser owner = aMember();
		Map<String, String> keys = makeConnectors(owner, "Desk", "Desk 2");
		Set<String> names = Set.of("url", "api.version", "apiKey", "$secret", "authorization", "URL", "unknown");

		Map<String, Set<String>> publicItems = publicItemsWithExecute(owner,
				Map.of(keys.get("Desk"), names, keys.get("Desk 2"), Set.of("apiKey", "authorization", "unknown")));

		assertThat(publicItems)
			.isEqualTo(Map.of(keys.get("Desk"), Set.of("url", "api.version"), keys.get("Desk 2"), Set.of()));
	}

	/** Each invoker has the item {@code url}, and only that of the connector {@code Public} has it as a public item. */
	@Test
	void publicItemsWithExecuteUsesTheInvokerOfEachConnectorWhenAnItemIsPublicInOnlyOneOfThem() {
		LoggedInUser owner = aMember();
		String publicUrl = makeConnectors(owner, "Public").get("Public");
		String protectedUrl = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Protected", InvokerChanges.upload(mvc, owner, "protected-desk.xml", INVOKER_WITH_A_PROTECTED_URL),
					Map.of("host", "https://desk.example.com"))
			.toString()));

		Map<String, Set<String>> publicItems = publicItemsWithExecute(owner,
				Map.of(publicUrl, Set.of("url", "host"), protectedUrl, Set.of("url", "host")));

		assertThat(publicItems).isEqualTo(Map.of(publicUrl, Set.of("url"), protectedUrl, Set.of("host")));
	}

	/** The sender has no access level on the invoker of the connectors. */
	@Test
	void publicItemsWithExecuteLeavesAConnectorOutWhenTheSenderHasNoExecuteOnIt() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Map<String, String> keys = makeConnectors(owner, "None", "View", "Execute");
		share(owner, keys.get("View"), entryFor(sender, "view"));
		share(owner, keys.get("Execute"), entryFor(sender, "execute"));
		String invoker = mongo.getCollection(CONNECTORS)
			.find(new Document("_id", keys.get("Execute")))
			.first()
			.getString("invoker");
		assertThat(InvokerRequests.read(mvc, sender.sessionJwt(), invoker)).as("the read of the invoker")
			.hasStatus(HttpStatus.NOT_FOUND);

		Map<String, Set<String>> publicItems = publicItemsWithExecute(sender,
				Map.of(keys.get("None"), Set.of("url"), keys.get("View"), Set.of("url"), keys.get("Execute"),
						Set.of("url", "apiKey"), UNKNOWN_KEY, Set.of("url")));

		assertThat(publicItems).isEqualTo(Map.of(keys.get("Execute"), Set.of("url")));
	}

	/** The sender has {@code view} on the connector {@code Both} of its own entry, and {@code execute} as each user. */
	@Test
	void publicItemsWithExecuteUsesTheHighestAccessLevelWhenAnEntryIsForAllOpenCeliumUsers() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		Map<String, String> keys = makeConnectors(owner, "View", "Execute", "Both");
		share(owner, keys.get("View"), InvokerRequests.shareWithEveryoneBody("view"));
		share(owner, keys.get("Execute"), InvokerRequests.shareWithEveryoneBody("execute"));
		share(owner, keys.get("Both"), entryFor(sender, "view"));
		share(owner, keys.get("Both"), InvokerRequests.shareWithEveryoneBody("execute"));

		Map<String, Set<String>> publicItems = publicItemsWithExecute(sender, Map.of(keys.get("View"), Set.of("url"),
				keys.get("Execute"), Set.of("url", "apiKey"), keys.get("Both"), Set.of("team")));

		assertThat(publicItems)
			.isEqualTo(Map.of(keys.get("Execute"), Set.of("url"), keys.get("Both"), Set.of("team")));
	}

	/** The connector has no ACL entry. A protected item is no public item for the tenant admin too. */
	@Test
	void publicItemsWithExecuteGivesTheConnectorOfAnotherOwnerWhenTheSenderIsTheTenantAdmin() {
		String key = makeConnectors(aMember(), "Desk Prod").get("Desk Prod");
		LoggedInUser member = aMember();
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		Map<String, Set<String>> names = Map.of(key, Set.of("url", "apiKey"), UNKNOWN_KEY, Set.of("url"));

		logIn(admin, Roles.ADMIN);
		assertThat(publicItemsWithExecute(admin, names)).as("the tenant admin")
			.isEqualTo(Map.of(key, Set.of("url")));
		logIn(member, Roles.MEMBER);
		assertThat(publicItemsWithExecute(member, names)).as("another member").isEmpty();
	}

	/** The test moves the stored connector to another tenant, as the test of the first operation does. */
	@Test
	void publicItemsWithExecuteLeavesTheConnectorOutForTheOwnerAndTheTenantAdminWhenItBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		Map<String, String> keys = makeConnectors(owner, "Here", "There");
		long moved = mongo.getCollection(CONNECTORS)
			.updateOne(new Document("_id", keys.get("There")),
					new Document("$set", new Document("tenantId", OTHER_TENANT)))
			.getModifiedCount();
		assertThat(moved).as("the connectors in the other tenant").isEqualTo(1L);
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		Map<String, Set<String>> names = Map.of(keys.get("Here"), Set.of("url"), keys.get("There"), Set.of("url"));

		assertThat(publicItemsWithExecute(owner, names)).as("the owner")
			.isEqualTo(Map.of(keys.get("Here"), Set.of("url")));
		logIn(admin, Roles.ADMIN);
		assertThat(publicItemsWithExecute(admin, names)).as("the tenant admin")
			.isEqualTo(Map.of(keys.get("Here"), Set.of("url")));
	}

	/** A delete of the invoker at the same time as the make of the connector can leave a connector without an invoker. */
	@Test
	void publicItemsWithExecuteGivesNoNameForAConnectorWhenItsInvokerDoesNotExist() {
		LoggedInUser owner = aMember();
		Map<String, String> keys = makeConnectors(owner, "With", "Without");
		long changed = mongo.getCollection(CONNECTORS)
			.updateOne(new Document("_id", keys.get("Without")),
					new Document("$set", new Document("invoker", "no-such-invoker")))
			.getModifiedCount();
		assertThat(changed).as("the connectors without an invoker").isEqualTo(1L);

		Map<String, Set<String>> publicItems = publicItemsWithExecute(owner,
				Map.of(keys.get("With"), Set.of("url"), keys.get("Without"), Set.of("url")));

		assertThat(publicItems).isEqualTo(Map.of(keys.get("With"), Set.of("url"), keys.get("Without"), Set.of()));
	}

	/** The profiler of the database names each query of the operation. The 3 connectors have 2 invokers. */
	@Test
	void publicItemsWithExecuteReadsTheConnectorsAndTheInvokersWithOneQueryEachWhenTheMapHasMoreConnectors() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		Map<String, String> keys = makeConnectors(owner, "First", "Second");
		String third = makeConnectors(other, "Third").get("Third");
		share(other, third, entryFor(owner, "execute"));
		Map<String, Set<String>> names = Map.of(keys.get("First"), Set.of("url"), keys.get("Second"), Set.of("team"),
				third, Set.of("label"));
		Map<String, Set<String>> publicItems = new LinkedHashMap<>();

		List<String> collections = collectionsOfTheQueriesOf(
				() -> publicItems.putAll(publicItemsWithExecute(owner, names)));

		assertThat(publicItems).isEqualTo(names);
		assertThat(collections).as("the collection of each query").containsExactlyInAnyOrder(CONNECTORS, "invokers");
	}

	/** The control of the test above: a query of core without a request would count as a query of the operation. */
	@Test
	void profilerNamesNoQueryWhenNoOperationRuns() {
		List<String> collections = collectionsOfTheQueriesOf(
				() -> await().during(LONGER_THAN_EACH_INTERVAL).atMost(LONGEST_WAIT).until(() -> true));

		assertThat(collections).as("the collection of each query").isEmpty();
	}

	private Set<String> keysWithExecute(LoggedInUser sender, List<String> keys) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> usableConnectors.keysWithExecute(principalOf(sender), keys));
	}

	private Map<String, Set<String>> publicItemsWithExecute(LoggedInUser sender,
			Map<String, Set<String>> itemNamesByConnector) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> usableConnectors.publicItemsWithExecute(principalOf(sender), itemNamesByConnector));
	}

	private static UserPrincipal principalOf(LoggedInUser user) {
		return new UserPrincipal(user.userId(), TenantId.SELF_HOST, "session-1", Set.of());
	}

	/** Runs the step with the profiler of the database, and gives the collection of each query of it. */
	private List<String> collectionsOfTheQueriesOf(Runnable step) {
		MongoDatabase database = mongo.getDb();
		database.getCollection("system.profile").drop();
		database.runCommand(new Document("profile", 2));
		try {
			step.run();
		}
		finally {
			database.runCommand(new Document("profile", 0));
		}
		String start = database.getName() + ".";
		return database.getCollection("system.profile")
			.find(new Document("op", "query"))
			.map(query -> query.getString("ns").substring(start.length()))
			.into(new ArrayList<>());
	}

	/** Puts the login of the OpenCelium user with the role into the security context, as a request has it. */
	private static void logIn(LoggedInUser user, String role) {
		SecurityContextHolder.getContext()
			.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user.userId(), null,
					List.of(new SimpleGrantedAuthority(Roles.authorityOf(role)))));
	}

	/** Makes 1 connector of the owner with each name from 1 new invoker, and gives the connector keys by name. */
	private Map<String, String> makeConnectors(LoggedInUser owner, String... names) {
		String invoker = InvokerChanges.upload(mvc, owner, "connector-desk.xml", InvokerFiles.connectorExample());
		Map<String, String> keys = new LinkedHashMap<>();
		for (String name : names) {
			Map<String, String> values = Map.of("apiKey", "Key-" + UUID.randomUUID());
			keys.put(name, ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
					ConnectorRequests.body(name, invoker, values).toString())));
		}
		return keys;
	}

	private void share(LoggedInUser owner, String key, String entry) {
		assertThat(ConnectorRequests.share(mvc, owner.sessionJwt(), key, entry)).as("the share").hasStatusOk();
	}

	private String entryFor(LoggedInUser user, String level) {
		return InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
