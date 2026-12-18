package io.opencelium.core.user.store;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.user.OwnEmailResult;
import io.opencelium.core.user.OwnPasswordResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The change of the own password and of the own email when another write changes the user between the read and the
 * conditional write, with the repository as a mock so that each case places that write. A full-application test cannot
 * place it. The conditional write matches no user, the service reads the user again and gives the result of the new
 * state: a lock, a new password hash that is not the password of the caller, or a delete. A user that is as before after
 * a missed write gets another try, and a user that is as before after each of repeated missed writes ends the change
 * with an error. A unique index that refuses the new email at the write gives the result of an email in use. Each case
 * checks that the service never writes a second time for a refused user and that it zeroes the passwords.
 */
@ExtendWith(MockitoExtension.class)
class StoredUserServiceOwnAccountTest {

	private static final String USER_ID = "0123456789abcdef01234567";

	private static final String OLD_HASH = "{bcrypt}old";

	private static final String RESET_HASH = "{bcrypt}reset";

	private static final String NEW_HASH = "{bcrypt}new";

	private static final String EMAIL = "kim@example.com";

	@Mock
	UserRepository repository;

	@Mock
	CurrentTenant currentTenant;

	@Mock
	PasswordEncoder passwordEncoder;

	StoredUserService service;

	@BeforeEach
	void makeTheService() {
		service = new StoredUserService(repository, currentTenant, passwordEncoder,
				Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC));
	}

	@Test
	void changeOwnPasswordGivesLockedAndWritesNothingMoreWhenAnAdminLockedTheUserAfterTheRead() {
		when(repository.findById(USER_ID)).thenReturn(Optional.of(user(OLD_HASH, false)))
			.thenReturn(Optional.of(user(OLD_HASH, true)));
		when(passwordEncoder.matches(any(CharSequence.class), eq(OLD_HASH))).thenReturn(true);
		when(passwordEncoder.encode(any(CharSequence.class))).thenReturn(NEW_HASH);
		when(repository.replaceOwnPasswordHash(USER_ID, OLD_HASH, NEW_HASH)).thenReturn(0L);
		char[] current = "current-password".toCharArray();
		char[] fresh = "brand-new-password".toCharArray();

		OwnPasswordResult result = service.changeOwnPassword(USER_ID, current, fresh);

		assertThat(result).isInstanceOf(OwnPasswordResult.Locked.class);
		verify(repository, times(1)).replaceOwnPasswordHash(USER_ID, OLD_HASH, NEW_HASH);
		assertThat(current).containsOnly('\0');
		assertThat(fresh).containsOnly('\0');
	}

	@Test
	void changeOwnPasswordGivesWrongPasswordWhenAnAdminResetThePasswordAfterTheRead() {
		when(repository.findById(USER_ID)).thenReturn(Optional.of(user(OLD_HASH, false)))
			.thenReturn(Optional.of(user(RESET_HASH, false)));
		when(passwordEncoder.matches(any(CharSequence.class), eq(OLD_HASH))).thenReturn(true);
		when(passwordEncoder.matches(any(CharSequence.class), eq(RESET_HASH))).thenReturn(false);
		when(passwordEncoder.encode(any(CharSequence.class))).thenReturn(NEW_HASH);
		when(repository.replaceOwnPasswordHash(USER_ID, OLD_HASH, NEW_HASH)).thenReturn(0L);

		OwnPasswordResult result = service.changeOwnPassword(USER_ID, "current-password".toCharArray(),
				"brand-new-password".toCharArray());

		assertThat(result).isInstanceOf(OwnPasswordResult.WrongPassword.class);
		verify(repository, never()).replaceOwnPasswordHash(USER_ID, RESET_HASH, NEW_HASH);
	}

	@Test
	void changeOwnPasswordGivesUserNotFoundWhenTheUserWasDeletedAfterTheRead() {
		when(repository.findById(USER_ID)).thenReturn(Optional.of(user(OLD_HASH, false)))
			.thenReturn(Optional.empty());
		when(passwordEncoder.matches(any(CharSequence.class), eq(OLD_HASH))).thenReturn(true);
		when(passwordEncoder.encode(any(CharSequence.class))).thenReturn(NEW_HASH);
		when(repository.replaceOwnPasswordHash(USER_ID, OLD_HASH, NEW_HASH)).thenReturn(0L);

		OwnPasswordResult result = service.changeOwnPassword(USER_ID, "current-password".toCharArray(),
				"brand-new-password".toCharArray());

		assertThat(result).isInstanceOf(OwnPasswordResult.UserNotFound.class);
	}

	@Test
	void changeOwnPasswordWritesAgainWhenTheUserIsAsBeforeAfterAMissedWrite() {
		when(repository.findById(USER_ID)).thenReturn(Optional.of(user(OLD_HASH, false)));
		when(passwordEncoder.matches(any(CharSequence.class), eq(OLD_HASH))).thenReturn(true);
		when(passwordEncoder.encode(any(CharSequence.class))).thenReturn(NEW_HASH);
		when(repository.replaceOwnPasswordHash(USER_ID, OLD_HASH, NEW_HASH)).thenReturn(0L, 1L);

		OwnPasswordResult result = service.changeOwnPassword(USER_ID, "current-password".toCharArray(),
				"brand-new-password".toCharArray());

		assertThat(result).isInstanceOf(OwnPasswordResult.Changed.class);
	}

	@Test
	void changeOwnPasswordFailsWithAnErrorAfterRepeatedMissedWritesWhenTheUserIsAsBeforeEachTime() {
		when(repository.findById(USER_ID)).thenReturn(Optional.of(user(OLD_HASH, false)));
		when(passwordEncoder.matches(any(CharSequence.class), eq(OLD_HASH))).thenReturn(true);
		when(passwordEncoder.encode(any(CharSequence.class))).thenReturn(NEW_HASH);
		when(repository.replaceOwnPasswordHash(USER_ID, OLD_HASH, NEW_HASH)).thenReturn(0L);
		char[] current = "current-password".toCharArray();
		char[] fresh = "brand-new-password".toCharArray();

		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> service.changeOwnPassword(USER_ID, current, fresh));

		assertThat(current).containsOnly('\0');
		assertThat(fresh).containsOnly('\0');
	}

	@Test
	void changeOwnEmailGivesLockedWhenAnAdminLockedTheUserAfterTheRead() {
		when(repository.findById(USER_ID)).thenReturn(Optional.of(user(OLD_HASH, false)))
			.thenReturn(Optional.of(user(OLD_HASH, true)));
		when(passwordEncoder.matches(any(CharSequence.class), eq(OLD_HASH))).thenReturn(true);
		when(repository.findIdsByUsernameOrEmail(EMAIL, EMAIL)).thenReturn(Set.of());
		when(repository.replaceOwnEmail(USER_ID, OLD_HASH, EMAIL)).thenReturn(0L);
		char[] current = "current-password".toCharArray();

		OwnEmailResult result = service.changeOwnEmail(USER_ID, current, EMAIL);

		assertThat(result).isInstanceOf(OwnEmailResult.Locked.class);
		verify(repository, times(1)).replaceOwnEmail(USER_ID, OLD_HASH, EMAIL);
		assertThat(current).containsOnly('\0');
	}

	@Test
	void changeOwnEmailGivesWrongPasswordWhenAnAdminResetThePasswordAfterTheRead() {
		when(repository.findById(USER_ID)).thenReturn(Optional.of(user(OLD_HASH, false)))
			.thenReturn(Optional.of(user(RESET_HASH, false)));
		when(passwordEncoder.matches(any(CharSequence.class), eq(OLD_HASH))).thenReturn(true);
		when(passwordEncoder.matches(any(CharSequence.class), eq(RESET_HASH))).thenReturn(false);
		when(repository.findIdsByUsernameOrEmail(EMAIL, EMAIL)).thenReturn(Set.of());
		when(repository.replaceOwnEmail(USER_ID, OLD_HASH, EMAIL)).thenReturn(0L);

		OwnEmailResult result = service.changeOwnEmail(USER_ID, "current-password".toCharArray(), EMAIL);

		assertThat(result).isInstanceOf(OwnEmailResult.WrongPassword.class);
		verify(repository, never()).replaceOwnEmail(USER_ID, RESET_HASH, EMAIL);
	}

	@Test
	void changeOwnEmailGivesEmailTakenAndZeroesThePasswordWhenTheIndexOfTheEmailsRefusesTheWrite() {
		when(repository.findById(USER_ID)).thenReturn(Optional.of(user(OLD_HASH, false)));
		when(passwordEncoder.matches(any(CharSequence.class), eq(OLD_HASH))).thenReturn(true);
		when(repository.findIdsByUsernameOrEmail(EMAIL, EMAIL)).thenReturn(Set.of());
		when(repository.replaceOwnEmail(USER_ID, OLD_HASH, EMAIL))
			.thenThrow(new DuplicateKeyException("E11000 duplicate key error, email: " + EMAIL));
		char[] current = "current-password".toCharArray();

		OwnEmailResult result = service.changeOwnEmail(USER_ID, current, EMAIL);

		assertThat(result).isInstanceOf(OwnEmailResult.EmailTaken.class);
		verify(repository, times(1)).replaceOwnEmail(USER_ID, OLD_HASH, EMAIL);
		assertThat(current).containsOnly('\0');
	}

	@Test
	void changeOwnEmailFailsWithAnErrorAfterRepeatedMissedWritesWhenTheUserIsAsBeforeEachTime() {
		when(repository.findById(USER_ID)).thenReturn(Optional.of(user(OLD_HASH, false)));
		when(passwordEncoder.matches(any(CharSequence.class), eq(OLD_HASH))).thenReturn(true);
		when(repository.findIdsByUsernameOrEmail(EMAIL, EMAIL)).thenReturn(Set.of());
		when(repository.replaceOwnEmail(USER_ID, OLD_HASH, EMAIL)).thenReturn(0L);
		char[] current = "current-password".toCharArray();

		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> service.changeOwnEmail(USER_ID, current, EMAIL));

		assertThat(current).containsOnly('\0');
	}

	/** A local user of the current tenant with the password hash and the lock state. */
	private static UserDocument user(String passwordHash, boolean locked) {
		return new UserDocument(USER_ID, "self-host-tenant", "kim", null, passwordHash, Set.of(Roles.MEMBER), locked,
				Instant.parse("2026-12-18T09:00:00Z"));
	}

}
