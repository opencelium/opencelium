package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fake.FakeScriptEngine;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.WaitBudget;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The requests whose scripts get no check, so core keeps nothing.
 * <ul>
 * <li>A request can wait 5 seconds for a free thread of the script engine, for all its scripts together. After that, a
 * make, the 2 changes, the check endpoint, and the make, the use, the direct download and the upload of a workflow
 * template give the status code 503 with the code {@code scripts-busy}. A change without a new or changed script does
 * not wait.</li>
 * <li>Only 1 request of an OpenCelium user at a time uses the script engine, because core handles only 1 workflow request
 * of the user at a time. A second one gets the status code 503 with the code {@code workflows-busy} after 5 seconds. A
 * request of another OpenCelium user does not wait for it.</li>
 * <li>When the script engine fails, the same requests give the status code 500, and the response and the log hold no part
 * of the code.</li>
 * </ul>
 * In place of the script engine of the application, each test has one whose threads other requests hold, or one that
 * fails. Only the 2 tests of the wait really wait.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ScriptBusyIntegrationTest {

	private static final String SCRIPTS_BUSY = "scripts-busy";

	private static final String FIRST_ETAG = "\"1\"";

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	/** The time that a request needs for its other steps on a slow computer. */
	private static final Duration REQUEST_TOLERANCE = Duration.ofSeconds(2);

	private static final String SCRIPT = "{ \"type\": \"script\", \"code\": \"return 5;\" }";

	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	private static volatile ScriptEngine current;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScriptBusyIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	ScriptEngine scriptEngine;

	static ScriptEngine scriptEngine() {
		return (code, inputs, wait) -> current.check(code, inputs, wait);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** Each of the 2 scripts waits 3 seconds. With 5 seconds for each script, core would keep the workflow. */
	@Test
	void makeGivesStatus503After5SecondsAndKeepsNothingWhenItsScriptsWaitLongerTogether() {
		LoggedInUser owner = aMember();
		String workflow = workflow("script_1", SCRIPT, "script_2", SCRIPT);
		current = new BusyThreads(Duration.ofSeconds(3));
		long start = System.nanoTime();

		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow);

		Duration time = Duration.ofNanos(System.nanoTime() - start);
		LoginRequests.assertProblem(make, HttpStatus.SERVICE_UNAVAILABLE, SCRIPTS_BUSY);
		assertThat(time).as("the time of the make").isBetween(LONGEST_WAIT, LONGEST_WAIT.plus(REQUEST_TOLERANCE));
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isZero();
		current = FakeScriptEngine.thatGives(new ScriptCheck.Correct());
		WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	@Test
	void checkAndChangesGiveStatus503AndKeepNothingWhenNoThreadGetsFree() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow("getTickets_1", REQUEST)));
		Document before = StoredWorkflows.workflow(mongo, key);
		String withAScript = workflow("getTickets_1", REQUEST, "script_1", SCRIPT);
		current = FakeScriptEngine.thatGives(new ScriptCheck.NoFreeThread());

		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), withAScript);
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, withAScript);
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG, patchThatAdds(SCRIPT));

		LoginRequests.assertProblem(check, HttpStatus.SERVICE_UNAVAILABLE, SCRIPTS_BUSY);
		LoginRequests.assertProblem(change, HttpStatus.SERVICE_UNAVAILABLE, SCRIPTS_BUSY);
		LoginRequests.assertProblem(patch, HttpStatus.SERVICE_UNAVAILABLE, SCRIPTS_BUSY);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
		assertThat(WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"[ { \"op\": \"replace\", \"path\": \"/name\", \"value\": \"Count tickets\" } ]"))
			.as("a change without a new script")
			.hasStatusOk();
	}

	/** The workflow of the workflow template has the script already, but core examines each script again. */
	@Test
	void makeOfAWorkflowTemplateGivesStatus503AndKeepsNothingWhenNoThreadGetsFree() {
		LoggedInUser owner = aMember();
		current = FakeScriptEngine.thatGives(new ScriptCheck.Correct());
		String workflow = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow("script_1", SCRIPT)));
		String body = WorkflowTemplateRequests.body("Count tickets", workflow).toString();
		current = FakeScriptEngine.thatGives(new ScriptCheck.NoFreeThread());

		MvcTestResult make = WorkflowTemplateRequests.make(mvc, owner.sessionJwt(), body);

		LoginRequests.assertProblem(make, HttpStatus.SERVICE_UNAVAILABLE, SCRIPTS_BUSY);
		assertThat(WorkflowTemplateRequests.countOf(mongo, owner)).as("the workflow templates of the owner").isZero();
	}

	/** The workflow template has the script already, but the make of the new workflow examines it again. */
	@Test
	void useOfAWorkflowTemplateGivesStatus503AndKeepsNothingWhenNoThreadGetsFree() {
		LoggedInUser owner = aMember();
		current = FakeScriptEngine.thatGives(new ScriptCheck.Correct());
		String workflow = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow("script_1", SCRIPT)));
		String template = WorkflowTemplateRequests.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(),
				WorkflowTemplateRequests.body("Count tickets", workflow).toString()));
		String body = WorkflowTemplateRequests.useBody("Count tickets of Berlin", Map.of()).toString();
		current = FakeScriptEngine.thatGives(new ScriptCheck.NoFreeThread());

		MvcTestResult use = WorkflowTemplateRequests.use(mvc, owner.sessionJwt(), template, body);

		LoginRequests.assertProblem(use, HttpStatus.SERVICE_UNAVAILABLE, SCRIPTS_BUSY);
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isEqualTo(1);
	}

	/** The direct download follows the rules of the make, so core examines each script of the workflow again. */
	@Test
	void directDownloadOfATemplateFileGivesStatus503WhenNoThreadGetsFree() {
		LoggedInUser owner = aMember();
		current = FakeScriptEngine.thatGives(new ScriptCheck.Correct());
		String workflow = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow("script_1", SCRIPT)));
		String body = WorkflowTemplateRequests.body("Count tickets", workflow).toString();
		current = FakeScriptEngine.thatGives(new ScriptCheck.NoFreeThread());

		MvcTestResult download = WorkflowTemplateRequests.downloadDirectly(mvc, owner.sessionJwt(), body);

		LoginRequests.assertProblem(download, HttpStatus.SERVICE_UNAVAILABLE, SCRIPTS_BUSY);
	}

	@Test
	void uploadOfATemplateFileGivesStatus503AndKeepsNothingWhenNoThreadGetsFree() {
		LoggedInUser sender = aMember();
		String file = WorkflowTemplateRequests
			.file("Count tickets", Map.of(), WorkflowFixture.withNode("script_1", SCRIPT))
			.toString();
		current = FakeScriptEngine.thatGives(new ScriptCheck.NoFreeThread());

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file);

		LoginRequests.assertProblem(upload, HttpStatus.SERVICE_UNAVAILABLE, SCRIPTS_BUSY);
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isZero();
	}

	/** The check endpoint and the make use the same place, so the check of the first request stops the make of the second. */
	@Test
	void makeGivesStatus503OnlyToTheSameUserWhenItsOtherRequestStillChecksAScript() throws Exception {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = workflow("script_1", SCRIPT);
		String slowWorkflow = workflow("script_1", SCRIPT.replace("return 5;", SlowCode.CODE));
		SlowCode slow = new SlowCode(new CountDownLatch(1), new CountDownLatch(1));
		current = slow;
		FutureTask<MvcTestResult> first = new FutureTask<>(
				() -> WorkflowRequests.check(mvc, owner.sessionJwt(), slowWorkflow));
		Thread.ofVirtual().start(first);
		try {
			assertThat(slow.started().await(10, TimeUnit.SECONDS)).as("the check of the first request started").isTrue();

			MvcTestResult ofAnotherUser = WorkflowRequests.make(mvc, other.sessionJwt(), workflow);
			MvcTestResult second = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow);

			WorkflowRequests.keyOf(ofAnotherUser);
			LoginRequests.assertProblem(second, HttpStatus.SERVICE_UNAVAILABLE, "workflows-busy");
			assertThat(workflowsOf(owner)).as("the workflows of the owner").isZero();
		}
		finally {
			slow.end().countDown();
		}
		assertThat(first.get(10, TimeUnit.SECONDS)).as("the first request").hasStatusOk();
		WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	/** The script engine fails as its contract says: the text of the exception has only the class of the failure. */
	@Test
	void makeCheckAndChangesGiveStatus500WithoutTheCodeAndKeepNothingWhenTheScriptEngineFails(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		String script = SCRIPT.replace("return 5;", "return '" + marker + "';");
		String withAScript = workflow("getTickets_1", REQUEST, "script_1", script);
		current = (_, _, _) -> {
			throw new IllegalStateException(
					"The check of a script failed with an exception of the class java.lang.ArithmeticException.");
		};

		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), withAScript);

		assertFailedWithoutTheText(make, "make-failed", marker);
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isZero();
		String key = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow("getTickets_1", REQUEST)));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), withAScript);
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, withAScript);
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG, patchThatAdds(script));

		assertFailedWithoutTheText(check, "check-failed", marker);
		assertFailedWithoutTheText(change, "change-failed", marker);
		assertFailedWithoutTheText(patch, "change-failed", marker);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
		assertThat(output.getAll()).as("the log").contains("java.lang.IllegalStateException").doesNotContain(marker);
	}

	private static void assertFailedWithoutTheText(MvcTestResult result, String code, String text) {
		LoginRequests.assertProblem(result, HttpStatus.INTERNAL_SERVER_ERROR, code);
		assertThat(result).bodyText().as("the response with the code %s", code).doesNotContain(text);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private long workflowsOf(LoggedInUser owner) {
		return mongo.getCollection(StoredWorkflows.COLLECTION).countDocuments(new Document("owner", owner.userId()));
	}

	/** @return the JSON Patch that adds the script node with the alias {@code script_1} at the end of the workflow */
	private static String patchThatAdds(String script) {
		return """
				[ { "op": "add", "path": "/draft/nodes/script_1", "value": SCRIPT },
				  { "op": "add", "path": "/draft/order/-", "value": { "alias": "script_1" } } ]
				""".replace("SCRIPT", script);
	}

	/** @param aliasesAndNodes each alias with the JSON text of its node after it, in the order of the workflow */
	private static String workflow(String... aliasesAndNodes) {
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int i = 0; i < aliasesAndNodes.length; i += 2) {
			nodes.put(aliasesAndNodes[i], aliasesAndNodes[i + 1]);
		}
		return WorkflowFixture.withNodes(nodes).toString();
	}

	/**
	 * A script engine with a free thread for each check. Each code is correct, and the check of {@link #CODE} does not end
	 * before the test permits it.
	 *
	 * @param started counted down when the check of that code starts
	 * @param end     the check of that code ends when the test counts it down
	 */
	private record SlowCode(CountDownLatch started, CountDownLatch end) implements ScriptEngine {

		static final String CODE = "return 'slow';";

		@Override
		public ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait) {
			if (CODE.equals(code)) {
				started.countDown();
				try {
					assertThat(end.await(30, TimeUnit.SECONDS)).as("the test ended the check").isTrue();
				}
				catch (InterruptedException interrupted) {
					throw new IllegalStateException("The slow check was interrupted.", interrupted);
				}
			}
			return new ScriptCheck.Correct();
		}

	}

	/**
	 * A script engine that keeps each check waiting, because other requests hold its threads. Each code is correct.
	 *
	 * @param busy the time until a thread is free, at each check again
	 */
	private record BusyThreads(Duration busy) implements ScriptEngine {

		private static final CountDownLatch NEVER = new CountDownLatch(1);

		@Override
		public ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait) {
			boolean freeInTime = busy.compareTo(wait.remaining()) <= 0;
			Duration waited = freeInTime ? busy : wait.remaining();
			waitFor(waited);
			wait.take(waited);
			return freeInTime ? new ScriptCheck.Correct() : new ScriptCheck.NoFreeThread();
		}

		/** The caller waits the full time, because nothing counts the latch down. */
		private void waitFor(Duration time) {
			try {
				NEVER.await(time.toNanos(), TimeUnit.NANOSECONDS);
			}
			catch (InterruptedException interrupted) {
				throw new IllegalStateException("The wait for a free thread was interrupted.", interrupted);
			}
		}

	}

}
