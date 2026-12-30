package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WithoutBackgroundWork;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@WithoutBackgroundWork
@AutoConfigureMockMvc
class SchedulePreviewIntegrationTest {

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final String EACH_NIGHT = "0 30 2 * * *";

	private static final String INCORRECT_RULE = "0 30 2 * *";

	private static final String NOT_FOUND = "workflow-not-found";

	private static final int LIMIT_BYTES = 65_536;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SchedulePreviewIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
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
	void resetTheClockAndTheTimeZoneOfTheTenant() {
		CLOCK.set(START);
		mongo.getCollection("tenant_settings").deleteMany(new Document());
	}

	@Test
	void previewGivesTheNext5TimesInTheTimeZoneOfTheWorkflowWhenTheRuleIsDaily() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);

		MvcTestResult preview = preview(owner, workflow, EACH_NIGHT);

		assertThat(ScheduleRequests.timeZoneOf(preview)).isEqualTo("Europe/Berlin");
		assertThat(preview).bodyJson()
			.extractingPath("$.nextTimes")
			.asArray()
			.containsExactly("2030-01-03T01:30:00Z", "2030-01-04T01:30:00Z", "2030-01-05T01:30:00Z",
					"2030-01-06T01:30:00Z", "2030-01-07T01:30:00Z");
	}

	@Test
	void previewUsesTheTimeZoneOfTheTenantWhenTheWorkflowHasNoChoice() {
		SettingsRequests.set(mvc, "workflows.time-zone", "\"Asia/Tashkent\"");
		LoggedInUser owner = aMember();
		String workflow = make(owner, "{}");

		MvcTestResult preview = preview(owner, workflow, EACH_NIGHT);

		assertThat(ScheduleRequests.timeZoneOf(preview)).isEqualTo("Asia/Tashkent");
		assertThat(ScheduleRequests.timesOf(preview)).hasSize(5).startsWith(Instant.parse("2030-01-02T21:30:00Z"));
	}

	@Test
	void previewKeepsNothingWhenTheRuleIsCorrect() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		Map<String, Long> before = documentsOfEachCollection();

		MvcTestResult preview = preview(owner, workflow, EACH_NIGHT);

		assertThat(ScheduleRequests.timesOf(preview)).hasSize(5);
		assertThat(documentsOfEachCollection()).as("the documents of each collection").isEqualTo(before);
	}

	@Test
	void previewGivesFewerTimesWhenTheNext10YearsHaveOnly2() {
		LoggedInUser owner = aMember();

		MvcTestResult preview = preview(owner, aWorkflowInBerlinOf(owner), "0 0 8 29 2 *");

		assertThat(ScheduleRequests.timesOf(preview)).containsExactly(Instant.parse("2032-02-29T07:00:00Z"),
				Instant.parse("2036-02-29T07:00:00Z"));
	}

	/// The clock of Berlin jumps over 02:30 on March 31, and it shows 02:30 at 00:30Z and at 01:30Z on October 27.
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "2030-03-30T12:00:00Z, 2030-03-31T01:00:00Z, 2030-04-01T00:30:00Z",
			"2030-10-26T12:00:00Z, 2030-10-27T00:30:00Z, 2030-10-28T01:30:00Z" })
	void previewGives1TimeInTheNightWhenTheClockChanges(Instant now, Instant inTheNight, Instant inTheNextNight) {
		CLOCK.set(now);
		LoggedInUser owner = aMember();

		MvcTestResult preview = preview(owner, aWorkflowInBerlinOf(owner), EACH_NIGHT);

		assertThat(ScheduleRequests.timesOf(preview)).hasSize(5).startsWith(inTheNight, inTheNextNight);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { INCORRECT_RULE, "0 0 8 30 2 *", "0 30 2 * * * 2030", "@daily", "0 0 24 * * *", "" })
	void previewGivesStatus400AndNamesCronWhenTheRuleIsIncorrect(String cron) {
		LoggedInUser owner = aMember();

		MvcTestResult preview = preview(owner, aWorkflowInBerlinOf(owner), cron);

		ScheduleRequests.assertNamesOnly(preview, "cron", "wrong-form");
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			''                          | missing-field
			, "cron": null              | missing-field
			, "cron": 5                 | wrong-type
			, "cron": ["0 30 2 * * *"]  | wrong-type
			""")
	void previewGivesStatus400AndNamesCronWhenTheBodyHasNoTextForIt(String cronField, String problem) {
		LoggedInUser owner = aMember();
		String body = "{\"workflow\": \"" + aWorkflowInBerlinOf(owner) + "\"" + cronField + "}";

		MvcTestResult preview = ScheduleRequests.preview(mvc, owner.sessionJwt(), body);

		ScheduleRequests.assertNamesOnly(preview, "cron", problem);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			''                 | missing-field
			"workflow": null,  | missing-field
			"workflow": 5,     | wrong-type
			""")
	void previewGivesStatus400AndNamesWorkflowWhenTheBodyHasNoWorkflowKey(String workflowField, String problem) {
		String body = "{" + workflowField + "\"cron\": \"" + EACH_NIGHT + "\"}";

		MvcTestResult preview = ScheduleRequests.preview(mvc, aMember().sessionJwt(), body);

		ScheduleRequests.assertNamesOnly(preview, "workflow", problem);
	}

	@Test
	void previewGivesStatus400AndNamesTheFieldWhenTheBodyHasAnUnknownField() {
		LoggedInUser owner = aMember();
		String body = "{\"workflow\": \"" + aWorkflowInBerlinOf(owner) + "\", \"cron\": \"" + EACH_NIGHT
				+ "\", \"colour\": \"red\"}";

		MvcTestResult preview = ScheduleRequests.preview(mvc, owner.sessionJwt(), body);

		ScheduleRequests.assertNamesOnly(preview, "colour", "unknown-field");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "{", "[]", "null", "{} {}", "{\"cron\": \"0 0 8 * * *\", \"cron\": \"0 0 9 * * *\"}" })
	void previewGivesInvalidScheduleBodyWhenTheBodyIsNotExactly1JsonObject(String body) {
		MvcTestResult preview = ScheduleRequests.preview(mvc, aMember().sessionJwt(), body);

		LoginRequests.assertProblem(preview, HttpStatus.BAD_REQUEST, "invalid-schedule-body");
	}

	@Test
	void previewGivesStatus415WhenTheMediaTypeIsNotJson() {
		LoggedInUser owner = aMember();
		String body = ScheduleRequests.previewBody(aWorkflowInBerlinOf(owner), EACH_NIGHT);

		MvcTestResult preview = mvc.post()
			.uri(ScheduleRequests.PREVIEW_PATH)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + owner.sessionJwt())
			.contentType(MediaType.TEXT_PLAIN)
			.content(body)
			.exchange();

		LoginRequests.assertProblem(preview, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
	}

	@ParameterizedTest(name = "for everyone: {0}")
	@ValueSource(booleans = { false, true })
	void previewGivesTheTimesWhenTheSenderHasNoRoleAndOnlyView(boolean everyone) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
		String workflow = aWorkflowInBerlinOf(owner);
		String share = everyone ? InvokerRequests.shareWithEveryoneBody("view")
				: InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, reader), "view");
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, share)).as("the share").hasStatusOk();

		MvcTestResult preview = preview(reader, workflow, EACH_NIGHT);

		assertThat(ScheduleRequests.timesOf(preview)).hasSize(5).startsWith(Instant.parse("2030-01-03T01:30:00Z"));
	}

	/// The access comes before the rule, so an incorrect rule must not show that the workflow exists.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { EACH_NIGHT, INCORRECT_RULE })
	void previewGivesTheResponseOfAnUnknownKeyWhenTheSenderHasNoAccess(String cron) {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = aWorkflowInBerlinOf(owner);

		MvcTestResult withoutAccess = preview(other, workflow, cron);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult ofAnUnknownKey = preview(other, workflow, cron);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	@Test
	void previewGivesWorkflowNotFoundWhenTheWorkflowBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String sessionJwtOfTheAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String body = ScheduleRequests.previewBody(workflow, EACH_NIGHT);
		assertThat(ScheduleRequests.preview(mvc, owner.sessionJwt(), body)).as("the owner before").hasStatusOk();
		assertThat(ScheduleRequests.preview(mvc, sessionJwtOfTheAdmin, body)).as("the tenant admin before").hasStatusOk();
		StoredWorkflows.setField(mongo, workflow, "tenantId", "another-tenant");

		MvcTestResult ofTheOwner = ScheduleRequests.preview(mvc, owner.sessionJwt(), body);
		MvcTestResult ofTheTenantAdmin = ScheduleRequests.preview(mvc, sessionJwtOfTheAdmin, body);

		LoginRequests.assertProblem(ofTheOwner, HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(ofTheTenantAdmin, HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	@Test
	void previewGivesStatus413OnlyWhenTheBodyIsLargerThan64Kb() {
		LoggedInUser owner = aMember();
		String body = ScheduleRequests.previewBody(aWorkflowInBerlinOf(owner), EACH_NIGHT);
		String largest = body + " ".repeat(LIMIT_BYTES - body.length());

		MvcTestResult ofTheLargest = ScheduleRequests.preview(mvc, owner.sessionJwt(), largest);
		MvcTestResult ofALarger = ScheduleRequests.preview(mvc, owner.sessionJwt(), largest + " ");

		assertThat(ofTheLargest).as("a body of 64 KB").hasStatusOk();
		LoginRequests.assertProblem(ofALarger, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
	}

	private MvcTestResult preview(LoggedInUser sender, String workflow, String cron) {
		return ScheduleRequests.preview(mvc, sender.sessionJwt(), ScheduleRequests.previewBody(workflow, cron));
	}

	private String aWorkflowInBerlinOf(LoggedInUser owner) {
		return make(owner, "{ \"timeZone\": \"Europe/Berlin\" }");
	}

	private String make(LoggedInUser owner, String settings) {
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withSettings(settings).toString()));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private Map<String, Long> documentsOfEachCollection() {
		Map<String, Long> counts = new TreeMap<>();
		for (String collection : mongo.getCollectionNames()) {
			counts.put(collection, mongo.getCollection(collection).countDocuments());
		}
		return counts;
	}

}
