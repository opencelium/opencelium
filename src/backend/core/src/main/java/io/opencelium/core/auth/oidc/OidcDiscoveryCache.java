package io.opencelium.core.auth.oidc;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** The start of a login is open to each caller: without the cache, each request to it would call the IdP. */
final class OidcDiscoveryCache {

	private static final Duration LIFE = Duration.ofMinutes(5);

	/** Short, so that core soon uses an IdP that is back. */
	private static final Duration LIFE_OF_A_FAILURE = Duration.ofSeconds(10);

	private final OidcDiscovery discovery;

	private final Clock clock;

	private final Map<String, Kept> kept = new ConcurrentHashMap<>();

	OidcDiscoveryCache(OidcDiscovery discovery, Clock clock) {
		this.discovery = discovery;
		this.clock = clock;
	}

	/**
	 * Never calls the IdP. When the result is empty, {@link #discover} waits for the IdP, so the caller needs a place
	 * of {@code LoginPlaces} first. A kept failure is an exception and not an empty result.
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

	/** Another read of the same time can have got the document: the failure does not replace it. */
	private void keepTheFailure(String issuerUrl) {
		Instant now = clock.instant();
		removeTheOldEntries(now);
		kept.merge(issuerUrl, new Failure(now, now.plus(LIFE_OF_A_FAILURE)),
				(current, failure) -> current instanceof Document ? current : failure);
	}

	private void removeTheOldEntries(Instant now) {
		kept.values().removeIf(old -> !old.isFreshAt(now));
	}

	private sealed interface Kept {

		Instant start();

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
