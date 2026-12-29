package io.opencelium.core;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.StoredGlobalVariables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

/// The database applies the write of each case, and the connection breaks before the answer: the stored document must
/// not name a secret that does not exist.
@MongoIntegrationTest
@AutoConfigureMockMvc
class UnknownWriteResultTest {

	private static final String VARIABLES = "global_variables";

	private static final String CONNECTORS = "connectors";

	private static final String USERS = "users";

	private static final String FIRST_ETAG = "\"1\"";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, UnknownWriteResultTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	TenantDocuments documents;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	private String collectionWithoutAnswer = "";

	private int lostAnswers;

	private LoggedInUser user;

	@BeforeEach
	void logIn() {
		willAnswer(this::write).given(documents).insert(any());
		willAnswer(this::write).given(documents).update(any(), any(), any());
		willAnswer(this::write).given(documents).findAndModify(any(), any(), any());
		user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void makeOfAGlobalVariableKeepsItsSecretWhenTheConnectionBreaksAfterTheWrite() {
		loseTheAnswers(VARIABLES);

		GlobalVariableRequests.make(mvc, user.sessionJwt(), secretVariable().toString());

		assertExists(storedOfTheUser(VARIABLES).getString("secretId"));
	}

	@Test
	void changeOfAGlobalVariableKeepsItsNewSecretWhenTheConnectionBreaksAfterTheWrite() {
		String key = GlobalVariableRequests
			.keyOf(GlobalVariableRequests.make(mvc, user.sessionJwt(), secretVariable().toString()));
		String replaced = storedOfTheUser(VARIABLES).getString("secretId");
		loseTheAnswers(VARIABLES);

		GlobalVariableRequests.change(mvc, user.sessionJwt(), key, FIRST_ETAG, "{ \"value\": \"" + text() + "\" }");

		String named = storedOfTheUser(VARIABLES).getString("secretId");
		assertThat(named).isNotEqualTo(replaced);
		assertExists(named);
	}

	@Test
	void makeOfAConnectorKeepsItsSecretsWhenTheConnectionBreaksAfterTheWrite() {
		ObjectNode body = ConnectorRequests.body("Desk Prod", ConnectorRequests.uploadTheConnectorDesk(mvc, user),
				Map.of("apiKey", text()));
		body.set("proxy", ownProxy());
		loseTheAnswers(CONNECTORS);

		ConnectorRequests.make(mvc, user.sessionJwt(), body.toString());

		String key = storedOfTheUser(CONNECTORS).getString("_id");
		assertExists(StoredConnectors.secretIdOf(mongo, key, "apiKey"));
		assertExists(StoredConnectors.proxySecretIdOf(mongo, key));
	}

	@Test
	void changeOfAConnectorKeepsItsNewSecretsWhenTheConnectionBreaksAfterTheWrite() {
		String key = ConnectorRequests.makeWithANewInvoker(mvc, user);
		String replaced = StoredConnectors.secretIdOf(mongo, key, "apiKey");
		ObjectNode change = ConnectorRequests.body("", "", Map.of("apiKey", text()));
		change.remove(List.of("name", "invoker"));
		change.set("proxy", ownProxy());
		loseTheAnswers(CONNECTORS);

		ConnectorRequests.changeValues(mvc, user.sessionJwt(), key, FIRST_ETAG, change.toString());

		String named = StoredConnectors.secretIdOf(mongo, key, "apiKey");
		assertThat(named).isNotEqualTo(replaced);
		assertExists(named);
		assertExists(StoredConnectors.proxySecretIdOf(mongo, key));
	}

	@Test
	void startOfTheTotpSetupKeepsItsTotpSecretWhenTheConnectionBreaksAfterTheWrite() {
		loseTheAnswers(USERS);

		LoginRequests.totpSetup(mvc, user.sessionJwt());

		Document stored = mongo.getCollection(USERS).find(new Document("_id", new ObjectId(user.userId()))).first();
		assertThat(stored).isNotNull();
		assertExists(stored.getEmbedded(List.of("totp", "secret", "_id"), String.class));
	}

	private void loseTheAnswers(String collection) {
		collectionWithoutAnswer = collection;
	}

	private Object write(InvocationOnMock write) throws Throwable {
		Object result = write.callRealMethod();
		Object target = write.getArgument(0);
		Class<?> type = target instanceof Class<?> named ? named : target.getClass();
		if (mongo.getCollectionName(type).equals(collectionWithoutAnswer)) {
			lostAnswers++;
			throw new DataAccessResourceFailureException("The connection broke before the answer.");
		}
		return result;
	}

	private Document storedOfTheUser(String collection) {
		Document stored = mongo.getCollection(collection).find(new Document("owner", user.userId())).first();
		assertThat(stored).as("the document that the database applied").isNotNull();
		return stored;
	}

	private void assertExists(String secretId) {
		assertThat(lostAnswers).as("the lost answers").isOne();
		assertThat(secretId).as("the secret ID in the document").isNotNull();
		assertThat(mongo.getCollection(StoredGlobalVariables.SECRETS_COLLECTION)
			.countDocuments(new Document("_id", secretId))).as("the secret that the document names").isOne();
	}

	private static ObjectNode secretVariable() {
		return GlobalVariableRequests.secretBody(GlobalVariableRequests.aName(), text(), "https://chat.example.com");
	}

	private static ObjectNode ownProxy() {
		return ConnectorRequests.proxy("own", "http://proxy.example.com:3128", "desk", text());
	}

	private static String text() {
		return "Pw-" + UUID.randomUUID();
	}

}
