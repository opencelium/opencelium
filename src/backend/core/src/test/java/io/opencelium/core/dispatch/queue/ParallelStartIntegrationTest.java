package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Core does only 2 starts of a workflow at the same time. The test holds the places of the application, with a short wait
 * for a free one. A start without a place gets the status code 503 with {@code starts-busy}, and core keeps no run
 * record. A start holds its place from before the read of the workflow until the engine opened the job message, and it
 * gives the place back whatever its result is.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ParallelStartIntegrationTest {

	private static final int PLACES = 2;

	private static final Semaphore FREE_PLACES = new Semaphore(PLACES);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ParallelStartIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	StartPlaces startPlaces;

	static StartPlaces startPlaces() {
		return new StartPlaces(FREE_PLACES, Duration.ofMillis(200));
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	RecordedJobMessages jobMessages;

	@BeforeEach
	void removeTheSettingsAndTheRunsOfAnotherTest() {
		mongo.getCollection("settings").deleteMany(new Document());
		StoredRuns.removeEach(mongo);
		jobMessages.reset();
	}

	@Test
	void startGives503AndKeepsNoRunRecordWhenEachPlaceIsTaken() {
		String workflow = makeAWorkflow();
		FREE_PLACES.acquireUninterruptibly(PLACES);
		try {
			LoginRequests.assertProblem(start(workflow), HttpStatus.SERVICE_UNAVAILABLE, "starts-busy");
		}
		finally {
			FREE_PLACES.release(PLACES);
		}

		assertThat(StoredRuns.count(mongo)).as("the run records").isZero();
		assertThat(jobMessages.all()).as("the job messages that the engine gets").isEmpty();
		RunAssertions.assertWaiting(start(workflow));
	}

	/** Core reads no workflow without a place, so the response is the same for a workflow that does not exist. */
	@Test
	void startGives503ForAnUnknownWorkflowKeyWhenEachPlaceIsTaken() {
		FREE_PLACES.acquireUninterruptibly(PLACES);
		try {
			LoginRequests.assertProblem(start("unknown"), HttpStatus.SERVICE_UNAVAILABLE, "starts-busy");
		}
		finally {
			FREE_PLACES.release(PLACES);
		}
	}

	@Test
	void startHoldsItsPlaceWhenTheEngineGetsTheJobMessage() {
		String workflow = makeAWorkflow();
		List<Integer> freePlaces = new ArrayList<>();
		jobMessages.changeEach(jobMessage -> {
			freePlaces.add(FREE_PLACES.availablePermits());
			return jobMessage;
		});

		RunAssertions.assertWaiting(start(workflow));

		assertThat(freePlaces).as("the free places when the engine gets the job message").containsExactly(1);
		assertEachPlaceIsFree();
	}

	@Test
	void startGivesItsPlaceBackWhenTheRunFails() throws JSONException {
		String workflow = makeAWorkflow();
		SettingsRequests.set(mvc, "broker.host", "\"rabbit.internal\"");

		RunAssertions.assertFailed(start(workflow), """
				[ { "code": "transport-not-available" } ]
				""");

		assertEachPlaceIsFree();
	}

	@Test
	void startGivesItsPlaceBackWhenNoWorkflowHasTheKey() {
		LoginRequests.assertProblem(start("unknown"), HttpStatus.NOT_FOUND, "workflow-not-found");

		assertEachPlaceIsFree();
	}

	/** The first start makes the collection of the run records, which must exist for the refusal. */
	@Test
	void startGivesItsPlaceBackWhenTheDatabaseRefusesTheRunRecord() {
		String workflow = makeAWorkflow();
		RunAssertions.assertWaiting(start(workflow));
		StoredRuns.refuseEachWrite(mongo, true);
		try {
			LoginRequests.assertProblem(start(workflow), HttpStatus.INTERNAL_SERVER_ERROR, "start-failed");
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		assertEachPlaceIsFree();
	}

	private static void assertEachPlaceIsFree() {
		assertThat(FREE_PLACES.availablePermits()).as("the free places after the start").isEqualTo(PLACES);
	}

	/** Makes a workflow with 1 raw request and with a workflow name of its own, and gives its key. */
	private String makeAWorkflow() {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				WorkflowFixture.withRequestBody("Sync " + UUID.randomUUID(), "{ \"text\": \"New ticket\" }")));
	}

	private MvcTestResult start(String workflow) {
		return RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow);
	}

	/** Puts the record of the job messages between core and the transport of the application. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
