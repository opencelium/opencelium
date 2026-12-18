package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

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
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rule "member" protects the make of a connector on {@code POST /api/connectors}. An OpenCelium user without a role
 * gets the status code 403 with the error {@code access-denied}, also with a valid body and the access level
 * {@code view} on the invoker, and core keeps no connector and no secret. An OpenCelium user with the role
 * {@code MEMBER} or the role {@code ADMIN} makes the connector from the same invoker. The rule applies only to the
 * make: an OpenCelium user without a role still lists and reads a connector that an ACL entry gives to it.
 * <p>
 * The invoker of the tests is {@link InvokerFiles#connectorExample()}, with the protected item {@code apiKey},
 * required. Its owner has the role {@code MEMBER} and gives each OpenCelium user the access level {@code view} on it
 * through the share endpoint of the invoker. Each case logs in its own new OpenCelium users.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorMakeRoleTest {

	private static final String CONNECTORS = "connectors";

	private static final String TENANT_SECRETS = "tenant_secrets";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorMakeRoleTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void makeGivesAccessDeniedAndKeepsNoConnectorAndNoSecretWhenTheUserHasNoRole() {
		String invokerKey = aConnectorInvokerSharedWithEachUser();
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
		Set<String> secretsBefore = secretIds();

		MvcTestResult make = ConnectorRequests.make(mvc, user.sessionJwt(), validBody(invokerKey));

		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(connectorsOf(user)).as("the connectors of the user").isZero();
		assertThat(secretIds()).as("the secrets of the tenants").isEqualTo(secretsBefore);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { Roles.MEMBER, Roles.ADMIN })
	void makeGivesCreatedAndKeepsTheConnectorWhenTheUserHasTheRole(String role) {
		String invokerKey = aConnectorInvokerSharedWithEachUser();
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, role);

		MvcTestResult make = ConnectorRequests.make(mvc, user.sessionJwt(), validBody(invokerKey));

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		assertThat(connectorsOf(user)).as("the connectors of the user").isOne();
	}

	@Test
	void listAndReadGiveTheSharedConnectorWhenTheUserHasNoRole() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, "connector-desk.xml", InvokerFiles.connectorExample());
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), validBody(invokerKey)));
		assertThat(ConnectorRequests.share(mvc, owner.sessionJwt(), key, InvokerRequests.shareWithEveryoneBody("view")))
			.as("the share of the connector with each OpenCelium user").hasStatusOk();
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);

		MvcTestResult list = ConnectorRequests.list(mvc, user.sessionJwt());
		MvcTestResult read = ConnectorRequests.read(mvc, user.sessionJwt(), key);

		assertThat(list).as("the list of the user without a role").hasStatusOk();
		List<String> listed = JsonPath.read(LoginRequests.bodyOf(list), "$[*].key");
		assertThat(listed).as("the connector keys of the list").contains(key);
		assertThat(read).as("the read of the user without a role").hasStatusOk();
	}

	/**
	 * A new OpenCelium user with the role {@code MEMBER} uploads {@link InvokerFiles#connectorExample()} and gives each
	 * OpenCelium user the access level {@code view} on it.
	 *
	 * @return the invoker key
	 */
	private String aConnectorInvokerSharedWithEachUser() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, "connector-desk.xml", InvokerFiles.connectorExample());
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), invokerKey,
				InvokerRequests.shareWithEveryoneBody("view")))
			.as("the share of the invoker with each OpenCelium user").hasStatusOk();
		return invokerKey;
	}

	/** A body of a make that keeps all rules: a connector name and a value for each required item. */
	private static String validBody(String invokerKey) {
		return ConnectorRequests.body("Desk Prod", invokerKey,
				Map.of("url", "https://desk.example.org", "apiKey", "Key-" + UUID.randomUUID())).toString();
	}

	private long connectorsOf(LoggedInUser user) {
		return mongo.getCollection(CONNECTORS).countDocuments(new Document("owner", user.userId()));
	}

	/** The ID of each secret of the tenants, the document ID in the collection of the tenant secrets. */
	private Set<String> secretIds() {
		Set<String> ids = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(ids::add);
		return ids;
	}

}
