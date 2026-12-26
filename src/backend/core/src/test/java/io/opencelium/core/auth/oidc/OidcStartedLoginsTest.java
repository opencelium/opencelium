package io.opencelium.core.auth.oidc;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.MutableClock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

/**
 * Core keeps the login records of a limited number of started OIDC logins. Each new login is kept, and above the limit
 * the record of the oldest login goes. A login counts for the 10 minutes until its end, because the database removes its
 * record then.
 */
@Timeout(30)
class OidcStartedLoginsTest {

	private static final int LOGINS_OF_THE_APPLICATION = 100_000;

	private static final Duration LIFE = Duration.ofMinutes(10);

	private final MutableClock clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));

	/** The IDs of the inserted login records, in the order of the inserts. */
	private final List<String> inserted = Collections.synchronizedList(new ArrayList<>());

	/** The IDs of the deleted login records, in the order of the deletes. */
	private final List<String> deleted = Collections.synchronizedList(new ArrayList<>());

	/** Records no calls, so that the case with the limit of the application stays small. */
	private final OidcLoginRepository repository = mock(OidcLoginRepository.class, withSettings().stubOnly());

	@BeforeEach
	void recordTheInsertsAndTheDeletes() {
		given(repository.insert(any())).willAnswer(call -> {
			String id = idOf(call.<OidcLoginRecord>getArgument(0).state());
			inserted.add(id);
			return id;
		});
		willAnswer(call -> {
			deleted.add(call.getArgument(0));
			return null;
		}).given(repository).delete(anyString());
	}

	@Test
	void keepDeletesTheOldestLoginRecordOnlyWhenMoreThan100000LoginsStarted() {
		OidcStartedLogins logins = new OidcStartedLogins(repository, clock);

		for (int number = 1; number <= LOGINS_OF_THE_APPLICATION; number++) {
			logins.keep(login("login-" + number));
		}
		assertThat(deleted).as("the deleted login records of 100,000 logins").isEmpty();

		logins.keep(login("the next login"));
		assertThat(inserted).last().isEqualTo(idOf("the next login"));
		assertThat(deleted).containsExactly(idOf("login-1"));
	}

	@Test
	void keepDeletesOneLoginRecordFromTheOldestOnForEachLoginAboveTheLimit() {
		OidcStartedLogins logins = new OidcStartedLogins(repository, clock, 2);

		for (String state : List.of("first", "second", "third", "fourth")) {
			logins.keep(login(state));
		}

		assertThat(inserted).containsExactly(idOf("first"), idOf("second"), idOf("third"), idOf("fourth"));
		assertThat(deleted).containsExactly(idOf("first"), idOf("second"));
	}

	@Test
	void keepCountsALoginUntilItsEndWhenAnotherLoginStarts() {
		OidcStartedLogins logins = new OidcStartedLogins(repository, clock, 2);
		logins.keep(login("first"));
		clock.advance(Duration.ofMinutes(1));
		logins.keep(login("second"));

		clock.advance(LIFE.minusMinutes(1));
		logins.keep(login("third"));
		assertThat(deleted).as("the deleted login records at the end of the first login").isEmpty();

		logins.keep(login("fourth"));
		assertThat(deleted).as("the deleted login records before the end of the second login")
			.containsExactly(idOf("second"));
	}

	@Test
	void keepDeletesEachLoginRecordOnceWhenLoginsStartAtTheSameTime() throws Exception {
		int limit = 10;
		int count = 500;
		OidcStartedLogins logins = new OidcStartedLogins(repository, clock, limit);

		try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
			List<Future<?>> starts = new ArrayList<>();
			for (int start = 1; start <= count; start++) {
				OidcLoginRecord login = login("login-" + start);
				starts.add(threads.submit(() -> logins.keep(login)));
			}
			for (Future<?> start : starts) {
				start.get();
			}
		}

		assertThat(inserted).hasSize(count);
		assertThat(deleted).hasSize(count - limit).doesNotHaveDuplicates();
	}

	/** The ID that the database gives the login record: not a value that the login record has before. */
	private static String idOf(String state) {
		return "id of " + state;
	}

	private OidcLoginRecord login(String state) {
		return new OidcLoginRecord(null, TenantId.SELF_HOST.value(), "kc", state, "nonce", "verifier", "hash",
				clock.instant().plus(LIFE));
	}

}
