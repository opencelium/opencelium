package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.data.mongodb.core.query.Update.update;

@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ScheduleLogIntegrationTest {

	private static final String SCHEDULES = "schedules";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleLogIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	WorkflowsForTriggers workflows;

	@MockitoSpyBean
	ScheduleRepository schedules;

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

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeWrites1LogLineWithTheKeysAndTheUsernameOfTheSenderWhenAnEditorSendsIt(ScheduleWrite write,
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		String key = aScheduleOf(owner, workflow);
		int before = output.getAll().length();

		MvcTestResult response = write.send(mvc, editor.sessionJwt(), key);

		assertThat(response).hasStatus2xxSuccessful();
		assertThat(linesWith1Of(output, before, key)).as("the log lines with the schedule key")
			.singleElement()
			.asString()
			.contains(" INFO ", workflow, LoginRequests.usernameOf(mongo, editor));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(names = { "SWITCH_LIST", "DELETE_LIST" })
	void writeWrites1LogLineWithEachKeyWhenTheListHas2SchedulesOf2Workflows(ScheduleWrite write,
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String otherWorkflow = aWorkflowOf(owner, "Sync orders");
		String first = aScheduleOf(owner, workflow);
		String second = aScheduleOf(owner, otherWorkflow);
		int before = output.getAll().length();

		MvcTestResult response = write.send(mvc, owner.sessionJwt(), first, second);

		assertThat(response).hasStatus2xxSuccessful();
		assertThat(linesWith1Of(output, before, first, second)).as("the log lines with a schedule key")
			.singleElement()
			.asString()
			.contains(" INFO ", first, second, workflow, otherWorkflow, LoginRequests.usernameOf(mongo, owner));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(names = { "SWITCH_LIST", "DELETE_LIST" })
	void writeNamesOnlyTheWrittenScheduleInTheLogLineWhenAnotherWriteDeletes1OfTheList(ScheduleWrite write,
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String gone = aScheduleOf(owner, workflow);
		String written = aScheduleOf(owner, workflow);
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, 2, () -> deleteDirectly(gone), workflow);
		int before = output.getAll().length();

		MvcTestResult response = write.send(mvc, owner.sessionJwt(), gone, written);

		assertThat(response).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(linesWith1Of(output, before, gone, written)).as("the log lines with a schedule key")
			.singleElement()
			.asString()
			.contains(" INFO ", written)
			.doesNotContain(gone);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(names = { "SWITCH_LIST", "DELETE_LIST" })
	void writeGivesScheduleNotFoundWithoutALogLineWhenAnotherWriteDeletesEachScheduleOfTheList(ScheduleWrite write,
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String first = aScheduleOf(owner, workflow);
		String second = aScheduleOf(owner, workflow);
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, 2, () -> deleteDirectly(first, second),
				workflow);
		int before = output.getAll().length();

		MvcTestResult response = write.send(mvc, owner.sessionJwt(), first, second);

		assertThat(otherWrite).as("the other write ran").isTrue();
		ScheduleRequests.assertNamesTheKeys(response, HttpStatus.NOT_FOUND, "schedule-not-found", first, second);
		assertThat(linesWith1Of(output, before, first, second)).as("the log lines with a schedule key").isEmpty();
	}

	/// For the switch, the condition of the second write never matches, so core stops after its last try.
	@ParameterizedTest(name = "{0}")
	@MethodSource("failuresOfAList")
	void writeWrites1LogLineForTheWrittenScheduleWhenTheNextWriteOfTheListFails(ScheduleWrite write,
			Class<? extends Exception> failure, CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String written = aScheduleOf(owner, workflow);
		String failed = aScheduleOf(owner, workflow);
		willReturn(false).given(schedules).update(argThat(read -> read.key().equals(failed)), any());
		willThrow(new DataAccessResourceFailureException("The database gives no answer.")).given(schedules).delete(failed);
		int before = output.getAll().length();

		MvcTestResult response = write.send(mvc, owner.sessionJwt(), written, failed);

		assertThat(response).failure().rootCause().isExactlyInstanceOf(failure);
		assertThat(linesWith1Of(output, before, written)).as("the log lines with the written schedule")
			.singleElement()
			.asString()
			.contains(" INFO ", workflow, LoginRequests.usernameOf(mongo, owner))
			.doesNotContain(failed);
	}

	static Stream<Arguments> failuresOfAList() {
		return Stream.of(arguments(ScheduleWrite.SWITCH_LIST, IllegalStateException.class),
				arguments(ScheduleWrite.DELETE_LIST, DataAccessResourceFailureException.class));
	}

	/// The order of the writes is open, so the second one fails, and the test reads which schedule it was for.
	@Test
	void deleteOfAUserWrites1LogLineForTheScheduleThatIsOffWhenTheNextSwitchOffFails(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String otherWorkflow = aWorkflowOf(owner, "Sync orders");
		Map<String, String> workflowOf = Map.of(aScheduleOf(owner, workflow), workflow,
				aScheduleOf(owner, otherWorkflow), otherWorkflow);
		var failure = new DataAccessResourceFailureException("The database gives no answer.");
		List<String> keys = new ArrayList<>();
		willAnswer(switchOff -> {
			keys.add(switchOff.getArgument(0));
			if (keys.size() > 1) {
				throw failure;
			}
			return switchOff.callRealMethod();
		}).given(schedules).switchOff(any());
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		int before = output.getAll().length();

		MvcTestResult delete = UserRequests.delete(mvc, admin, owner.userId());

		assertThat(delete).failure().rootCause().isSameAs(failure);
		assertThat(keys).as("the schedules of the 2 writes").containsExactlyInAnyOrderElementsOf(workflowOf.keySet());
		String written = keys.getFirst();
		String failed = keys.getLast();
		assertThat(linesWith1Of(output, before, written, failed)).as("the log lines with a schedule key")
			.singleElement()
			.asString()
			.contains(" INFO ", written, workflowOf.get(written))
			.doesNotContain(failed);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{}", "{\"name\": null, \"cron\": null, \"enabled\": null}" })
	void changeWrites1LogLineWhenTheBodyHasNoValue(String body, CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String key = aScheduleOf(owner, workflow);
		int before = output.getAll().length();

		MvcTestResult change = ScheduleRequests.change(mvc, owner.sessionJwt(), key, body);

		assertThat(change).hasStatusOk();
		assertThat(linesWith1Of(output, before, key)).as("the log lines with the schedule key")
			.singleElement()
			.asString()
			.contains(" INFO ", workflow, LoginRequests.usernameOf(mongo, owner));
	}

	/// Core refuses such a username, but an IdP or a directory can also give one.
	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeKeepsTheLogLineAs1LineWhenTheUsernameHasALineFeed(ScheduleWrite write, CapturedOutput output) {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowOf(owner));
		mongo.updateFirst(query(where("id").is(owner.userId())), update("username", "eve\nforged by " + write),
				UserDocument.class);
		int before = output.getAll().length();

		MvcTestResult response = write.send(mvc, owner.sessionJwt(), key);

		assertThat(response).hasStatus2xxSuccessful();
		assertThat(linesWith1Of(output, before, key)).as("the log lines with the schedule key")
			.singleElement()
			.asString()
			.contains("eve", "forged by " + write);
	}

	@ParameterizedTest(name = "{0}, with view: {1}")
	@MethodSource("refusedWrites")
	void writeWritesNoLogLineWhenTheSenderHasNoEdit(ScheduleWrite write, boolean withView, HttpStatus status,
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String workflow = aWorkflowOf(owner);
		if (withView) {
			share(owner, workflow, sender, "view");
		}
		String key = aScheduleOf(owner, workflow);
		int before = output.getAll().length();

		MvcTestResult response = write.send(mvc, sender.sessionJwt(), key);

		assertThat(response).hasStatus(status);
		assertThat(linesWith1Of(output, before, key, workflow)).as("the log lines with a key").isEmpty();
	}

	static Stream<Arguments> refusedWrites() {
		return Stream.of(ScheduleWrite.values())
			.flatMap(write -> Stream.of(arguments(write, true, HttpStatus.FORBIDDEN),
					arguments(write, false, HttpStatus.NOT_FOUND)));
	}

	@Test
	void changeWritesNoLogLineWhenTheCronRuleIsIncorrect(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String key = aScheduleOf(owner, workflow);
		int before = output.getAll().length();

		MvcTestResult change = ScheduleRequests.change(mvc, owner.sessionJwt(), key, "{\"cron\": \"0 30 2 * *\"}");

		assertThat(change).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(linesWith1Of(output, before, key, workflow)).as("the log lines with a key").isEmpty();
	}

	/// The make of the schedule writes a line with the same keys, so only the lines after `from` count.
	private static List<String> linesWith1Of(CapturedOutput output, int from, String... keys) {
		return output.getAll()
			.substring(from)
			.lines()
			.filter(line -> Stream.of(keys).anyMatch(line::contains))
			.toList();
	}

	private void deleteDirectly(String... keys) {
		assertThat(mongo.getCollection(SCHEDULES)
			.deleteMany(new Document("_id", new Document("$in", List.of(keys))))
			.getDeletedCount()).as("the schedules that the other write deleted").isEqualTo(keys.length);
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
