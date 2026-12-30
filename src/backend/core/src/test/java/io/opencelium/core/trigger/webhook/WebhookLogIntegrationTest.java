package io.opencelium.core.trigger.webhook;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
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
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.data.mongodb.core.query.Update.update;

/// Without the print of a failed request: the body of a response has the access key. For the same reason, an assertion
/// about the access key compares inside and shows no value.
@MongoIntegrationTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ExtendWith(OutputCaptureExtension.class)
class WebhookLogIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String SPRING = "org.springframework";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookLogIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	TenantDocuments documents;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@BeforeEach
	void removeEachWebhook() {
		mongo.getCollection(WEBHOOKS).deleteMany(new Document());
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeWrites1LogLineWithTheKeysAndTheUsernameOfTheSenderWhenAnEditorSendsIt(WebhookWrite write,
			CapturedOutput output) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		share(owner, workflow, editor, "edit");
		String key = aWebhookOf(owner, workflow);
		int before = output.getAll().length();

		MvcTestResult response = write.send(mvc, editor.sessionJwt(), key);

		assertThat(response).hasStatus2xxSuccessful();
		assertThat(linesWith1Of(output, before, key)).as("the log lines with the webhook key")
			.singleElement()
			.asString()
			.contains(" INFO ", workflow, LoginRequests.usernameOf(mongo, editor));
	}

	@Test
	void changeWrites1LogLineWhenTheBodyHasNoField(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String key = aWebhookOf(owner, workflow);
		int before = output.getAll().length();

		MvcTestResult change = WebhookRequests.change(mvc, owner.sessionJwt(), key, "{}");

		assertThat(change).hasStatusOk();
		assertThat(linesWith1Of(output, before, key)).as("the log lines with the webhook key")
			.singleElement()
			.asString()
			.contains(" INFO ", workflow, LoginRequests.usernameOf(mongo, owner));
	}

	/// Core refuses such a username, but an IdP or a directory can also give one.
	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeKeepsTheLogLineAs1LineWhenTheUsernameHasALineFeed(WebhookWrite write, CapturedOutput output) {
		LoggedInUser owner = aMember();
		String key = aWebhookOf(owner, aWorkflowOf(owner, "Sync tickets"));
		mongo.updateFirst(query(where("id").is(owner.userId())), update("username", "eve\nforged by " + write),
				UserDocument.class);
		int before = output.getAll().length();

		MvcTestResult response = write.send(mvc, owner.sessionJwt(), key);

		assertThat(response).hasStatus2xxSuccessful();
		assertThat(linesWith1Of(output, before, key)).as("the log lines with the webhook key")
			.singleElement()
			.asString()
			.contains("eve", "forged by " + write);
	}

	@ParameterizedTest(name = "{0}, with view: {1}")
	@MethodSource("refusedWrites")
	void writeWritesNoLogLineWhenTheSenderHasNoEdit(WebhookWrite write, boolean withView, HttpStatus status,
			String code, CapturedOutput output) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		if (withView) {
			share(owner, workflow, sender, "view");
		}
		String key = aWebhookOf(owner, workflow);
		int before = output.getAll().length();

		MvcTestResult response = write.send(mvc, sender.sessionJwt(), key);

		LoginRequests.assertProblem(response, status, code);
		assertThat(linesWith1Of(output, before, key, workflow)).as("the log lines with a key").isEmpty();
	}

	static Stream<Arguments> refusedWrites() {
		return Stream.of(WebhookWrite.values())
			.flatMap(write -> Stream.of(arguments(write, true, HttpStatus.FORBIDDEN, "access-denied"),
					arguments(write, false, HttpStatus.NOT_FOUND, "webhook-not-found")));
	}

	@Test
	void changeWritesNoLogLineWhenAFieldIsIncorrect(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String key = aWebhookOf(owner, workflow);
		int before = output.getAll().length();

		MvcTestResult change = WebhookRequests.change(mvc, owner.sessionJwt(), key, "{\"name\": \"\"}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-webhook");
		assertThat(linesWith1Of(output, before, key, workflow)).as("the log lines with a key").isEmpty();
	}

	@Test
	void deleteOfAUserWrites1LogLineWithTheKeysInPlaceOfTheNamesWhenItSwitchesWebhooksOff(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String otherWorkflow = aWorkflowOf(owner, "Sync orders");
		String first = aWebhookOf(owner, workflow);
		String second = aWebhookOf(owner, otherWorkflow);
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		int before = output.getAll().length();

		MvcTestResult delete = UserRequests.delete(mvc, admin, owner.userId());

		assertThat(delete).as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(linesWith1Of(output, before, first, second)).as("the log lines with a webhook key")
			.singleElement()
			.asString()
			.contains(" INFO ", first, second, workflow, otherWorkflow)
			.doesNotContain(WebhookCalls.NAME, "Sync tickets", "Sync orders");
	}

	/// The next try finds only the webhooks that are still on, so no later log line names this one. The order of the
	/// writes is open, so the second one fails, and the test reads which webhook is off.
	@Test
	void deleteOfAUserWrites1LogLineForTheWebhookThatIsOffWhenTheNextSwitchOffFails(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String otherWorkflow = aWorkflowOf(owner, "Sync orders");
		String first = aWebhookOf(owner, workflow);
		String second = aWebhookOf(owner, otherWorkflow);
		Map<String, String> workflowOf = Map.of(first, workflow, second, otherWorkflow);
		var failure = new DataAccessResourceFailureException("The database gives no answer.");
		AtomicInteger writes = new AtomicInteger();
		Answer<Object> failsAtTheSecondWrite = write -> {
			if (writes.incrementAndGet() > 1) {
				throw failure;
			}
			return write.callRealMethod();
		};
		willAnswer(failsAtTheSecondWrite).given(documents).update(eq(WebhookDocument.class), any(), any());
		willAnswer(failsAtTheSecondWrite).given(documents).findAndModify(eq(WebhookDocument.class), any(), any());
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		int before = output.getAll().length();

		MvcTestResult delete = UserRequests.delete(mvc, admin, owner.userId());

		assertThat(delete).failure().rootCause().isSameAs(failure);
		List<Document> off = mongo.getCollection(WEBHOOKS)
			.find(new Document("enabled", false))
			.into(new ArrayList<>());
		assertThat(off).as("the webhooks that are off").hasSize(1);
		String written = off.getFirst().getString("_id");
		String failed = written.equals(first) ? second : first;
		assertThat(linesWith1Of(output, before, written, failed)).as("the log lines with a webhook key")
			.singleElement()
			.asString()
			.contains(" INFO ", written, workflowOf.get(written))
			.doesNotContain(failed);
	}

	/// Spring writes the text of the response body to the log at the levels DEBUG and TRACE.
	@Test
	void replaceWritesNoAccessKeyToTheLogWhenTheLoggersOfSpringAreAtTrace(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String key = aWebhookOf(owner, aWorkflowOf(owner, "Sync tickets"));
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
		int before = output.getAll().length();
		logging.setLogLevel(SPRING, LogLevel.TRACE);
		MvcTestResult replacement;
		try {
			replacement = WebhookRequests.replaceTheAccessKey(mvc, owner.sessionJwt(), key);
		}
		finally {
			// The log level belongs to the JVM, so it must not stay for the next test class.
			logging.setLogLevel(SPRING, null);
		}

		String accessKey = WebhookRequests.newAccessKeyOf(replacement);
		String written = output.getAll().substring(before);
		boolean hasTheBody = written.lines().anyMatch(line -> line.contains("Writing ["));
		assertThat(hasTheBody).as("a log line with the text of the response body").isTrue();
		assertThat(written.contains(accessKey)).as("the access key in the log").isFalse();
	}

	/// The make of the webhook writes a line with the same keys, so only the lines after `from` count.
	private static List<String> linesWith1Of(CapturedOutput output, int from, String... keys) {
		return output.getAll()
			.substring(from)
			.lines()
			.filter(line -> Stream.of(keys).anyMatch(line::contains))
			.toList();
	}

	private String aWebhookOf(LoggedInUser owner, String workflow) {
		return WebhookCalls.make(mvc, owner.sessionJwt(), workflow, "link-and-key").key();
	}

	private String aWorkflowOf(LoggedInUser owner, String name) {
		String workflow = WorkflowFixture.withoutARequest().put("name", name).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private void share(LoggedInUser owner, String workflow, LoggedInUser user, String level) {
		String entry = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, entry)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
