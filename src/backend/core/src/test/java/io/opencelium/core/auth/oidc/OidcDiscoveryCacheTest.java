package io.opencelium.core.auth.oidc;

import java.net.ConnectException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.springframework.http.client.ClientHttpRequestFactory;

import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.fake.FakeIdp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The cache keeps a failed read of a discovery document for 10 seconds from the end of the read. The failure belongs to
 * its issuer URL, and it does not replace a document that another read of the same time got.
 */
class OidcDiscoveryCacheTest {

	private static final String ISSUER_URL = "https://idp.example.com/realms/oc";

	private static final String OTHER_ISSUER_URL = "https://other-idp.example.com/realms/oc";

	/** The longest time of a read. */
	private static final Duration SLOW_READ = Duration.ofSeconds(10);

	private final MutableClock clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));

	private final FakeIdp idp = new FakeIdp(clock);

	@Test
	void discoverKeepsAFailureFor10SecondsAfterTheEndOfASlowRead() {
		OidcDiscoveryCache cache = cache((address, method) -> {
			clock.advance(SLOW_READ);
			return idp.createRequest(address, method);
		});
		assertFails(cache, "kc", ISSUER_URL);
		idp.serveDiscoveryDocument(ISSUER_URL);

		clock.advance(Duration.ofSeconds(9));
		assertFails(cache, "kc", ISSUER_URL);
		assertThat(idp.requests()).as("the reads 9 seconds after the failure").hasSize(1);

		clock.advance(Duration.ofSeconds(1));
		assertThat(cache.discover("kc", ISSUER_URL).issuer()).isEqualTo(ISSUER_URL);
	}

	@Test
	void discoverReadsTheDocumentAgainWhenTheClockGoesBackAfterAFailure() {
		OidcDiscoveryCache cache = cache(idp);
		assertFails(cache, "kc", ISSUER_URL);
		idp.serveDiscoveryDocument(ISSUER_URL);

		clock.advance(Duration.ofHours(-1));

		assertThat(cache.discover("kc", ISSUER_URL).issuer()).isEqualTo(ISSUER_URL);
	}

	@Test
	void discoverReadsTheDocumentOfAnotherIssuerUrlWhenAReadFailed() {
		OidcDiscoveryCache cache = cache(idp);
		idp.serveDiscoveryDocument(OTHER_ISSUER_URL);
		assertFails(cache, "kc", ISSUER_URL);

		assertThat(cache.discover("other", OTHER_ISSUER_URL).issuer()).isEqualTo(OTHER_ISSUER_URL);
	}

	@Test
	void discoverKeepsAFailureWhenASlowerReadOfAnotherIssuerUrlSucceedsAfterIt() {
		idp.serveDiscoveryDocument(OTHER_ISSUER_URL);
		OidcDiscoveryCache[] cache = new OidcDiscoveryCache[1];
		cache[0] = cache((address, method) -> {
			if (address.toString().startsWith(OTHER_ISSUER_URL)) {
				clock.advance(Duration.ofSeconds(1));
				assertFails(cache[0], "kc", ISSUER_URL);
			}
			return idp.createRequest(address, method);
		});
		cache[0].discover("other", OTHER_ISSUER_URL);

		assertFails(cache[0], "kc", ISSUER_URL);

		assertThat(idp.requests()).as("1 read of each issuer URL").hasSize(2);
	}

	/** 2 OIDC providers can have the same issuer URL. */
	@Test
	void discoverNamesTheOidcProviderOfTheCallWhenTheFailureIsKept() {
		OidcDiscoveryCache cache = cache(idp);
		assertFails(cache, "kc", ISSUER_URL);

		assertFails(cache, "second", ISSUER_URL);

		assertThat(idp.requests()).as("the reads").hasSize(1);
	}

	@Test
	void discoverKeepsTheDocumentOfAnotherReadWhenAReadOfTheSameTimeFails() {
		idp.serveDiscoveryDocument(ISSUER_URL);
		AtomicBoolean first = new AtomicBoolean(true);
		OidcDiscoveryCache[] cache = new OidcDiscoveryCache[1];
		cache[0] = cache((address, method) -> {
			if (first.getAndSet(false)) {
				cache[0].discover("kc", ISSUER_URL);
				throw new ConnectException("The connection of the first read ended.");
			}
			return idp.createRequest(address, method);
		});
		assertFails(cache[0], "kc", ISSUER_URL);

		assertThat(cache[0].discover("kc", ISSUER_URL).issuer()).isEqualTo(ISSUER_URL);
		assertThat(idp.requests()).as("the reads that got an answer").hasSize(1);
	}

	private OidcDiscoveryCache cache(ClientHttpRequestFactory requestFactory) {
		return new OidcDiscoveryCache(new OidcDiscovery(requestFactory), clock);
	}

	private static void assertFails(OidcDiscoveryCache cache, String providerId, String issuerUrl) {
		assertThatExceptionOfType(NoDiscoveryDocumentException.class)
			.isThrownBy(() -> cache.discover(providerId, issuerUrl))
			.withMessageContaining("The OIDC provider " + providerId + " ");
	}

}
