package io.opencelium.core.monitoring.record;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The run record of the largest workflow with the smallest nodes fits into a document of the database, with the state and
 * the times of each node. The body of a workflow has 5 MB or less. A Parallel without a node in its branches needs the
 * fewest characters of all nodes, so more than 80,000 of them fit into this body. The last node sends a request, and the
 * external system holds its answer, so the run is open during the first read.
 * <p>
 * MockMvc prints nothing here: it keeps the text of each response until the end of a test, and each run record has some
 * megabytes.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class RunSizeIntegrationTest {

	private static final int LARGEST_BODY_BYTES = 5 * 1024 * 1024;

	/** The size of the run record is the subject, and not the time that this machine needs for so many nodes. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(30);

	private static final Duration TIME_BETWEEN_2_READS = Duration.ofSeconds(1);

	private static final String MESSAGES = "/messages";

	/** The first character of an alias, and then the other ones. 3 characters give 106,496 aliases. */
	private static final String FIRST = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";

	private static final String NEXT = FIRST + "abcdefghijklmnopqrstuvwxyz0123456789_-";

	private static final String SMALLEST_NODE = """
			"%s":{"type":"parallel"},""";

	private static final String ITS_ENTRY = """
			{"alias":"%s","branches":[[],[]]},""";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunSizeIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void holdTheAnswerOfTheExternalSystem() {
		external.release();
		external.server().resetAll();
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
		external.holdAnswersTo(MESSAGES);
	}

	@Test
	void readGivesTheStateOfEachNodeWhenTheLargestWorkflowHasTheSmallestNodes() {
		int parallels = mostParallels(workflowWith(0));
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, admin, workflowWith(parallels)));

		String run = RunRequests.runOf(RunRequests.start(mvc, admin, key));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(1, postRequestedFor(urlPathEqualTo(MESSAGES))));

		assertThat(parallels).as("the number of the smallest nodes").isGreaterThan(80_000);
		awaitTheRunWith(run, "running", Map.of("done", (long) parallels, "running", 1L));
		external.release();
		awaitTheRunWith(run, "completed", Map.of("done", parallels + 1L));
	}

	/** The LOOP is open during the first read, because the node with the request is in it too. */
	@Test
	void readGivesTheStateOfEachNodeWhenEachNodeOfTheLargestWorkflowIsInALoop() {
		int parallels = mostParallels(workflowWithALoopAround(0));
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, admin, workflowWithALoopAround(parallels)));

		String run = RunRequests.runOf(RunRequests.start(mvc, admin, key));

		assertThat(parallels).as("the number of the smallest nodes").isGreaterThan(80_000);
		awaitTheRunWith(run, "running", Map.of("running", parallels + 2L));
		external.release();
		awaitTheRunWith(run, "completed", Map.of("done", parallels + 2L));
	}

	/** Compares only the number of the nodes in each state, so that a failure does not print the full run record. */
	private void awaitTheRunWith(String run, String state, Map<Object, Long> nodesByState) {
		await().atMost(LONGEST_WAIT).pollInterval(TIME_BETWEEN_2_READS).untilAsserted(() -> {
			Map<String, Object> fields = RunRequests.readAsTheDefaultAdmin(mvc, run);
			assertThat(fields.get("state")).as("the state of the run").isEqualTo(state);
			assertThat(RunAssertions.nodesOf(fields)
				.values()
				.stream()
				.map(node -> node.get("state"))
				.collect(Collectors.groupingBy(Function.identity(), Collectors.counting())))
				.as("the number of nodes in each state")
				.isEqualTo(nodesByState);
		});
	}

	/** The most Parallels that the largest body has space for next to this workflow. Each character of it is 1 byte. */
	private static int mostParallels(String withoutAParallel) {
		int bytesOfAParallel = (SMALLEST_NODE.formatted("AAA") + ITS_ENTRY.formatted("AAA")).length();
		return (LARGEST_BODY_BYTES - withoutAParallel.length()) / bytesOfAParallel;
	}

	private static String workflowWithALoopAround(int parallels) {
		return workflowWith(parallels).replace("\"Many nodes\"", "\"Many nodes in a LOOP\"")
			.replace("\"notify_1\":{", "\"loop_1\":{\"type\":\"loop\",\"items\":\"[1]\"},\"notify_1\":{")
			.replace("\"order\":[", "\"order\":[{\"alias\":\"loop_1\",\"body\":[")
			.replace("{\"alias\":\"notify_1\"}]", "{\"alias\":\"notify_1\"}]}]");
	}

	private static String workflowWith(int parallels) {
		StringBuilder nodes = new StringBuilder();
		StringBuilder order = new StringBuilder();
		for (int i = 0; i < parallels; i++) {
			String alias = "" + FIRST.charAt(i / 4_096) + NEXT.charAt(i / 64 % 64) + NEXT.charAt(i % 64);
			nodes.append(SMALLEST_NODE.formatted(alias));
			order.append(ITS_ENTRY.formatted(alias));
		}
		return """
				{"name":"Many nodes","draft":{"nodes":{%s"notify_1":{"type":"request","method":"POST","url":"%s"}},\
				"order":[%s{"alias":"notify_1"}]}}""".formatted(nodes, external.url() + MESSAGES, order);
	}

}
