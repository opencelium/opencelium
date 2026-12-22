package io.opencelium.core.variables.edit;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StepBeforeTheBody;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A change of a global variable whose state changes while the body of the request arrives. A client can hold back its
 * body, so the write examines the access level and the revision number again: a sender who lost the access gets the
 * response of a request without it, a second change with the same revision number gets the status code 412, and core
 * keeps nothing of the late change.
 * <p>
 * A change that fails unexpectedly gets the status code 500 and the error {@code change-failed}. The response and the
 * log line do not show the value of the body.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
@ExtendWith(OutputCaptureExtension.class)
class GlobalVariableLateChangeTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String LATE_VALUE = "{ \"value\": \"late\" }";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableLateChangeTest.class, () -> dataDir);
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
	StepBeforeTheBody body;

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	@Test
	void changeGivesNotFoundAndKeepsNothingWhenTheSenderLosesTheAccessWhileTheBodyArrives() {
		LoggedInUser sender = logInAMember();
		String key = makeWithTheEntryOf(sender, "edit");
		Document before = storedVariable(key);
		body.set(() -> setInTheDocument(key, "acl", List.of()));

		MvcTestResult change = GlobalVariableRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, LATE_VALUE);

		assertThatTheStepRan();
		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "global-variable-not-found");
		assertTheLateChangeIsNotKept(key, before);
	}

	@Test
	void changeGivesAccessDeniedAndKeepsNothingWhenTheAccessLevelDropsToViewWhileTheBodyArrives() {
		LoggedInUser sender = logInAMember();
		String key = makeWithTheEntryOf(sender, "edit");
		Document before = storedVariable(key);
		body.set(() -> setInTheDocument(key, "acl", List.of(entry(sender, "view"))));

		MvcTestResult change = GlobalVariableRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, LATE_VALUE);

		assertThatTheStepRan();
		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertTheLateChangeIsNotKept(key, before);
	}

	@Test
	void changeGivesNotFoundWhenTheOwnerDeletesTheVariableWhileTheBodyArrives() {
		LoggedInUser owner = logInAMember();
		String key = make(owner);
		body.set(() -> assertThat(GlobalVariableRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete")
			.hasStatus(HttpStatus.NO_CONTENT));

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, LATE_VALUE);

		assertThatTheStepRan();
		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "global-variable-not-found");
		assertThat(findVariable(key)).as("the stored global variable").isNull();
	}

	/** The late change has the correct revision number at its first check. */
	@Test
	void changeGivesRevisionMismatchAndKeepsTheOtherChangeWhenTheVariableChangesWhileTheBodyArrives() {
		LoggedInUser owner = logInAMember();
		String key = make(owner);
		body.set(() -> assertThat(
				GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, "{ \"value\": \"Sales\" }"))
			.as("the other change")
			.hasStatusOk());

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, LATE_VALUE);

		assertThatTheStepRan();
		LoginRequests.assertProblem(change, HttpStatus.PRECONDITION_FAILED, "revision-mismatch");
		assertThat(storedVariable(key)).as("the stored global variable")
			.containsEntry("value", "Sales")
			.containsEntry("revision", 2L);
	}

	/** Only a person with access to the database can give a global variable such a name. */
	@Test
	void changeGivesChangeFailedAndShowsNoValueWhenTheStoredNameBreaksItsRule(CapturedOutput output) {
		LoggedInUser owner = logInAMember();
		String key = make(owner);
		setInTheDocument(key, "name", "1team");
		Document before = storedVariable(key);
		String marker = "Marker" + UUID.randomUUID();

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"{ \"value\": \"" + marker + "\" }");

		LoginRequests.assertProblem(change, HttpStatus.INTERNAL_SERVER_ERROR, "change-failed");
		assertThat(LoginRequests.bodyOf(change)).as("the error response").doesNotContain(marker);
		assertThat(output.getAll()).as("the log").contains("The change of a global variable failed")
			.doesNotContain(marker);
		assertThat(storedVariable(key)).as("the stored global variable").isEqualTo(before);
	}

	private void assertThatTheStepRan() {
		assertThat(body.isWaiting()).as("the step still waits for the body").isFalse();
	}

	/** The ACL entries are the ones of the step, and each other stored field is the one before the late change. */
	private void assertTheLateChangeIsNotKept(String key, Document before) {
		Document after = storedVariable(key);
		after.remove("acl");
		Document expected = new Document(before);
		expected.remove("acl");
		assertThat(after).as("the stored global variable without its ACL entries").isEqualTo(expected);
	}

	private LoggedInUser logInAMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Makes a global variable of a new owner, with 1 ACL entry for the OpenCelium user. */
	private String makeWithTheEntryOf(LoggedInUser user, String level) {
		String key = make(logInAMember());
		setInTheDocument(key, "acl", List.of(entry(user, level)));
		return key;
	}

	private String make(LoggedInUser owner) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(GlobalVariableRequests.aName(), "\"Support\"").toString()));
	}

	private static Document entry(LoggedInUser user, String level) {
		return new Document("kind", "user").append("userId", user.userId()).append("level", level);
	}

	/** Sets a field in the document of the global variable, for a state that no request of the tests gives. */
	private void setInTheDocument(String key, String field, Object value) {
		long changed = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document(field, value)))
			.getModifiedCount();
		assertThat(changed).as("the changed documents").isEqualTo(1);
	}

	private Document storedVariable(String key) {
		Document stored = findVariable(key);
		assertThat(stored).as("the stored global variable %s", key).isNotNull();
		return stored;
	}

	private Document findVariable(String key) {
		return mongo.getCollection(GlobalVariableRequests.COLLECTION).find(new Document("_id", key)).first();
	}

}
