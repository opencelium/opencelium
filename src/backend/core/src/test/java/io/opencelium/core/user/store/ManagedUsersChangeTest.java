package io.opencelium.core.user.store;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.OngoingStubbing;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DuplicateKeyException;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.CurrentTenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The change of an OpenCelium user by an admin, with the repository as a mock, so that each case sets the answer of
 * each step of the change. 3 cases need a write between 2 steps, which a full-application test cannot place: the unique
 * index of the emails refuses the new email after the check found it free, and the undo of the last admin rule meets an
 * index that refuses the old email, or a user that another write changed since. The 4th case, a change with an email for a user
 * ID that no user has, is no such case; a full-application test can place it too. Here it checks that the
 * change reaches no write.
 */
@ExtendWith({ MockitoExtension.class, OutputCaptureExtension.class })
class ManagedUsersChangeTest {

	private static final String USER_ID = "0123456789abcdef01234567";

	private static final String OLD_EMAIL = "old@example.com";

	private static final String EMAIL = "kim@example.com";

	private static final String OTHER_EMAIL = "other@example.com";

	private static final UserChange EMAIL_CHANGE = new UserChange(true, EMAIL, null, null);

	/** The change of the last admin that the rule refuses: a new email and a lock. */
	private static final UserChange EMAIL_AND_LOCK = new UserChange(true, EMAIL, null, true);

	private static final UserChange LOCK = new UserChange(false, null, null, true);

	@Mock
	UserRepository repository;

	@Mock
	CurrentTenant currentTenant;

	ManagedUsers managedUsers;

	@BeforeEach
	void makeTheManagedUsers() {
		managedUsers = new ManagedUsers(repository, currentTenant,
				Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC), List.of());
	}

	@Test
	void changeReportsEmailTakenWithoutTheErrorOfTheIndexWhenTheIndexRefusesTheEmailAfterTheCheck() {
		when(repository.findById(USER_ID)).thenReturn(Optional.of(lastAdminBefore()));
		when(repository.findIdsByUsernameOrEmail(EMAIL, EMAIL)).thenReturn(Set.of());
		when(repository.changeFields(USER_ID, EMAIL_CHANGE)).thenThrow(new DuplicateKeyException("dup key " + EMAIL));

		UserChangeResult result = managedUsers.change(USER_ID, EMAIL_CHANGE);

		assertThat(result).isInstanceOf(UserChangeResult.EmailTaken.class);
	}

	@Test
	void changeReportsNotFoundAndWritesNothingWhenTheChangeHasAnEmailAndNoUserHasTheId() {
		when(repository.findById(USER_ID)).thenReturn(Optional.empty());

		UserChangeResult result = managedUsers.change(USER_ID, EMAIL_CHANGE);

		assertThat(result).isInstanceOf(UserChangeResult.NotFound.class);
		verify(repository, never()).changeFields(any(), any());
	}

	@Test
	void changeUndoesTheLockWithoutTheEmailWhenTheIndexRefusesTheOldEmailInTheUndo(CapturedOutput output) {
		givenTheReadsOfTheUser(lastAdminBefore());
		givenTheLastAdminRuleRefusesTheChange();
		when(repository.restoreFieldsIfUnchanged(USER_ID, EMAIL_AND_LOCK, lastAdminBefore()))
			.thenThrow(new DuplicateKeyException("dup key " + OLD_EMAIL));
		when(repository.restoreFieldsIfUnchanged(USER_ID, LOCK, lastAdminBefore())).thenReturn(1L);

		UserChangeResult result = managedUsers.change(USER_ID, EMAIL_AND_LOCK);

		assertThat(result).isInstanceOf(UserChangeResult.LastAdmin.class);
		verify(repository, times(2)).restoreFieldsIfUnchanged(any(), any(), any());
		assertThat(warningLines(output)).singleElement()
			.satisfies(line -> assertThat(line).contains(USER_ID, "undid the change in part")
				.doesNotContain(OLD_EMAIL, EMAIL, OTHER_EMAIL));
	}

	@Test
	void changeUndoesTheLockWhenTheUndoMatchesNoUserAndTheReadShowsAnotherEmailAndTheLockOfTheChange() {
		givenTheReadsOfTheUser(lastAdminBefore(), lockedAdminWithEmail(OTHER_EMAIL));
		givenTheLastAdminRuleRefusesTheChange();
		when(repository.restoreFieldsIfUnchanged(USER_ID, EMAIL_AND_LOCK, lastAdminBefore())).thenReturn(0L);
		when(repository.restoreFieldsIfUnchanged(USER_ID, LOCK, lastAdminBefore())).thenReturn(1L);

		UserChangeResult result = managedUsers.change(USER_ID, EMAIL_AND_LOCK);

		assertThat(result).isInstanceOf(UserChangeResult.LastAdmin.class);
		verify(repository, times(2)).restoreFieldsIfUnchanged(any(), any(), any());
	}

	@Test
	void changeStopsTheUndoAfterThreeAttemptsAndSaysSoInTheWarningWhenTheUndoMatchesNoUserEachTime(
			CapturedOutput output) {
		givenTheReadsOfTheUser(lastAdminBefore(), lockedAdminWithEmail(EMAIL));
		givenTheLastAdminRuleRefusesTheChange();
		when(repository.restoreFieldsIfUnchanged(any(), any(), any())).thenReturn(0L);

		UserChangeResult result = managedUsers.change(USER_ID, EMAIL_AND_LOCK);

		assertThat(result).isInstanceOf(UserChangeResult.LastAdmin.class);
		verify(repository, times(3)).restoreFieldsIfUnchanged(any(), any(), any());
		assertThat(warningLines(output)).singleElement()
			.satisfies(line -> assertThat(line).contains(USER_ID, "did not undo the change")
				.doesNotContain(OLD_EMAIL, EMAIL, OTHER_EMAIL));
	}

	/** The last admin of the tenant before a change: unlocked, with the role ADMIN and the old email. */
	private static UserDocument lastAdminBefore() {
		return new UserDocument(USER_ID, "self-host-tenant", "ada", OLD_EMAIL, null, Set.of(Roles.ADMIN), false,
				Instant.parse("2026-12-01T10:00:00Z"));
	}

	/** The admin as another write left it after the change: locked, with the role ADMIN and the email. */
	private static UserDocument lockedAdminWithEmail(String email) {
		return new UserDocument(USER_ID, "self-host-tenant", "ada", email, null, Set.of(Roles.ADMIN), true,
				Instant.parse("2026-12-01T10:00:00Z"));
	}

	/** The reads of the user by its ID, in their order; the last one answers each later read too. */
	private void givenTheReadsOfTheUser(UserDocument first, UserDocument... later) {
		OngoingStubbing<Optional<UserDocument>> reads = when(repository.findById(USER_ID))
			.thenReturn(Optional.of(first));
		for (UserDocument user : later) {
			reads = reads.thenReturn(Optional.of(user));
		}
	}

	/** The store wrote the lock and the new email of the last admin, and then counted no unlocked admin. */
	private void givenTheLastAdminRuleRefusesTheChange() {
		when(repository.findIdsByUsernameOrEmail(EMAIL, EMAIL)).thenReturn(Set.of());
		when(repository.changeFields(USER_ID, EMAIL_AND_LOCK)).thenReturn(Optional.of(lastAdminBefore()));
		when(repository.countUnlockedWithRole(Roles.ADMIN)).thenReturn(0L);
	}

	private static List<String> warningLines(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains(" WARN ")).toList();
	}

}
