package io.opencelium.core.variables.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.InvokerRequests.ListedAccess;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.UserRequests;

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The delete of an OpenCelium user with {@code DELETE /api/users/{id}} gives each global variable of that OpenCelium
 * user to the new owner: the OpenCelium user of the query parameter {@code newOwner}, or the sender without it. The new
 * owner reads the global variable with the status code 200. The key, the name, the value, the description, the revision
 * number and the other ACL entries stay the same. Core removes the ACL entry for the new owner, because the owner has
 * {@code admin} without it. A global variable keeps its name, because the names are unique in the tenant.
 * <p>
 * A moved secret global variable keeps its secret and its addresses. The new owner has no other rules than the owner
 * before: only a new address needs the value again.
 * <p>
 * After the delete, no global variable of the tenant has an ACL entry for the deleted OpenCelium user, also one of
 * another owner. Its other ACL entries and its revision number stay. A global variable of another tenant does not
 * change. No log line holds a value.
 * <p>
 * The tests set the ACL entries in the documents and read them there, so that they need only the move.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class GlobalVariableMoveTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableMoveTest.class, () -> dataDir);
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

	private StoredGlobalVariables storage;

	/** Each test starts without a global variable: an ACL entry for everyone shows in the list of each test. */
	@BeforeEach
	void removeEachVariable() {
		mongo.getCollection(GlobalVariableRequests.COLLECTION).deleteMany(new Document());
		storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
	}

	/**
	 * The first global variable has the revision number 2 before the move, so that a reset to 1 does not pass. The new
	 * owner has a global variable of its own, which does not change.
	 */
	@Test
	void deleteGivesEachVariableWithItsFieldsAndItsRevisionNumberToTheNewOwnerWhenAnAdminDeletesTheOwner(
			CapturedOutput output) {
		LoggedInUser admin = logInAnAdmin();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		String marker = marker();
		String changed = make(ben, "{ \"text\": \"" + marker + "\", \"a.b\": [ 1.50, null ] }");
		assertThat(GlobalVariableRequests.change(mvc, ben.sessionJwt(), changed, FIRST_ETAG,
				"{ \"description\": \"The team of a new ticket.\" }"))
			.as("the change before the delete")
			.hasStatusOk();
		String unchanged = make(ben, "null");
		String own = make(carl, "5");
		Document ownBefore = storage.variable(own);
		ObjectNode changedBefore = readBy(ben, changed, SECOND_ETAG);
		ObjectNode unchangedBefore = readBy(ben, unchanged, FIRST_ETAG);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		String username = usernameOf(carl);
		assertThat(readBy(carl, changed, SECOND_ETAG)).as("the read of the first moved global variable")
			.isEqualTo(changedBefore.put("owner", username));
		assertThat(readBy(carl, unchanged, FIRST_ETAG)).as("the read of the second moved global variable")
			.isEqualTo(unchangedBefore.put("owner", username));
		ListedAccess ofTheOwner = new ListedAccess(username, "admin");
		assertThat(listedBy(carl)).as("the list of the new owner")
			.isEqualTo(Map.of(changed, ofTheOwner, unchanged, ofTheOwner, own, ofTheOwner));
		assertThat(storage.variable(own)).as("the global variable that the new owner had before").isEqualTo(ownBefore);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/** The list without {@code all=true} gives a tenant admin only its own global variables. */
	@Test
	void deleteGivesTheVariableToTheSenderWhenAnAdminDeletesTheOwnerWithoutANewOwner() {
		LoggedInUser admin = logInAnAdmin();
		LoggedInUser ben = logInAMember();
		String key = make(ben, "\"Support\"");

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId()));

		assertThat(listedBy(admin)).as("the list of the sender")
			.isEqualTo(Map.of(key, new ListedAccess(usernameOf(admin), "admin")));
	}

	@Test
	void deleteRemovesTheEntryOfTheNewOwnerAndKeepsTheOtherEntriesOfTheMovedVariableWhenTheNewOwnerHasAnEntry() {
		LoggedInUser admin = logInAnAdmin();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		LoggedInUser dora = logInAMember();
		String key = make(ben, "\"Support\"");
		storage.setEntries(key, userEntry(dora, "execute"), userEntry(carl, "edit"), everyoneEntry("view"));

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(storage.entriesOf(key)).as("the stored ACL entries of the moved global variable")
			.containsExactly(userEntry(dora, "execute"), everyoneEntry("view"));
		JsonNode ofTheNewOwner = readBy(carl, key, FIRST_ETAG);
		assertThat(ofTheNewOwner.get("access").stringValue()).as("the access level of the new owner").isEqualTo("admin");
		JsonNode ofDora = readBy(dora, key, FIRST_ETAG);
		assertThat(ofDora.get("access").stringValue()).as("the access level of the other entry").isEqualTo("execute");
		assertThat(ofDora.get("owner").stringValue()).as("the owner in the read of another user")
			.isEqualTo(usernameOf(carl));
	}

	@Test
	void deleteKeepsTheSecretAndItsAddressesWhenASecretVariableMoves(CapturedOutput output) {
		LoggedInUser admin = logInAnAdmin();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		String value = marker();
		String key = makeASecret(ben, value);
		String secretId = storage.secretIdOf(key);
		Set<String> secretsBefore = storage.secretIds();
		ObjectNode before = readBy(ben, key, FIRST_ETAG);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		ObjectNode after = readBy(carl, key, FIRST_ETAG);
		assertThat(after).as("the read of the new owner").isEqualTo(before.put("owner", usernameOf(carl)));
		assertThat(after.get("value").stringValue()).as("the value in the read of the new owner").isEqualTo("****");
		assertThat(after.get("addresses")).as("the addresses in the read of the new owner")
			.isEqualTo(GlobalVariableRequests.json("[ \"https://chat.example.com:443\" ]"));
		assertThat(storage.secretIdOf(key)).as("the secret of the moved global variable").isEqualTo(secretId);
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
		assertThat(storage.plaintextOf(secretId)).as("the value in the secret storage").isEqualTo(value);
		assertThat(output.getAll()).as("the log").doesNotContain(value);
	}

	/** The new owner does not know the value, so the rule of a new address keeps the secret at its addresses. */
	@Test
	void changeNeedsTheValueOnlyForANewAddressWhenTheNewOwnerChangesAMovedSecretVariable() {
		LoggedInUser admin = logInAnAdmin();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		String key = makeASecret(ben, marker());
		String secretId = storage.secretIdOf(key);
		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		MvcTestResult ofTheDescription = GlobalVariableRequests.change(mvc, carl.sessionJwt(), key, FIRST_ETAG,
				"{ \"description\": \"The token of the chat.\" }");
		MvcTestResult ofTheAddress = GlobalVariableRequests.change(mvc, carl.sessionJwt(), key, SECOND_ETAG,
				"{ \"addresses\": [ \"https://files.example.com\" ] }");

		assertThat(ofTheDescription).as("the change of the description without the value").hasStatusOk();
		LoginRequests.assertProblem(ofTheAddress, HttpStatus.BAD_REQUEST, "invalid-global-variable");
		assertThat(JsonPath.<List<Map<String, Object>>>read(LoginRequests.bodyOf(ofTheAddress), "$.errors"))
			.as("the errors of the change of the address")
			.containsExactly(Map.of("field", "value", "problem", "missing-field"));
		assertThat(storage.secretIdOf(key)).as("the secret after the 2 changes").isEqualTo(secretId);
	}

	/** Each global variable keeps each other field, also its revision number, and it keeps its owner. */
	@Test
	void deleteRemovesOnlyTheEntriesOfTheUserWhenVariablesOfOtherOwnersHaveEntriesForTheUser() {
		LoggedInUser admin = logInAnAdmin();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		LoggedInUser dora = logInAMember();
		String ofCarl = make(carl, "\"Support\"");
		String ofDora = make(dora, "5");
		storage.setEntries(ofCarl, userEntry(dora, "execute"), userEntry(ben, "edit"), everyoneEntry("view"));
		storage.setEntries(ofDora, userEntry(ben, "admin"));
		Document ofCarlBefore = storage.variable(ofCarl);
		Document ofDoraBefore = storage.variable(ofDora);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId()));

		assertThat(storage.variable(ofCarl)).as("the global variable with 3 ACL entries")
			.isEqualTo(new Document(ofCarlBefore).append("acl",
					List.of(userEntry(dora, "execute"), everyoneEntry("view"))));
		assertThat(storage.variable(ofDora)).as("the global variable with only the ACL entry of the deleted user")
			.isEqualTo(new Document(ofDoraBefore).append("acl", List.of()));
	}

	/** The test moves 2 global variables to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void deleteChangesNoVariableOfAnotherTenantWhenItMovesTheVariableOfTheCurrentTenant() {
		LoggedInUser admin = logInAnAdmin();
		LoggedInUser ben = logInAMember();
		LoggedInUser carl = logInAMember();
		String moved = make(ben, "\"Support\"");
		String ownedElsewhere = make(ben, "5");
		String sharedElsewhere = make(carl, "7");
		storage.setEntries(sharedElsewhere, userEntry(ben, "edit"));
		storage.setField(ownedElsewhere, "tenantId", "another-tenant");
		storage.setField(sharedElsewhere, "tenantId", "another-tenant");
		Document ownedBefore = storage.variable(ownedElsewhere);
		Document sharedBefore = storage.variable(sharedElsewhere);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(storage.variable(moved)).as("the global variable of the current tenant")
			.containsEntry("owner", carl.userId());
		assertThat(storage.variable(ownedElsewhere)).as("the global variable of the user in the other tenant")
			.isEqualTo(ownedBefore);
		assertThat(storage.variable(sharedElsewhere)).as("the global variable with an ACL entry in the other tenant")
			.isEqualTo(sharedBefore);
	}

	private static void assertDeleted(MvcTestResult delete) {
		assertThat(delete).as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);
	}

	/** The read form of the global variable for the OpenCelium user; the read must succeed with the header ETag. */
	private ObjectNode readBy(LoggedInUser reader, String key, String etag) {
		MvcTestResult read = GlobalVariableRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read of the global variable").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly(etag);
		return (ObjectNode) GlobalVariableRequests.json(LoginRequests.bodyOf(read));
	}

	/** The owner and the access level of each global variable in the list of the OpenCelium user, by its key. */
	private Map<String, ListedAccess> listedBy(LoggedInUser reader) {
		return InvokerRequests.listedAccessOf(GlobalVariableRequests.list(mvc, reader.sessionJwt()));
	}

	/** Makes a global variable with the JSON value and without an ACL entry, and gives its key. */
	private String make(LoggedInUser owner, String valueJson) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(GlobalVariableRequests.aName(), valueJson).toString()));
	}

	/** Makes a secret global variable with the value and the address {@code https://chat.example.com}. */
	private String makeASecret(LoggedInUser owner, String value) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests
					.secretBody(GlobalVariableRequests.aName(), value, "https://chat.example.com")
					.toString()));
	}

	private LoggedInUser logInAMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Stores a new OpenCelium user with the role {@code ADMIN}, the tenant admin, and logs it in. */
	private LoggedInUser logInAnAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private String usernameOf(LoggedInUser user) {
		return LoginRequests.usernameOf(mongo, user);
	}

	/** A text that occurs in no other place; letters and digits only. */
	private static String marker() {
		return "Marker" + UUID.randomUUID().toString().replace("-", "");
	}

}
