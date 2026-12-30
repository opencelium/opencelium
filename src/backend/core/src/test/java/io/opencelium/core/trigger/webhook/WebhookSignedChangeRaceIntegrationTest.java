package io.opencelium.core.trigger.webhook;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SignedBody;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static io.opencelium.core.testsupport.SignedWebhookRequests.GITHUB_SIGNATURE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;

/// 1 request runs in full between 2 steps of another one, so each test gives the same sequence each time. Without the
/// print of a failed request: the body of a response has a key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(StepBeforeTheBody.class)
class WebhookSignedChangeRaceIntegrationTest {

	private static final String NEW_NAME_AND_SIGNED = "{\"name\": \"Shop\", \"callForm\": \"signed\"}";

	private static final String NEW_NAME_AND_LINK_ONLY = "{\"name\": \"Shop\", \"callForm\": \"link-only\"}";

	private static final String TO_LINK_ONLY = "{\"callForm\": \"link-only\"}";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookSignedChangeRaceIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@MockitoSpyBean
	TenantDocuments documents;

	@MockitoSpyBean
	SecretProvider secrets;

	@MockitoSpyBean
	WorkflowsForTriggers workflows;

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	StepBeforeTheBody body;

	private StoredSignatureKeys stored;

	private LoggedInUser owner;

	private String workflow;

	@BeforeEach
	void removeEachWebhookAndMakeAWorkflow() {
		stored = StoredSignatureKeys.startEmpty(mongo, tenantRunner, secrets);
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		workflow = WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
	}

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	enum KeyWrite {

		NEW_SIGNATURE_KEY("signed", "POST", "/signature-key", "{}"),

		CHANGE_TO_SIGNED("link-only", "PATCH", "", "{\"callForm\": \"signed\"}");

		private final String callFormBefore;

		private final String method;

		private final String endOfThePath;

		private final String json;

		KeyWrite(String callFormBefore, String method, String endOfThePath, String json) {
			this.callFormBefore = callFormBefore;
			this.method = method;
			this.endOfThePath = endOfThePath;
			this.json = json;
		}

		MvcTestResult send(MockMvcTester mvc, String sessionJwt, String webhook) {
			return mvc.method(HttpMethod.valueOf(method)).uri(pathOf(webhook))
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
				.contentType(MediaType.APPLICATION_JSON).content(json).exchange();
		}

		HttpResponse<String> sendToTheWebServer(WebhookCalls server, String sessionJwt, String webhook) throws Exception {
			return server.send(method, pathOf(webhook), Map.of(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt,
					HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE), json);
		}

		private String pathOf(String webhook) {
			return WebhookRequests.PATH + "/" + webhook + endOfThePath;
		}

	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeGivesWebhookNotFoundAndLeavesNoSecretWhenTheWebhookIsDeletedAfterTheWriteOfTheNewSecret(KeyWrite write) {
		String webhook = aWebhookFor(write);
		AtomicReference<MvcTestResult> delete = new AtomicReference<>();
		AtomicBoolean otherRequest = OtherWrite.afterTheWriteOfTheSecret(secrets,
				() -> delete.set(WebhookRequests.delete(mvc, owner.sessionJwt(), webhook)));

		MvcTestResult response = write.send(mvc, owner.sessionJwt(), webhook);

		assertThat(otherRequest).as("the delete ran").isTrue();
		assertThat(responseIn(delete)).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, "webhook-not-found");
		assertThat(stored.webhooks()).as("the stored webhooks").isEmpty();
		assertThat(stored.secretIds()).as("the secrets of the tenant").isEmpty();
	}

	@ParameterizedTest(name = "{0}, {1}")
	@CsvSource({ "NEW_SIGNATURE_KEY, view, FORBIDDEN, access-denied",
			"NEW_SIGNATURE_KEY, none, NOT_FOUND, webhook-not-found", "CHANGE_TO_SIGNED, view, FORBIDDEN, access-denied",
			"CHANGE_TO_SIGNED, none, NOT_FOUND, webhook-not-found" })
	void writeChangesNothingAndLeavesNoNewSecretWhenTheSenderLosesEditAfterTheWriteOfTheNewSecret(KeyWrite write,
			String newLevel, HttpStatus status, String code) {
		LoggedInUser editor = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		share(editor, "edit");
		String webhook = aWebhookFor(write);
		List<Document> webhooksBefore = stored.webhooks();
		Set<String> secretsBefore = stored.secretIds();
		AtomicBoolean otherRequest = OtherWrite.afterTheWriteOfTheSecret(secrets, () -> share(editor, newLevel));

		MvcTestResult response = write.send(mvc, editor.sessionJwt(), webhook);

		assertThat(otherRequest).as("the change of the access ran").isTrue();
		LoginRequests.assertProblem(response, status, code);
		assertThat(stored.webhooks()).as("the stored webhooks").isEqualTo(webhooksBefore);
		assertThat(stored.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	/// The database can keep a write and still give an error. Without the secret, this webhook could accept no signed
	/// call. MockMvc gives the exception and not the status code, so the request goes to the web server.
	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeGivesAServerErrorAndKeepsTheSecretThatTheWebhookNamesWhenTheWriteOfTheWebhookEndsWithAnError(
			KeyWrite write) throws Exception {
		String webhook = aWebhookFor(write);
		Object secretBefore = stored.webhook(webhook).get("signatureKeyId");
		AtomicBoolean failed = new AtomicBoolean();
		Answer<Object> keepsAndFails = change -> {
			change.callRealMethod();
			failed.set(true);
			throw new DataAccessResourceFailureException("The database gives no answer.");
		};
		willAnswer(keepsAndFails).given(documents).findAndModify(eq(WebhookDocument.class), any(), any());
		willAnswer(keepsAndFails).given(documents).update(eq(WebhookDocument.class), any(), any());

		HttpResponse<String> response = write.sendToTheWebServer(calls(), owner.sessionJwt(), webhook);

		assertThat(failed).as("the write of the webhook ended with an error").isTrue();
		assertThat(response.statusCode()).as("the status code of the request").isBetween(500, 599);
		assertThat(stored.secretIdOf(webhook)).as("the secret that the webhook names").isNotEqualTo(secretBefore);
	}

	/// The other request can be the switch-off of a move to a new owner.
	@ParameterizedTest(name = "{0}, after the examination {1}")
	@CsvSource({ "NEW_SIGNATURE_KEY, 1", "NEW_SIGNATURE_KEY, 2", "CHANGE_TO_SIGNED, 1", "CHANGE_TO_SIGNED, 2" })
	void writeKeepsTheSwitchOffWhenAnotherRequestSwitchesTheWebhookOff(KeyWrite write, int examinations) {
		String webhook = aWebhookFor(write);
		AtomicReference<MvcTestResult> switchOff = afterExaminations(examinations,
				() -> WebhookRequests.change(mvc, owner.sessionJwt(), webhook, "{\"enabled\": false}"));

		MvcTestResult response = write.send(mvc, owner.sessionJwt(), webhook);

		assertThat(responseIn(switchOff)).as("the switch-off").hasStatusOk();
		String signatureKey = SignedWebhookRequests.newSignatureKeyOf(response);
		assertThat(read(webhook)).as("the read").containsEntry("enabled", false).containsEntry("callForm", "signed");
		stored.assertTheOnlySecretIs(webhook, signatureKey);
	}

	/// The change found no signature key, but it must not replace the one that the other request gave to its sender.
	@ParameterizedTest(name = "{0}, after the examination {1}")
	@CsvSource({ "CHANGE_TO_SIGNED, 1", "CHANGE_TO_SIGNED, 2", "NEW_SIGNATURE_KEY, 1", "NEW_SIGNATURE_KEY, 2" })
	void changeToSignedShowsNoKeyAndKeepsTheSignatureKeyWhenAnotherRequestMakesItBeforeItsWrite(KeyWrite otherWrite,
			int examinations) throws Exception {
		String webhook = aWebhookFor(KeyWrite.CHANGE_TO_SIGNED);
		AtomicReference<MvcTestResult> other = afterExaminations(examinations,
				() -> otherWrite.send(mvc, owner.sessionJwt(), webhook));

		MvcTestResult change = WebhookRequests.change(mvc, owner.sessionJwt(), webhook, NEW_NAME_AND_SIGNED);

		String signatureKey = SignedWebhookRequests.newSignatureKeyOf(responseIn(other));
		SignedWebhookRequests.assertHasNoFieldForAKey(change);
		assertThat(read(webhook)).as("the read").containsEntry("name", "Shop").containsEntry("callForm", "signed");
		stored.assertTheOnlySecretIs(webhook, signatureKey);
		WebhookCalls.assertStartedARun(mvc, calls().helloFromGithub(webhook, signatureOfHello(signatureKey)));
	}

	@ParameterizedTest(name = "the other request is a change: {0}, after the examination {1}")
	@CsvSource({ "true, 1", "true, 2", "false, 1", "false, 2" })
	void changeFromSignedShowsNoKeyAndKeepsTheAccessKeyWhenAnotherRequestMakesItBeforeItsWrite(boolean otherIsAChange,
			int examinations) throws Exception {
		String webhook = aSignedWebhook();
		AtomicReference<MvcTestResult> other = afterExaminations(examinations,
				() -> otherIsAChange ? WebhookRequests.change(mvc, owner.sessionJwt(), webhook, TO_LINK_ONLY)
						: WebhookRequests.replaceTheAccessKey(mvc, owner.sessionJwt(), webhook));

		MvcTestResult change = WebhookRequests.change(mvc, owner.sessionJwt(), webhook, NEW_NAME_AND_LINK_ONLY);

		String accessKey = WebhookRequests.newAccessKeyOf(responseIn(other));
		SignedWebhookRequests.assertHasNoFieldForAKey(change);
		assertThat(read(webhook)).as("the read").containsEntry("name", "Shop").containsEntry("callForm", "link-only");
		WebhookCalls.assertStartedARun(mvc, calls().withTheLink("GET", new Webhook(webhook, accessKey)));
		stored.assertTheOnlySecretIs(webhook, SignedBody.SIGNATURE_KEY);
	}

	/// The request replaces the secret of the other request, and not the one that it found first.
	@ParameterizedTest(name = "after the examination {0}")
	@ValueSource(ints = { 1, 2 })
	void replaceAppliesAndLeaves1SecretWhenAnotherRequestReplacesTheSignatureKeyBeforeItsWrite(int examinations)
			throws Exception {
		String webhook = aSignedWebhook();
		AtomicReference<MvcTestResult> other = afterExaminations(examinations,
				() -> SignedWebhookRequests.replaceTheSignatureKey(mvc, owner.sessionJwt(), webhook));

		MvcTestResult last = replaceWithTheOtherSignatureKey(webhook);

		String signatureKeyOfTheOther = SignedWebhookRequests.newSignatureKeyOf(responseIn(other));
		assertThat(last).as("the last request").hasStatusOk();
		stored.assertTheOnlySecretIs(webhook, SignedBody.ANOTHER_SIGNATURE_KEY);
		WebhookCalls.assertNotFound(calls().helloFromGithub(webhook, signatureOfHello(signatureKeyOfTheOther)));
		WebhookCalls.assertStartedARun(mvc,
				calls().helloFromGithub(webhook, SignedBody.HELLO_WITH_ANOTHER_SIGNATURE_KEY));
	}

	/// Core finds the webhook before each of the 2 moments, so the call has the old secret ID.
	enum Moment {

		BEFORE_THE_BODY, BEFORE_THE_READ_OF_THE_SIGNATURE_KEY

	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void callGives404AndStartsNoRunWhenANewSignatureKeyReplacesTheOneOfTheCall(Moment moment) throws Exception {
		String webhook = aSignedWebhook();
		WebhookCalls.assertStartedARun(mvc, calls().helloFromGithub(webhook, SignedBody.HELLO.signature()));
		long runsBefore = StoredRuns.count(mongo);
		AtomicReference<MvcTestResult> replacement = replaceDuringTheNextCall(webhook, moment);

		HttpResponse<String> call = calls().helloFromGithub(webhook, SignedBody.HELLO.signature());

		assertThat(responseIn(replacement)).as("the new signature key during the call").hasStatusOk();
		WebhookCalls.assertNotFound(call);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(runsBefore);
		assertThat(read(webhook)).as("the read").containsEntry("refused", WebhookRequests.noRefusedCall());
		stored.assertTheOnlySecretIs(webhook, SignedBody.ANOTHER_SIGNATURE_KEY);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void callStartsARunWhenTheSignatureKeyOfTheCallComesDuringTheCall(Moment moment) throws Exception {
		String webhook = aSignedWebhook();
		AtomicReference<MvcTestResult> replacement = replaceDuringTheNextCall(webhook, moment);

		HttpResponse<String> call = calls().helloFromGithub(webhook, SignedBody.HELLO_WITH_ANOTHER_SIGNATURE_KEY);

		assertThat(responseIn(replacement)).as("the new signature key during the call").hasStatusOk();
		WebhookCalls.assertStartedARun(mvc, call);
		stored.assertTheOnlySecretIs(webhook, SignedBody.ANOTHER_SIGNATURE_KEY);
	}

	@Test
	void callGives404AndCountsAWrongCallFormWhenTheCallFormChangesBeforeTheBodyOfTheCall() throws Exception {
		String webhook = aSignedWebhook();
		long runsBefore = StoredRuns.count(mongo);
		AtomicReference<MvcTestResult> change = new AtomicReference<>();
		body.set(() -> change.set(WebhookRequests.change(mvc, owner.sessionJwt(), webhook, TO_LINK_ONLY)));

		HttpResponse<String> call = calls().helloFromGithub(webhook, SignedBody.HELLO.signature());

		assertThat(responseIn(change)).as("the change before the body").hasStatusOk();
		WebhookCalls.assertNotFound(call);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(runsBefore);
		assertThat(read(webhook)).extractingByKey("refused", InstanceOfAssertFactories.MAP)
			.containsEntry("count", 1)
			.containsEntry("code", "wrong-call-form");
	}

	private AtomicReference<MvcTestResult> replaceDuringTheNextCall(String webhook, Moment moment) {
		AtomicReference<MvcTestResult> replacement = new AtomicReference<>();
		Runnable replace = () -> replacement.set(replaceWithTheOtherSignatureKey(webhook));
		switch (moment) {
			case BEFORE_THE_BODY -> body.set(replace);
			case BEFORE_THE_READ_OF_THE_SIGNATURE_KEY ->
				OtherWrite.beforeTheReadOfTheSecret(secrets, stored.secretIdOf(webhook), replace);
		}
		return replacement;
	}

	private MvcTestResult replaceWithTheOtherSignatureKey(String webhook) {
		return SignedWebhookRequests.replaceTheSignatureKey(mvc, owner.sessionJwt(), webhook,
				SignedBody.ANOTHER_SIGNATURE_KEY);
	}

	/// After examination 1, the request did not make its key yet, and after examination 2, the write comes next.
	private AtomicReference<MvcTestResult> afterExaminations(int examinations,
			Supplier<MvcTestResult> otherRequest) {
		AtomicReference<MvcTestResult> response = new AtomicReference<>();
		OtherWrite.afterExaminations(workflows, examinations, () -> response.set(otherRequest.get()), workflow);
		return response;
	}

	private static MvcTestResult responseIn(AtomicReference<MvcTestResult> otherRequest) {
		assertThat(otherRequest).as("the response of the other request, which ran").doesNotHaveNullValue();
		return otherRequest.get();
	}

	private static String signatureOfHello(String signatureKey) throws Exception {
		return SignedWebhookRequests.calculatedSignatureOf(signatureKey, SignedBody.HELLO.bytes());
	}

	private Map<String, @Nullable Object> read(String webhook) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, owner.sessionJwt(), webhook));
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private String aWebhookFor(KeyWrite write) {
		return WebhookRequests.keyOf(WebhookRequests.make(mvc, owner.sessionJwt(),
				SignedWebhookRequests.makeBodyWith(workflow,
						"\"callForm\": \"" + write.callFormBefore + "\", \"signature\": " + GITHUB_SIGNATURE)));
	}

	private String aSignedWebhook() {
		return SignedWebhookRequests
			.make(mvc, owner.sessionJwt(), workflow, GITHUB_SIGNATURE, SignedBody.SIGNATURE_KEY)
			.key();
	}

	private void share(LoggedInUser user, String level) {
		String entry = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, entry)).as("the share of the workflow")
			.hasStatusOk();
	}

}
