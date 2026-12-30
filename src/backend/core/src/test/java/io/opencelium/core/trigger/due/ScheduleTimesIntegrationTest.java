package io.opencelium.core.trigger.due;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Phaser;
import java.util.function.Function;
import java.util.function.Supplier;

import com.mongodb.MongoException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.UpdateOptions;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.ScheduleRequests;

import static io.opencelium.core.trigger.due.AdminSchedules.LONGEST_WAIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.reset;

/// The tests of the conditions use a database of their own, because the application looks at each entry of its list.
@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleTimesIntegrationTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final String SCHEDULES = "schedules";

	private static final String SCHEDULE_TIMES = "schedule_times";

	private static final String SELF_HOST = "self-host-tenant";

	private static final TenantId ACME = TenantId.of("acme");

	private static final TenantId GLOBEX = TenantId.of("globex");

	private static final String EACH_MINUTE = "0 * * * * *";

	private static final String EACH_NIGHT = "0 30 2 * * *";

	private static final String FIRST_TIME = "2030-01-02T02:01:00Z";

	private static final String SECOND_TIME = "2030-01-02T02:02:00Z";

	private static final String THIRD_TIME = "2030-01-02T02:03:00Z";

	private static final String TIME_OF_THE_NIGHT = "2030-01-03T01:30:00Z";

	private static final int PAIRS = 50;

	private static final int DOCUMENT_VALIDATION_FAILURE = 121;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleTimesIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@MockitoSpyBean
	ScheduleTimesRepository entries;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	MongoClient client;

	private AdminSchedules admin;

	private @Nullable ConfigurableApplicationContext nextInstance;

	/// [LocalMongo] drops only the database of the application.
	@AfterAll
	static void dropTheOtherDatabase(@Autowired MongoClient client) {
		client.getDatabase(otherDatabase()).drop();
	}

	@BeforeEach
	void removeTheDataOfTheLastTestAndSetTheClock() {
		mongo.getCollection(SCHEDULES).deleteMany(new Document());
		mongo.getCollection(SCHEDULE_TIMES).deleteMany(new Document());
		client.getDatabase(otherDatabase()).drop();
		CLOCK.set(NOW);
		admin = new AdminSchedules(mvc, mongo);
	}

	@AfterEach
	void endTheNextInstance() {
		if (nextInstance != null) {
			nextInstance.close();
		}
	}

	@Test
	void theListHas1EntryWithOnlyTheTenantAndItsEarliestTimeWhenATenantHas3Schedules() {
		String workflow = admin.aWorkflowIn("Europe/Berlin");

		admin.aScheduleOf(workflow, "Each night", EACH_NIGHT);
		assertThat(timesInTheList()).as("the list after the first make").isEqualTo(selfHostAt(TIME_OF_THE_NIGHT));
		admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		admin.aScheduleOf(workflow, "Each morning", "0 0 8 * * *");

		assertThat(timesInTheList()).as("the list after the last make").isEqualTo(selfHostAt(FIRST_TIME));
		assertThat(mongo.getCollection(SCHEDULE_TIMES).find()).as("the stored entries")
			.singleElement()
			.satisfies(entry -> assertThat(fieldsOf(entry)).containsExactlyInAnyOrder("_id", "nextRunAt", "lastWrite"));
	}

	/// A switch-off changes no entry. The next look at the time of the entry then finds the time of the other schedules.
	@Test
	void theListHasTheEarliestTimeOfTheSchedulesThatAreOnAfterEachLook() {
		String workflow = admin.aWorkflowIn("Europe/Berlin");
		String eachMinute = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		String eachNight = admin.aScheduleOf(workflow, "Each night", EACH_NIGHT);
		String off = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		switchTheSchedule(off, false);

		CLOCK.set(Instant.parse(FIRST_TIME));
		admin.awaitTheRunAt(workflow, FIRST_TIME);
		awaitTheList(selfHostAt(SECOND_TIME));
		switchTheSchedule(eachMinute, false);
		CLOCK.set(Instant.parse(SECOND_TIME));
		awaitTheList(selfHostAt(TIME_OF_THE_NIGHT));
		switchTheSchedule(eachNight, false);
		CLOCK.set(Instant.parse(TIME_OF_THE_NIGHT));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(mongo.getCollection(SCHEDULE_TIMES).countDocuments()).as("the entries")
				.isZero());

		switchTheSchedule(eachMinute, true);
		assertThat(timesInTheList()).as("the list after the next switch-on")
			.isEqualTo(selfHostAt("2030-01-03T01:31:00Z"));
	}

	enum EarlierWrite {

		MAKE, CHANGE, SWITCH_ON

	}

	@ParameterizedTest
	@EnumSource
	void theListHasTheNewTimeWhenAWriteGivesAScheduleAnEarlierNextTime(EarlierWrite write) {
		Supplier<MvcTestResult> request = aRequestForAnEarlierTime(write, admin.aWorkflowIn("Europe/Berlin"));

		request.get();

		assertTheScheduleIsStoredWithTheFirstTime();
		assertThat(timesInTheList()).isEqualTo(selfHostAt(FIRST_TIME));
	}

	/// Only the writes of the list before the write of the schedule come to the database, as when the process ends directly
	/// after it. The status code of the request does not count, because nobody gets the response of an ended process.
	@ParameterizedTest
	@EnumSource
	void theScheduleStartsAtItsTimeWhenTheProcessEndsBetweenTheWriteOfTheScheduleAndTheNextWriteOfTheList(
			EarlierWrite write) {
		String workflow = admin.aWorkflowIn("Europe/Berlin");
		Supplier<MvcTestResult> request = aRequestForAnEarlierTime(write, workflow);
		willAnswer(call -> {
			if (isStoredWithTheFirstTime()) {
				throw new DataAccessResourceFailureException("The process ended.");
			}
			return call.callRealMethod();
		}).given(entries).keepIfEarlier(any(), any());

		request.get();

		reset(entries);
		assertTheScheduleIsStoredWithTheFirstTime();
		assertThat(timesInTheList()).as("the list after the end of the process").isEqualTo(selfHostAt(FIRST_TIME));
		CLOCK.set(Instant.parse(FIRST_TIME));
		admin.awaitTheRunAt(workflow, FIRST_TIME);
	}

	/// The look of another core instance reads the schedules before the write. For a change it finds the time of the
	/// night, and in the 2 other cases no schedule has a next time.
	@ParameterizedTest
	@EnumSource
	void theScheduleStartsAtItsTimeWhenALookEndsBetweenTheFirstWriteOfTheListAndTheWriteOfTheSchedule(
			EarlierWrite write) {
		String workflow = admin.aWorkflowIn("Europe/Berlin");
		Supplier<MvcTestResult> request = aRequestForAnEarlierTime(write, workflow);
		Instant ofTheLook = write == EarlierWrite.CHANGE ? Instant.parse(TIME_OF_THE_NIGHT) : null;
		willAnswer(call -> {
			Object result = call.callRealMethod();
			if (!isStoredWithTheFirstTime()) {
				entries.findDue(Instant.parse(FIRST_TIME)).forEach(read -> entries.keepTheEarliest(read, ofTheLook));
			}
			return result;
		}).given(entries).keepIfEarlier(any(), any());

		request.get();

		assertTheScheduleIsStoredWithTheFirstTime();
		assertThat(timesInTheList()).as("the list after the request").isEqualTo(selfHostAt(FIRST_TIME));
		CLOCK.set(Instant.parse(FIRST_TIME));
		admin.awaitTheRunAt(workflow, FIRST_TIME);
	}

	@ParameterizedTest
	@EnumSource
	void noScheduleGetsTheEarlierTimeWhenTheListCannotKeepIt(EarlierWrite write) {
		Supplier<MvcTestResult> request = aRequestForAnEarlierTime(write, admin.aWorkflowIn("Europe/Berlin"));
		List<Document> before = storedSchedules();
		willThrow(new DataAccessResourceFailureException("No answer.")).given(entries).keepIfEarlier(any(), any());

		MvcTestResult response = request.get();

		assertThat(isASuccess(response)).as("the response is a success").isFalse();
		assertThat(storedSchedules()).as("the stored schedules after the request").isEqualTo(before);
	}

	enum ListBeforeTheStart {

		/// An older version of core kept the schedules.
		WITHOUT_AN_ENTRY,

		/// During the upgrade, an instance with the older version kept another schedule after the first start of the list.
		WITH_A_LATER_TIME

	}

	@ParameterizedTest
	@EnumSource
	void eachScheduleFromBeforeTheListStartsAtItsTimeWhenCoreStarts(ListBeforeTheStart state) {
		String ofEachMinute = admin.aWorkflowIn("Europe/Berlin");
		String ofEachNight = admin.aWorkflowIn("Europe/Berlin");
		String eachMinute = admin.aScheduleOf(ofEachMinute, "Each minute", EACH_MINUTE);
		admin.aScheduleOf(ofEachNight, "Each night", EACH_NIGHT);
		mongo.getCollection(SCHEDULE_TIMES).deleteMany(new Document());
		if (state == ListBeforeTheStart.WITH_A_LATER_TIME) {
			mongo.getCollection(SCHEDULE_TIMES)
				.updateOne(new Document("_id", SELF_HOST),
						new Document("$set", new Document("nextRunAt", Instant.parse(TIME_OF_THE_NIGHT))
							.append("lastWrite", "of-an-earlier-start")),
						new UpdateOptions().upsert(true));
		}

		nextInstance = CoreStartup.runAsAnInstance(CLOCK, dataDir,
				LocalMongo.uriFor(ScheduleTimesIntegrationTest.class));

		awaitTheList(selfHostAt(FIRST_TIME));
		CLOCK.set(Instant.parse(FIRST_TIME));
		admin.awaitTheRunAt(ofEachMinute, FIRST_TIME);
		switchTheSchedule(eachMinute, false);
		CLOCK.set(Instant.parse(TIME_OF_THE_NIGHT));
		admin.awaitTheRunAt(ofEachNight, TIME_OF_THE_NIGHT);
	}

	@Test
	void theStartOfCoreFailsWhenTheListCannotKeepItsFirstEntry() {
		refuseEachWriteOfTheList(true);
		try {
			assertThatThrownBy(() -> nextInstance = CoreStartup.runAsAnInstance(CLOCK, dataDir,
					LocalMongo.uriFor(ScheduleTimesIntegrationTest.class)))
				.as("the start")
				.rootCause()
				.isInstanceOfSatisfying(MongoException.class, refused -> assertThat(refused.getCode())
					.as("the code of MongoDB").isEqualTo(DOCUMENT_VALIDATION_FAILURE));
		}
		finally {
			refuseEachWriteOfTheList(false);
		}
	}

	private void refuseEachWriteOfTheList(boolean refuse) {
		if (!mongo.collectionExists(SCHEDULE_TIMES)) {
			mongo.createCollection(SCHEDULE_TIMES);
		}
		Document rule = refuse ? new Document("neverThere", new Document("$exists", true)) : new Document();
		mongo.getDb().runCommand(new Document("collMod", SCHEDULE_TIMES).append("validator", rule));
	}

	@Test
	void findDueGivesOnlyTheTenantsWithATimeUpToTheMoment() {
		ScheduleTimesRepository times = theListOfAnotherDatabase();
		times.keepIfEarlier(ACME, Instant.parse(FIRST_TIME));
		times.keepIfEarlier(GLOBEX, Instant.parse(FIRST_TIME).plusMillis(1));
		times.keepIfEarlier(TenantId.of("initech"), NOW);

		assertThat(times.findDue(Instant.parse(FIRST_TIME))).extracting(ScheduleTimesDocument::tenantId)
			.containsExactlyInAnyOrder("acme", "initech");
	}

	@Test
	void keepIfEarlierKeepsTheEarlierTimeWhen2WritersGiveATenantItsFirstTimesAtTheSameMoment() {
		ScheduleTimesRepository times = theListOfAnotherDatabase();
		for (int pair = 0; pair < PAIRS; pair++) {
			TenantId tenant = TenantId.of("tenant-" + pair);

			atTheSameMoment(() -> times.keepIfEarlier(tenant, Instant.parse(SECOND_TIME)),
					() -> times.keepIfEarlier(tenant, Instant.parse(FIRST_TIME)));

			assertThat(timeOf(tenant, times)).as("the time of %s", tenant).isEqualTo(FIRST_TIME);
		}
	}

	/// The look did not see the schedule of the writer. Its result is a later time, or no time.
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = THIRD_TIME)
	void theTimeOfAWriterStaysInTheListWhenALookKeepsItsResultAtTheSameMoment(@Nullable Instant ofTheLook) {
		ScheduleTimesRepository times = theListOfAnotherDatabase();
		for (int pair = 0; pair < PAIRS; pair++) {
			TenantId tenant = TenantId.of("tenant-" + pair);
			times.keepIfEarlier(tenant, Instant.parse(FIRST_TIME));
			ScheduleTimesDocument read = entryOf(tenant, times);

			atTheSameMoment(() -> times.keepTheEarliest(read, ofTheLook),
					() -> times.keepIfEarlier(tenant, Instant.parse(SECOND_TIME)));

			assertThat(entryOf(tenant, times).nextRunAt()).as("the time of %s", tenant)
				.isBeforeOrEqualTo(SECOND_TIME);
		}
	}

	/// The time of the writer is later than the one of the entry, so only the mark of the write shows it to the look.
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = THIRD_TIME)
	void keepTheEarliestChangesOnlyTheEntryWithoutAWriteAfterTheRead(@Nullable Instant ofTheLook) {
		ScheduleTimesRepository times = theListOfAnotherDatabase();
		times.keepIfEarlier(ACME, Instant.parse(FIRST_TIME));
		times.keepIfEarlier(GLOBEX, Instant.parse(FIRST_TIME));
		ScheduleTimesDocument acmeBefore = entryOf(ACME, times);
		ScheduleTimesDocument globexBefore = entryOf(GLOBEX, times);
		times.keepIfEarlier(ACME, Instant.parse(SECOND_TIME));

		times.keepTheEarliest(acmeBefore, ofTheLook);
		times.keepTheEarliest(globexBefore, ofTheLook);

		assertThat(timeOf(ACME, times)).as("the time after another write").isEqualTo(FIRST_TIME);
		assertThat(timeOf(GLOBEX, times)).as("the time without another write").isEqualTo(ofTheLook);
	}

	/// 2 core instances read the same entry, and the second one keeps its result after a new schedule of the tenant.
	@Test
	void keepTheEarliestKeepsANewEntryWhenAnotherInstanceRemovedTheOneOfTheRead() {
		ScheduleTimesRepository times = theListOfAnotherDatabase();
		times.keepIfEarlier(ACME, Instant.parse(FIRST_TIME));
		ScheduleTimesDocument read = entryOf(ACME, times);
		times.keepTheEarliest(read, null);
		assertThat(timeOf(ACME, times)).as("the time after the remove").isNull();
		times.keepIfEarlier(ACME, Instant.parse(SECOND_TIME));

		times.keepTheEarliest(read, null);

		assertThat(timeOf(ACME, times)).as("the time after the later remove").isEqualTo(SECOND_TIME);
	}

	/// Makes what the write needs, and gives the request. After it, a schedule has the first time as its next time.
	private Supplier<MvcTestResult> aRequestForAnEarlierTime(EarlierWrite write, String workflow) {
		return switch (write) {
			case MAKE -> () -> send(sessionJwt -> ScheduleRequests.make(mvc, sessionJwt,
					ScheduleRequests.makeBody(workflow, "Each minute", EACH_MINUTE, true)));
			case CHANGE -> {
				String schedule = admin.aScheduleOf(workflow, "Each night", EACH_NIGHT);
				yield () -> send(sessionJwt -> ScheduleRequests.change(mvc, sessionJwt, schedule,
						"{\"cron\": \"" + EACH_MINUTE + "\"}"));
			}
			case SWITCH_ON -> {
				String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
				switchTheSchedule(schedule, false);
				mongo.getCollection(SCHEDULE_TIMES).deleteMany(new Document());
				yield () -> send(sessionJwt -> ScheduleRequests.switchList(mvc, sessionJwt,
						ScheduleRequests.switchBody(true, schedule)));
			}
		};
	}

	private MvcTestResult send(Function<String, MvcTestResult> request) {
		return request.apply(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));
	}

	/// An exception that no handler of core takes becomes the status code 500 only in a web server.
	private static boolean isASuccess(MvcTestResult response) {
		return response.getUnresolvedException() == null
				&& HttpStatus.valueOf(response.getResponse().getStatus()).is2xxSuccessful();
	}

	private void switchTheSchedule(String schedule, boolean enabled) {
		assertThat(ScheduleRequests.switchList(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				ScheduleRequests.switchBody(enabled, schedule))).as("the switch").hasStatus(HttpStatus.NO_CONTENT);
	}

	private void assertTheScheduleIsStoredWithTheFirstTime() {
		assertThat(isStoredWithTheFirstTime()).as("a stored schedule with the first time").isTrue();
	}

	private boolean isStoredWithTheFirstTime() {
		return mongo.getCollection(SCHEDULES)
			.countDocuments(new Document("enabled", true).append("nextRunAt", Instant.parse(FIRST_TIME))) > 0;
	}

	private List<Document> storedSchedules() {
		return mongo.getCollection(SCHEDULES).find().into(new ArrayList<>());
	}

	private static Map<String, Instant> selfHostAt(String time) {
		return Map.of(SELF_HOST, Instant.parse(time));
	}

	private void awaitTheList(Map<String, Instant> times) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(timesInTheList()).as("the list").isEqualTo(times));
	}

	private Map<String, Instant> timesInTheList() {
		Map<String, Instant> times = new HashMap<>();
		mongo.getCollection(SCHEDULE_TIMES)
			.find()
			.forEach(entry -> times.put(entry.getString("_id"), entry.getDate("nextRunAt").toInstant()));
		return times;
	}

	/// Without the type that Spring Data can add.
	private static Set<String> fieldsOf(Document entry) {
		Document fields = new Document(entry);
		fields.remove("_class");
		return fields.keySet();
	}

	private ScheduleTimesRepository theListOfAnotherDatabase() {
		return new ScheduleTimesRepository(new MongoTemplate(client, otherDatabase()));
	}

	private static String otherDatabase() {
		return LocalMongo.databaseFor(ScheduleTimesIntegrationTest.class) + "_other";
	}

	private static ScheduleTimesDocument entryOf(TenantId tenant, ScheduleTimesRepository times) {
		return times.findDue(Instant.parse(THIRD_TIME))
			.stream()
			.filter(entry -> entry.tenantId().equals(tenant.value()))
			.findFirst()
			.orElseThrow(() -> new AssertionError("The list has no entry of " + tenant + "."));
	}

	private static @Nullable Instant timeOf(TenantId tenant, ScheduleTimesRepository times) {
		return times.findDue(Instant.parse(THIRD_TIME))
			.stream()
			.filter(entry -> entry.tenantId().equals(tenant.value()))
			.map(ScheduleTimesDocument::nextRunAt)
			.findFirst()
			.orElse(null);
	}

	private static void atTheSameMoment(Runnable... writes) {
		Phaser sameMoment = new Phaser(writes.length);
		List<CompletableFuture<Void>> done = Arrays.stream(writes)
			.map(write -> CompletableFuture.runAsync(() -> {
				sameMoment.arriveAndAwaitAdvance();
				write.run();
			}, Thread::startVirtualThread))
			.toList();
		assertThat(done).allSatisfy(write -> assertThat(write).as("a write").succeedsWithin(Duration.ofSeconds(5)));
	}

}
