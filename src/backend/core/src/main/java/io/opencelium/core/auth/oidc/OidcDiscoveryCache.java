package io.opencelium.core.auth.oidc;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps the discovery document of an issuer URL for 5 minutes from the time that core read it, so that the open login
 * endpoint does not call the IdP for each request. A use does not extend the life of a document, so a change at the
 * IdP shows within that time. A call that finds no fresh document reads it again. A failed read is kept too, for
 * 10 seconds from its end, so that the logins of that time get their error at once. This time is short, so that core soon
 * uses an IdP that is back.
 * <p>
 * The cache has 1 entry for each issuer URL that a caller asked for in the last 5 minutes: an entry that is too old
 * goes when the result of the next read is kept. The callers take the issuer URLs from the setting of the OIDC providers, so
 * their number has no way to grow without a change by an installation admin.
 */
final class OidcDiscoveryCache {

	private static final Duration LIFE = Duration.ofMinutes(5);

	private static final Duration LIFE_OF_A_FAILURE = Duration.ofSeconds(10);

	private final OidcDiscovery discovery;

	private final Clock clock;

	private final Map<String, Kept> kept = new ConcurrentHashMap<>();

	/**
	 * @param discovery reads the discovery document of an issuer URL
	 * @param clock     gives the time of a read and the age of a kept document
	 */
	OidcDiscoveryCache(OidcDiscovery discovery, Clock clock) {
		this.discovery = discovery;
		this.clock = clock;
	}

	/**
	 * Never calls the IdP, so a caller learns here if {@link #discover} must wait for the IdP.
	 *
	 * @param providerId the provider ID, for the message of an error
	 * @param issuerUrl  the issuer URL of the OIDC provider
	 * @return the kept discovery document when it is younger than 5 minutes, else nothing
	 * @throws NoDiscoveryDocumentException when a read of the document failed less than 10 seconds ago
	 */
	Optional<OidcDiscoveryDocument> kept(String providerId, String issuerUrl) {
		Kept found = kept.get(issuerUrl);
		if (found == null || !found.isFreshAt(clock.instant())) {
			return Optional.empty();
		}
		return switch (found) {
			case Document document -> Optional.of(document.document());
			case Failure _ -> throw new NoDiscoveryDocumentException(providerId,
					"a read of the document failed less than " + LIFE_OF_A_FAILURE.toSeconds() + " seconds ago");
		};
	}

	/**
	 * @param providerId the provider ID, for the message of an error
	 * @param issuerUrl  the issuer URL of the OIDC provider
	 * @return the kept discovery document when it is younger than 5 minutes, else a document that was just read
	 * @throws NoDiscoveryDocumentException when a read of the document failed less than 10 seconds ago, or when the
	 *                                      document must be read, and the issuer URL has no HTTPS or the IdP gives no
	 *                                      discovery document of the issuer URL within the limits of a call
	 */
	OidcDiscoveryDocument discover(String providerId, String issuerUrl) {
		return kept(providerId, issuerUrl).orElseGet(() -> read(providerId, issuerUrl));
	}

	private OidcDiscoveryDocument read(String providerId, String issuerUrl) {
		Instant start = clock.instant();
		OidcDiscoveryDocument document;
		try {
			document = discovery.discover(providerId, issuerUrl);
		}
		catch (NoDiscoveryDocumentException ex) {
			keepTheFailure(issuerUrl);
			throw ex;
		}
		// The time after the read: during a slow read, another issuer URL can have got a new entry.
		removeTheOldEntries(clock.instant());
		kept.put(issuerUrl, new Document(document, start, start.plus(LIFE)));
		return document;
	}

	/** Another read of the same time can have got the document: the failure does not replace a fresh document. */
	private void keepTheFailure(String issuerUrl) {
		Instant now = clock.instant();
		removeTheOldEntries(now);
		kept.merge(issuerUrl, new Failure(now, now.plus(LIFE_OF_A_FAILURE)),
				(current, failure) -> current instanceof Document ? current : failure);
	}

	private void removeTheOldEntries(Instant now) {
		kept.values().removeIf(old -> !old.isFreshAt(now));
	}

	/** The result of a read of the discovery document of 1 issuer URL. */
	private sealed interface Kept {

		Instant start();

		/** The first instant at which core reads the document again. */
		Instant end();

		/** A time before the start means that the clock of the machine went back: the end is no measure then. */
		default boolean isFreshAt(Instant time) {
			return !time.isBefore(start()) && time.isBefore(end());
		}

	}

	private record Document(OidcDiscoveryDocument document, Instant start, Instant end) implements Kept {

	}

	private record Failure(Instant start, Instant end) implements Kept {

	}

}
