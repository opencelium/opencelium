package io.opencelium.core.variables.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import com.mongodb.ExplainVerbosity;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.UserRequests;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An OpenCelium user, also the tenant admin, owns 500 global variables or less. The list has no pages, so without a limit
 * the list of 1 owner can fill the memory of core. The next make gets the status code 409 and keeps nothing, also no
 * secret. Only the global variables that the sender owns count, and not those that other OpenCelium users share with it.
 * <p>
 * An owner can still have more than 500: the delete of an OpenCelium user moves its global variables to a new owner. These
 * stay as they are, and only a make is refused.
 * <p>
 * A test makes 1 global variable through the endpoint, and the others are copies of its document.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class GlobalVariableNumberTest {

	private static final int LIMIT = 500;

	private static final String TOO_MANY = "too-many-global-variables";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableNumberTest.class, () -> dataDir);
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

	@Test
	void makeIsRefusedAndKeepsNothingOnlyWhenTheSenderOwns500GlobalVariables() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ownVariables(owner, LIMIT - 1);

		GlobalVariableRequests.keyOf(make(owner));
		MvcTestResult refused = make(owner);

		LoginRequests.assertProblem(refused, HttpStatus.CONFLICT, TOO_MANY);
		assertThat(variablesOf(owner)).as("the global variables of the owner").isEqualTo(LIMIT);
	}

	/** Core keeps a secret before its global variable, so the check of the number must come before both. */
	@Test
	void makeKeepsNoSecretWhenTheSenderOwns500GlobalVariables() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ownVariables(owner, LIMIT);
		StoredGlobalVariables storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
		Set<String> before = storage.secretIds();

		MvcTestResult refused = GlobalVariableRequests.make(mvc, owner.sessionJwt(), GlobalVariableRequests
			.secretBody(GlobalVariableRequests.aName(), "Key-1", "https://chat.example.com")
			.toString());

		LoginRequests.assertProblem(refused, HttpStatus.CONFLICT, TOO_MANY);
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(before);
	}

	@Test
	void makeIsRefusedWhenTheTenantAdminOwns500GlobalVariables() {
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		ownVariables(admin, LIMIT);

		LoginRequests.assertProblem(make(admin), HttpStatus.CONFLICT, TOO_MANY);
	}

	@Test
	void makeIsAcceptedWhenAnotherOwnerSharesItsGlobalVariablesAndHasTheLargestNumber() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser other = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ownVariables(owner, LIMIT);
		mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateMany(new Document("owner", owner.userId()), new Document("$set",
					new Document("acl", List.of(StoredGlobalVariables.userEntry(other, "admin")))));

		GlobalVariableRequests.keyOf(make(other));

		assertThat(variablesOf(other)).as("the global variables of the other owner").isEqualTo(1);
	}

	@Test
	void makeIsAcceptedAgainWhenTheOwnerDeletesAGlobalVariable() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String key = ownVariables(owner, LIMIT);
		LoginRequests.assertProblem(make(owner), HttpStatus.CONFLICT, TOO_MANY);

		assertThat(GlobalVariableRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete")
			.hasStatus(HttpStatus.NO_CONTENT);

		GlobalVariableRequests.keyOf(make(owner));
	}

	/** The limit must not stop the delete of an OpenCelium user, and the new owner can use each global variable. */
	@Test
	void newOwnerGetsMoreThan500AndCanUseThemButNotMakeWhenAnAdminDeletesAnotherOwner() {
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		LoggedInUser deleted = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ownVariables(owner, LIMIT);
		String key = GlobalVariableRequests.keyOf(make(deleted));

		assertThat(UserRequests.delete(mvc, admin.sessionJwt(), deleted.userId(), owner.userId()))
			.as("the delete of the OpenCelium user")
			.hasStatus(HttpStatus.NO_CONTENT);

		LoginRequests.assertProblem(make(owner), HttpStatus.CONFLICT, TOO_MANY);
		assertThat(GlobalVariableRequests.read(mvc, owner.sessionJwt(), key)).as("the read").hasStatusOk();
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, "\"1\"", "{ \"value\": 7 }"))
			.as("the change")
			.hasStatusOk();
		assertThat(GlobalVariableRequests.list(mvc, owner.sessionJwt())).as("the list").hasStatusOk()
			.bodyJson()
			.extractingPath("$.length()")
			.isEqualTo(LIMIT + 1);
	}

	/** The count of each make reads only the index, and not the documents with their large values. */
	@Test
	void countOfTheOwnerReadsNoDocumentWhenTheOwnerHasGlobalVariables() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ownVariables(owner, 20);
		Document owned = new Document("tenantId", "self-host-tenant").append("owner", owner.userId());

		// The same pipeline as the count of the database client.
		String read = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.aggregate(List.of(new Document("$match", owned),
					new Document("$group", new Document("_id", 1).append("n", new Document("$sum", 1)))))
			.explain(ExplainVerbosity.EXECUTION_STATS)
			.toJson();

		assertThat(read).as("the read of the count").contains("\"totalDocsExamined\": 0,")
			.containsPattern("\"totalKeysExamined\": 2[01],");
	}

	private MvcTestResult make(LoggedInUser sender) {
		return GlobalVariableRequests.make(mvc, sender.sessionJwt(),
				GlobalVariableRequests.body(GlobalVariableRequests.aName(), "5").toString());
	}

	/**
	 * Gives the OpenCelium user, who has none yet, this number of global variables.
	 *
	 * @return the key of 1 of them
	 */
	private String ownVariables(LoggedInUser owner, int number) {
		String key = GlobalVariableRequests.keyOf(make(owner));
		Document stored = mongo.getCollection(GlobalVariableRequests.COLLECTION).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored global variable").isNotNull();
		mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.insertMany(IntStream.range(1, number)
				.mapToObj(copy -> new Document(stored).append("_id", key + "-" + copy)
					.append("name", stored.getString("name") + "-" + copy)
					.append("nameKey", stored.getString("nameKey") + "-" + copy))
				.toList());
		return key;
	}

	private long variablesOf(LoggedInUser owner) {
		return mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.countDocuments(new Document("owner", owner.userId()));
	}

}
