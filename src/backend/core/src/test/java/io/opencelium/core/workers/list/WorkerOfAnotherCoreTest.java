package io.opencelium.core.workers.list;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.BrokerOfCore;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.TestWorker;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;

import static io.opencelium.core.testsupport.BrokerOfCore.LONGEST_WAIT;
import static io.opencelium.core.testsupport.WorkerRequests.NEW;
import static io.opencelium.core.testsupport.WorkerRequests.NOT_REACHABLE;
import static io.opencelium.core.testsupport.WorkerRequests.ONLINE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// 2 installations use 1 virtual host, so the 2 cores get each heartbeat. The first one is the application of the test class.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkerOfAnotherCoreTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static ConfigurableApplicationContext secondCore;

	private static MockMvcTester second;

	@TempDir
	static Path dataDir;

	@TempDir
	static Path dataDirOfTheSecond;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkerOfAnotherCoreTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester first;

	@TempDir
	Path tmp;

	private String adminOfTheFirst;

	private String adminOfTheSecond;

	/// Only its name counts: the second installation has its own database, and so its own keys.
	private static final class SecondInstallation {

	}

	@BeforeAll
	static void startTheSecondCore() {
		broker = new LocalRabbitMq(WorkerOfAnotherCoreTest.class);
		user = broker.newUser();
		secondCore = CoreStartup.runAsAnInstance(CLOCK, dataDirOfTheSecond, LocalMongo.uriFor(SecondInstallation.class));
		second = CoreStartup.mvcOf(secondCore);
	}

	@AfterAll
	static void endTheSecondCore() {
		if (secondCore != null) {
			secondCore.close();
		}
		LocalMongo.drop(SecondInstallation.class);
		broker.close();
	}

	@BeforeEach
	void connectThe2Cores() {
		adminOfTheFirst = LoginRequests.sessionJwtOfTheDefaultAdmin(first);
		adminOfTheSecond = LoginRequests.sessionJwtOfTheDefaultAdmin(second);
		BrokerOfCore.connect(first, adminOfTheFirst, broker, user);
		BrokerOfCore.connect(second, adminOfTheSecond, broker, user);
		assertThat(BrokerOfCore.queuesIn(broker)).as("the queues of the 2 installations").hasSize(2);
	}

	@Test
	void secondCoreShowsNotReachableAndTheWorkerLogsAWarningWhenTheWorkerKeepsThePublicKeyOfTheFirstCore(
			CapturedOutput output) {
		TestWorker worker = TestWorker.in(tmp.resolve("worker"), "worker-1", "1.2.0");
		try (var _ = worker.start(broker, user)) {
			WorkerRequests.awaitTheState(first, adminOfTheFirst, worker.id(), NEW);
			WorkerRequests.awaitTheState(second, adminOfTheSecond, worker.id(), NEW);
			assertThat(WorkerRequests.add(first, adminOfTheFirst, worker.id())).as("the add in the first core")
				.hasStatus2xxSuccessful();
			WorkerRequests.awaitTheState(first, adminOfTheFirst, worker.id(), ONLINE);
			assertThat(warningsAboutAPublicKey(output)).as("the warnings before the add in the second core").isEmpty();

			assertThat(WorkerRequests.add(second, adminOfTheSecond, worker.id())).as("the add in the second core")
				.hasStatus2xxSuccessful();

			await("the warning of the worker about the public key of another core").atMost(LONGEST_WAIT)
				.until(() -> !warningsAboutAPublicKey(output).isEmpty());
			CLOCK.advance(Duration.ofSeconds(1));
			WorkerRequests.awaitTheHeartbeatAt(first, adminOfTheFirst, worker.id(), CLOCK.instant());
			WorkerRequests.awaitTheHeartbeatAt(second, adminOfTheSecond, worker.id(), CLOCK.instant());
			assertThat(WorkerRequests.stateOf(first, adminOfTheFirst, worker.id()))
				.as("the state in the first core after the next heartbeat")
				.isEqualTo(ONLINE);
			assertThat(WorkerRequests.stateOf(second, adminOfTheSecond, worker.id()))
				.as("the state in the second core after the next heartbeat")
				.isEqualTo(NOT_REACHABLE);
		}
	}

	private static List<String> warningsAboutAPublicKey(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains("WARN") && line.contains("public key")).toList();
	}

}
