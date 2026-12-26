package io.opencelium.core.auth.oidc;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OidcLoginRequests;
import io.opencelium.core.testsupport.fake.FakeIdp;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A new OIDC login starts also above the limit of the login records. Core then removes the login record of the oldest
 * login: the person of that login gets the error code {@code login-expired} after the login at the IdP, and each other
 * person logs in. The application of this test keeps the login records of 2 logins.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class OidcLoginRecordLimitTest {

	private static final int LIMIT = 2;

	private static final String PROVIDER_ID = "kc";

	private static final String CLIENT_ID = "core";

	private static final String ISSUER_URL = "https://idp.example.com/realms/oc";

	private static final FakeIdp IDP = new FakeIdp();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OidcLoginRecordLimitTest.class, () -> dataDir);
	}

	@TestBean(name = FakeIdp.BEAN_NAME, methodName = "fakeIdp")
	ClientHttpRequestFactory oidcRequestFactory;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	static ClientHttpRequestFactory fakeIdp() {
		return IDP;
	}

	@BeforeEach
	void saveTheOidcProvider() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.getCollection("oidc_logins").deleteMany(new Document());
		IDP.reset();
		IDP.serveDiscoveryDocument(ISSUER_URL);
		String clientSecret = UUID.randomUUID().toString();
		IDP.registerClient(CLIENT_ID, clientSecret);
		OidcLoginRequests.saveProviders(mvc, CLIENT_ID, clientSecret, Map.of(PROVIDER_ID, ISSUER_URL));
	}

	@Test
	void callbackGivesLoginExpiredOnlyToTheOldestLoginWhenMoreLoginsStartedThanCoreKeeps() {
		String answerForAlice = startAndLogInAtTheIdp("alice");
		String answerForBob = startAndLogInAtTheIdp("bob");
		String answerForCarol = startAndLogInAtTheIdp("carol");

		assertThat(loginRecords()).as("the login records").isEqualTo(LIMIT);
		OidcLoginRequests.assertErrorRedirect(OidcLoginRequests.callback(mvc, answerForAlice), "login-expired");
		OidcLoginRequests.loginCodeOf(OidcLoginRequests.callback(mvc, answerForBob));
		OidcLoginRequests.loginCodeOf(OidcLoginRequests.callback(mvc, answerForCarol));
	}

	@Test
	void callbackGivesALoginCodeToEachOpenLoginWhenTheOldestLoginHasItsAnswerAlready() {
		OidcLoginRequests.loginCodeOf(OidcLoginRequests.callback(mvc, startAndLogInAtTheIdp("alice")));

		List<String> answers = List.of(startAndLogInAtTheIdp("bob"), startAndLogInAtTheIdp("carol"));

		assertThat(loginRecords()).as("the login records").isEqualTo(LIMIT);
		for (String answer : answers) {
			OidcLoginRequests.loginCodeOf(OidcLoginRequests.callback(mvc, answer));
		}
	}

	/** Core must redirect the browser to the IdP; the person then logs in there. */
	private String startAndLogInAtTheIdp(String subject) {
		return OidcLoginRequests.logInAtTheIdp(mvc, IDP, PROVIDER_ID, OidcLoginRequests.newLoginVerifierHash(), subject,
				Map.of());
	}

	private long loginRecords() {
		return mongo.getCollection("oidc_logins").countDocuments();
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class SmallLimit {

		@Bean
		@Primary
		OidcStartedLogins startedLoginsWithASmallLimit(OidcLoginRepository logins, Clock clock) {
			return new OidcStartedLogins(logins, clock, LIMIT);
		}

	}

}
