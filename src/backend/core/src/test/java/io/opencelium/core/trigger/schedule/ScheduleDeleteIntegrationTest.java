package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleDeleteIntegrationTest {

	private static final String SCHEDULES = "schedules";

	private static final String SCHEDULE_NOT_FOUND = "schedule-not-found";

	private static final String UNKNOWN_KEY = "7c20e1";

	private static final int LIMIT_BYTES = 65_536;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleDeleteIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void removeEachSchedule() {
		mongo.getCollection(SCHEDULES).deleteMany(new Document());
	}

	@Test
	void deleteGivesNoContentAndOnlyThisScheduleIsGoneWhenAnEditorDeletesIt() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		String key = aScheduleOf(owner, workflow);
		String other = aScheduleOf(owner, workflow);

		MvcTestResult response = ScheduleRequests.delete(mvc, editor.sessionJwt(), key);

		assertThat(response).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
		assertKept(owner, other);
	}

	@Test
	void deleteGivesScheduleNotFoundWhenTheScheduleIsGoneAlready() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowOf(owner));
		assertThat(ScheduleRequests.delete(mvc, owner.sessionJwt(), key)).as("the first delete")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult response = ScheduleRequests.delete(mvc, owner.sessionJwt(), key);

		LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
	}

	@Test
	void deleteListGivesNoContentAndOnlyTheSchedulesOfTheListAreGoneWhenAnEditorDeletes2Of3() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		String otherWorkflow = aWorkflowOf(owner, "Sync orders");
		share(owner, workflow, editor, "edit");
		share(owner, otherWorkflow, editor, "edit");
		String first = aScheduleOf(owner, workflow);
		String second = aScheduleOf(owner, otherWorkflow);
		String notInTheList = aScheduleOf(owner, workflow);

		MvcTestResult response = deleteList(editor, ScheduleRequests.deleteBody(first, second));

		assertThat(response).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, first);
		assertGone(owner, second);
		assertKept(owner, notInTheList);
	}

	@Test
	void deleteListDeletesTheScheduleWhenTheBodyNamesItsKey2Times() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowOf(owner));

		MvcTestResult response = deleteList(owner, ScheduleRequests.deleteBody(key, key));

		assertThat(response).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
	}

	@Test
	void deleteListGivesScheduleNotFoundThatNamesTheKeyAndDeletesNothingWhen1KeyIsUnknown() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String first = aScheduleOf(owner, workflow);
		String second = aScheduleOf(owner, workflow);
		List<Document> before = scheduleDocuments();

		MvcTestResult response = deleteList(owner, ScheduleRequests.deleteBody(first, UNKNOWN_KEY, second));

		ScheduleRequests.assertNamesTheKeys(response, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND, UNKNOWN_KEY);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	/// The unknown field shows that the error of the keys comes before the error of a field.
	@ParameterizedTest(name = "more fields: {0}")
	@ValueSource(strings = { "", ", \"colour\": \"red\"" })
	void deleteListGivesScheduleNotFoundThatNamesOnlyTheKeysWithoutAccessWhenAnotherKeyHasOnlyView(String more) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String withView = aWorkflowOf(owner);
		share(owner, withView, sender, "view");
		String own = aScheduleOf(sender, aWorkflowOf(sender));
		String readable = aScheduleOf(owner, withView);
		String hidden = aScheduleOf(owner, aWorkflowOf(owner, "Sync orders"));
		List<Document> before = scheduleDocuments();
		String body = "{\"keys\": [\"" + String.join("\", \"", own, readable, hidden, UNKNOWN_KEY) + "\"]" + more + "}";

		MvcTestResult response = deleteList(sender, body);

		ScheduleRequests.assertNamesTheKeys(response, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND, hidden, UNKNOWN_KEY);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	/// The unknown field shows that the error of the access comes before the error of a field.
	@ParameterizedTest(name = "more fields: {0}")
	@ValueSource(strings = { "", ", \"colour\": \"red\"" })
	void deleteListGivesAccessDeniedThatNamesTheKeyAndDeletesNothingWhen1KeyHasOnlyView(String more) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String withView = aWorkflowOf(owner);
		share(owner, withView, sender, "view");
		String own = aScheduleOf(sender, aWorkflowOf(sender));
		String readable = aScheduleOf(owner, withView);
		List<Document> before = scheduleDocuments();
		String body = "{\"keys\": [\"" + own + "\", \"" + readable + "\"]" + more + "}";

		MvcTestResult response = deleteList(sender, body);

		ScheduleRequests.assertNamesTheKeys(response, HttpStatus.FORBIDDEN, "access-denied", readable);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	/// Each body has the place `%1$s` for the key of a schedule of the sender.
	@ParameterizedTest(name = "{1}: {2}")
	@MethodSource("bodiesWithAnIncorrectField")
	void deleteListGivesStatus400AndNamesTheFieldAndDeletesNothingWhenAFieldIsIncorrect(String body, String field,
			String problem) {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowOf(owner));
		List<Document> before = scheduleDocuments();

		MvcTestResult response = deleteList(owner, body.formatted(key));

		ScheduleRequests.assertNamesOnly(response, field, problem);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	static Stream<Arguments> bodiesWithAnIncorrectField() {
		String[] keys101 = Stream
			.concat(Stream.of("%1$s"), IntStream.rangeClosed(1, 100).mapToObj(number -> "key-" + number))
			.toArray(String[]::new);
		return Stream.of(arguments("{}", "keys", "missing-field"),
				arguments(ScheduleRequests.deleteBody(), "keys", "wrong-form"),
				arguments(ScheduleRequests.deleteBody(keys101), "keys", "wrong-form"),
				arguments("{\"keys\": [\"%1$s\"], \"enabled\": false}", "enabled", "unknown-field"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "[]", "{\"keys\": [\"7c20e1\"], \"keys\": [\"9b3e07\"]}" })
	void deleteListGivesInvalidScheduleBodyWhenTheBodyIsNotExactly1JsonObject(String body) {
		MvcTestResult response = deleteList(aMember(), body);

		LoginRequests.assertProblem(response, HttpStatus.BAD_REQUEST, "invalid-schedule-body");
	}

	@Test
	void deleteListGivesStatus413AndDeletesNothingWhenTheBodyIsLargerThan64Kb() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowOf(owner));
		String body = ScheduleRequests.deleteBody(key);

		MvcTestResult response = deleteList(owner, body + " ".repeat(LIMIT_BYTES + 1 - body.length()));

		LoginRequests.assertProblem(response, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertKept(owner, key);
	}

	private MvcTestResult deleteList(LoggedInUser sender, String body) {
		return ScheduleRequests.deleteList(mvc, sender.sessionJwt(), body);
	}

	private void assertGone(LoggedInUser owner, String key) {
		LoginRequests.assertProblem(ScheduleRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				SCHEDULE_NOT_FOUND);
		assertThat(mongo.getCollection(SCHEDULES).countDocuments(new Document("_id", key)))
			.as("the stored documents of the deleted schedule").isZero();
	}

	private void assertKept(LoggedInUser owner, String key) {
		assertThat(ScheduleRequests.read(mvc, owner.sessionJwt(), key)).as("the read of a kept schedule")
			.hasStatusOk();
	}

	private List<Document> scheduleDocuments() {
		return mongo.getCollection(SCHEDULES).find().sort(new Document("_id", 1)).into(new ArrayList<>());
	}

	private String aScheduleOf(LoggedInUser owner, String workflow) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, owner.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each night", "0 30 2 * * *", true)));
	}

	private String aWorkflowOf(LoggedInUser owner) {
		return aWorkflowOf(owner, "Sync tickets");
	}

	private String aWorkflowOf(LoggedInUser owner, String name) {
		String workflow = WorkflowFixture.withoutARequest().put("name", name).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private void share(LoggedInUser owner, String workflow, LoggedInUser user, String level) {
		String body = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
