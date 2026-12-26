package io.opencelium.core.auth.ldap;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.testsupport.LdapRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * Core handles 20 LDAP logins at the same time, and 20 more wait for the end of 1 of them. A login that waited 5 seconds
 * gets the status code 503 and {@code ldap-busy}, and so does the next login at once when 20 wait already. Core sends no
 * request to the LDAP directory for such a login. A login of the local login strategy does not wait.
 * <p>
 * The LDAP directory holds the search of each name that no OpenCelium user has until the test releases it. The timeout
 * of the LDAP configuration is longer than each case.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@Timeout(60)
class LdapLoginsAtTheSameTimeTest {

	private static final String BUSY = "ldap-busy";

	private static final int LOGINS_AT_THE_SAME_TIME = 20;

	private static final int WAITING_LOGINS = 20;

	/** The longest wait for the searches of the logins at the LDAP directory. */
	private static final Duration WAIT = Duration.ofSeconds(10);

	/** Shorter than the 5 seconds for which a login waits. */
	private static final Duration AT_ONCE = Duration.ofSeconds(4);

	/** The time in which a login that waits for a place must not end. */
	private static final Duration WAITING = Duration.ofMillis(500);

	private static final int LONGEST_TIMEOUT_SECONDS = 30;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LdapLoginsAtTheSameTimeTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private final ExecutorService threads = Executors.newCachedThreadPool();

	private final String password = newPassword();

	private FakeLdapDirectory directory;

	/** The person {@code jdoe} has an LDAP link already, so its next login only binds. */
	@BeforeEach
	void logInAPersonOfANewLdapDirectoryAndHoldTheSearchesAfterIt() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.remove(new Query(where("username").ne(SetupContext.DEFAULT_ADMIN_USERNAME)), UserDocument.class);
		String bindPassword = newPassword();
		directory = new FakeLdapDirectory(LdapRequests.BIND_DN, bindPassword);
		directory.addAccount("jdoe", "jdoe@example.com", password);
		Map<String, Object> configuration = LdapRequests.directory(directory, bindPassword);
		configuration.put("timeout-seconds", LONGEST_TIMEOUT_SECONDS);
		LdapRequests.save(mvc, configuration);
		assertThat(LoginRequests.logIn(mvc, "jdoe", password)).as("the first login of the person").hasStatusOk();
		directory.forgetRequests();
		directory.holdEachSearchOf(FakeLdapDirectory.PEOPLE_DN);
	}

	@AfterEach
	void stopTheLdapDirectory() {
		directory.close();
		threads.shutdownNow();
	}

	@Test
	void loginGivesLdapBusyOnlyToTheOtherLdapLoginsWhile20LdapLoginsWaitForTheLdapDirectory(CapturedOutput output)
			throws Exception {
		List<CompletableFuture<MvcTestResult>> running = startLoginsOfUnknownNames(LOGINS_AT_THE_SAME_TIME);
		awaitSearches(LOGINS_AT_THE_SAME_TIME);
		int requestsOfTheRunningLogins = directory.requestCount();

		List<CompletableFuture<MvcTestResult>> refused = new ArrayList<>(startLoginsOfUnknownNames(WAITING_LOGINS));
		refused.add(startLogin("jdoe", password));

		CompletableFuture.anyOf(refused.toArray(CompletableFuture[]::new)).get(AT_ONCE.toSeconds(), TimeUnit.SECONDS);
		assertThat(refused.stream().filter(CompletableFuture::isDone)).as("the logins that did not wait").hasSize(1);
		LoginRequests.logInAsTheDefaultAdmin(mvc);
		LoginRequests.assertProblem(
				LoginRequests.logIn(mvc, SetupContext.DEFAULT_ADMIN_USERNAME, "not-the-password-of-the-admin"),
				HttpStatus.UNAUTHORIZED, "invalid-credentials");

		for (CompletableFuture<MvcTestResult> login : refused) {
			LoginRequests.assertProblem(resultOf(login), HttpStatus.SERVICE_UNAVAILABLE, BUSY);
		}
		assertThat(directory.requestCount()).as("the requests at the LDAP directory")
			.isEqualTo(requestsOfTheRunningLogins);
		assertThat(output).contains(BUSY).doesNotContain("jdoe").doesNotContain(password);

		directory.releaseSearches();
		for (CompletableFuture<MvcTestResult> login : running) {
			LoginRequests.assertProblem(resultOf(login), HttpStatus.UNAUTHORIZED, "invalid-credentials");
		}
	}

	@Test
	void loginStartsASessionWhenAnLdapLoginEndsDuringItsWait() throws Exception {
		startLoginsOfUnknownNames(LOGINS_AT_THE_SAME_TIME);
		awaitSearches(LOGINS_AT_THE_SAME_TIME);

		CompletableFuture<MvcTestResult> login = startLogin("jdoe", password);
		assertThatThrownBy(() -> login.get(WAITING.toMillis(), TimeUnit.MILLISECONDS))
			.as("the login while 20 others have the places")
			.isInstanceOf(TimeoutException.class);
		directory.releaseSearches();

		assertThat(resultOf(login)).hasStatusOk();
	}

	/** Logins with names that no OpenCelium user and no LDAP account has. */
	private List<CompletableFuture<MvcTestResult>> startLoginsOfUnknownNames(int count) {
		List<CompletableFuture<MvcTestResult>> logins = new ArrayList<>();
		for (int number = 1; number <= count; number++) {
			logins.add(startLogin("nobody-" + number, newPassword()));
		}
		return logins;
	}

	private CompletableFuture<MvcTestResult> startLogin(String name, String loginPassword) {
		return CompletableFuture.supplyAsync(() -> LoginRequests.logIn(mvc, name, loginPassword), threads);
	}

	private void awaitSearches(int count) {
		await().atMost(WAIT)
			.untilAsserted(() -> assertThat(directory.searches()).as("the searches at the LDAP directory").hasSize(count));
	}

	private static MvcTestResult resultOf(CompletableFuture<MvcTestResult> login) throws Exception {
		return login.get(WAIT.toSeconds(), TimeUnit.SECONDS);
	}

	private static String newPassword() {
		return UUID.randomUUID().toString();
	}

}
