package io.opencelium.core.connector.nodes;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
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
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The operation of the connectors for the workflows gives the keys of a list of connector keys on which the sender has
 * the access level {@code execute} or a higher one: the connectors of the sender, and the connectors with an ACL entry
 * for the sender or for all OpenCelium users of the tenant. The highest access level counts. The tenant admin has each
 * connector of the tenant. A connector with only {@code view}, a connector without an access level, a connector of
 * another tenant and an unknown key are not in the result, and a connector that is not in the list is not in it either.
 * <p>
 * A test makes each connector and each ACL entry through the endpoints of the connectors, and calls the operation in
 * the tenant of the self-host mode, as a request of the workflows does.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class UsableConnectorsIntegrationTest {

	private static final String CONNECTORS = "connectors";

	private static final String OTHER_TENANT = "tenant-a";

	private static final String UNKNOWN_KEY = "no-such-connector";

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

	private Set<String> keysWithExecute(LoggedInUser sender, List<String> keys) {
		UserPrincipal principal = new UserPrincipal(sender.userId(), TenantId.SELF_HOST, "session-1", Set.of());
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> usableConnectors.keysWithExecute(principal, keys));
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
