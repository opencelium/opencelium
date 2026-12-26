package io.opencelium.core.auth.oidc;

import java.net.URI;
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
import java.util.function.Supplier;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OidcLoginRequests;
import io.opencelium.core.testsupport.fake.FakeIdp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Core handles 20 OIDC logins at the same time that wait for an IdP, and 20 more wait for the end of 1 of them. The start
 * of a login and the answer of the IdP share these places. A request that waited 5 seconds redirects the browser to the
 * login page of the frontend with the error code {@code idp-busy}, and so does the next request at once when 20 wait
 * already. Core sends no request to the IdP for it, and it keeps no login record of a refused start. A start whose
 * discovery document core keeps, and a local login, do not wait.
 * <p>
 * The IdP holds its answers at 1 address until the test releases them. Each case has issuer URLs of its own, because core
 * keeps a discovery document after a case.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@Timeout(60)
class OidcLoginsAtTheSameTimeTest {

	private static final String BUSY = "idp-busy";

	private static final int LOGINS_AT_THE_SAME_TIME = 20;

	private static final int WAITING_LOGINS = 20;

	/** The longest wait for the requests of the logins at the IdP. */
	private static final Duration WAIT = Duration.ofSeconds(10);

	/** Shorter than the 5 seconds for which a request waits. */
	private static final Duration AT_ONCE = Duration.ofSeconds(4);

	/** The time in which a request that waits for a place must not end. */
	private static final Duration WAITING = Duration.ofMillis(500);

	/** The OIDC provider whose discovery document core keeps at the start of each case. */
	private static final String KNOWN = "known";

	/** The OIDC provider whose discovery document core did not read for a login yet. */
	private static final String NEW = "new";

	private static final String CLIENT_ID = "core";

	private static final FakeIdp IDP = new FakeIdp();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OidcLoginsAtTheSameTimeTest.class, () -> dataDir);
	}

	@TestBean(name = FakeIdp.BEAN_NAME, methodName = "fakeIdp")
	ClientHttpRequestFactory oidcRequestFactory;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private final ExecutorService threads = Executors.newCachedThreadPool();

	private final String knownIssuerUrl = "https://" + UUID.randomUUID() + ".example.com";

	private final String newIssuerUrl = "https://" + UUID.randomUUID() + ".example.com";

	static ClientHttpRequestFactory fakeIdp() {
		return IDP;
	}

	@BeforeEach
	void saveTwoOidcProvidersAndLogInAtTheKnownOne() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.getCollection("oidc_logins").deleteMany(new Document());
		IDP.reset();
		IDP.serveDiscoveryDocument(knownIssuerUrl);
		IDP.serveDiscoveryDocument(newIssuerUrl);
		String clientSecret = UUID.randomUUID().toString();
		IDP.registerClient(CLIENT_ID, clientSecret);
		OidcLoginRequests.saveProviders(mvc, CLIENT_ID, clientSecret,
				Map.of(KNOWN, knownIssuerUrl, NEW, newIssuerUrl));
		OidcLoginRequests.logInAndExchange(mvc, IDP, KNOWN, "alice", Map.of());
	}

	@AfterEach
	void releaseTheAnswers() {
		IDP.releaseAnswers();
		threads.shutdownNow();
	}

	@Test
	void loginAndCallbackGiveIdpBusyWhile20StartsWaitForTheIdp() throws Exception {
		String answerOfTheIdp = answerOfTheIdp("bob");
		String discoveryUrl = FakeIdp.discoveryUrlOf(newIssuerUrl);
		long earlierReads = requestsTo(discoveryUrl);
		IDP.holdAnswersTo(discoveryUrl);
		List<CompletableFuture<MvcTestResult>> running = inParallel(LOGINS_AT_THE_SAME_TIME, this::startAtTheNewIdp);
		awaitRequestsTo(discoveryUrl, earlierReads + LOGINS_AT_THE_SAME_TIME);
		int requestsOfTheRunningLogins = IDP.requests().size();
		long keptLoginRecords = loginRecords();

		List<CompletableFuture<MvcTestResult>> refused = new ArrayList<>(
				inParallel(WAITING_LOGINS, this::startAtTheNewIdp));
		refused.addAll(inParallel(1, () -> OidcLoginRequests.callback(mvc, answerOfTheIdp)));

		CompletableFuture.anyOf(refused.toArray(CompletableFuture[]::new)).get(AT_ONCE.toSeconds(), TimeUnit.SECONDS);
		assertThat(refused.stream().filter(CompletableFuture::isDone)).as("the requests that did not wait").hasSize(1);
		assertRedirectsToTheIdp(OidcLoginRequests.start(mvc, KNOWN, OidcLoginRequests.newLoginVerifierHash()),
				knownIssuerUrl);
		LoginRequests.logInAsTheDefaultAdmin(mvc);

		for (CompletableFuture<MvcTestResult> request : refused) {
			OidcLoginRequests.assertErrorRedirect(resultOf(request), BUSY);
		}
		assertThat(IDP.requests()).as("the requests to the IdPs").hasSize(requestsOfTheRunningLogins);
		// The answer of the IdP used up its login record, and the start at the known IdP kept a new one.
		assertThat(loginRecords()).as("the login records").isEqualTo(keptLoginRecords);

		IDP.releaseAnswers();
		for (CompletableFuture<MvcTestResult> start : running) {
			assertRedirectsToTheIdp(resultOf(start), newIssuerUrl);
		}
	}

	@Test
	void loginRedirectsToTheIdpWhenACallbackEndsDuringItsWait() throws Exception {
		List<String> answersOfTheIdp = new ArrayList<>();
		for (int number = 1; number <= LOGINS_AT_THE_SAME_TIME; number++) {
			answersOfTheIdp.add(answerOfTheIdp("person-" + number));
		}
		String tokenUrl = FakeIdp.tokenUrlOf(knownIssuerUrl);
		long earlierRequests = requestsTo(tokenUrl);
		IDP.holdAnswersTo(tokenUrl);
		List<CompletableFuture<MvcTestResult>> callbacks = new ArrayList<>();
		for (String answer : answersOfTheIdp) {
			callbacks.addAll(inParallel(1, () -> OidcLoginRequests.callback(mvc, answer)));
		}
		awaitRequestsTo(tokenUrl, earlierRequests + LOGINS_AT_THE_SAME_TIME);

		CompletableFuture<MvcTestResult> start = inParallel(1, this::startAtTheNewIdp).getFirst();
		assertThatThrownBy(() -> start.get(WAITING.toMillis(), TimeUnit.MILLISECONDS))
			.as("the start while 20 callbacks have the places")
			.isInstanceOf(TimeoutException.class);
		IDP.releaseAnswers();

		assertRedirectsToTheIdp(resultOf(start), newIssuerUrl);
		for (CompletableFuture<MvcTestResult> callback : callbacks) {
			OidcLoginRequests.loginCodeOf(resultOf(callback));
		}
	}

	private MvcTestResult startAtTheNewIdp() {
		return OidcLoginRequests.start(mvc, NEW, OidcLoginRequests.newLoginVerifierHash());
	}

	/** The address of the redirect back to core after a login of the person at the known IdP. */
	private String answerOfTheIdp(String subject) {
		return OidcLoginRequests.logInAtTheIdp(mvc, IDP, KNOWN, OidcLoginRequests.newLoginVerifierHash(), subject,
				Map.of());
	}

	private List<CompletableFuture<MvcTestResult>> inParallel(int count, Supplier<MvcTestResult> request) {
		List<CompletableFuture<MvcTestResult>> requests = new ArrayList<>();
		for (int number = 1; number <= count; number++) {
			requests.add(CompletableFuture.supplyAsync(request, threads));
		}
		return requests;
	}

	private static void assertRedirectsToTheIdp(MvcTestResult start, String issuerUrl) {
		assertThat(OidcLoginRequests.locationOf(start)).startsWith(issuerUrl + FakeIdp.AUTHORIZATION_PATH + "?");
	}

	private static void awaitRequestsTo(String url, long count) {
		await().atMost(WAIT)
			.untilAsserted(() -> assertThat(requestsTo(url)).as("the requests to the held address").isEqualTo(count));
	}

	private static long requestsTo(String url) {
		return IDP.requests().stream().filter(URI.create(url)::equals).count();
	}

	private long loginRecords() {
		return mongo.getCollection("oidc_logins").countDocuments();
	}

	private static MvcTestResult resultOf(CompletableFuture<MvcTestResult> request) throws Exception {
		return request.get(WAIT.toSeconds(), TimeUnit.SECONDS);
	}

}
