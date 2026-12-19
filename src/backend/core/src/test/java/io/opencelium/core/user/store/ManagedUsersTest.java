package io.opencelium.core.user.store;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.CurrentTenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The make of an OpenCelium user by an admin when the unique indexes of the users refuse the new user, because another
 * make took the username or the email after the check. The make then checks again and reports the value that the other
 * user has, so that no caller sees the error of the index, which holds the value. The repository is a mock: the case
 * that a check finds nothing and the index refuses the user needs a second make between the check and the write, which
 * a full-application test cannot place.
 */
@ExtendWith(MockitoExtension.class)
class ManagedUsersTest {

	private static final String USERNAME = "kim";

	private static final String EMAIL = "kim@example.com";

	private static final NewUser NEW_USER = new NewUser(USERNAME, EMAIL, Set.of(Roles.MEMBER), "{bcrypt}hash");

	@Mock
	UserRepository repository;

	@Mock
	CurrentTenant currentTenant;

	ManagedUsers managedUsers;

	@BeforeEach
	void makeTheManagedUsers() {
		managedUsers = new ManagedUsers(repository, currentTenant,
				Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC), List.of());
		lenient().when(currentTenant.get()).thenReturn(TenantId.SELF_HOST);
	}

	@Test
	void makeReportsUsernameTakenWhenTheIndexRefusesTheUserAndTheSecondCheckFindsTheUsername() {
		when(repository.findIdsByUsernameOrEmail(USERNAME, USERNAME)).thenReturn(Set.of())
			.thenReturn(Set.of("other-user"));
		when(repository.findIdsByUsernameOrEmail(EMAIL, EMAIL)).thenReturn(Set.of());
		when(repository.insert(any())).thenThrow(new DuplicateKeyException("the index refused the username"));

		UserMakeResult result = managedUsers.make(NEW_USER);

		assertThat(result).isInstanceOf(UserMakeResult.UsernameTaken.class);
		verify(repository, times(1)).insert(any());
	}

	@Test
	void makeReportsEmailTakenWhenTheIndexRefusesTheUserAndTheSecondCheckFindsTheEmail() {
		when(repository.findIdsByUsernameOrEmail(USERNAME, USERNAME)).thenReturn(Set.of());
		when(repository.findIdsByUsernameOrEmail(EMAIL, EMAIL)).thenReturn(Set.of())
			.thenReturn(Set.of("other-user"));
		when(repository.insert(any())).thenThrow(new DuplicateKeyException("the index refused the email"));

		UserMakeResult result = managedUsers.make(NEW_USER);

		assertThat(result).isInstanceOf(UserMakeResult.EmailTaken.class);
		verify(repository, times(1)).insert(any());
	}

	@Test
	void makeThrowsIllegalStateExceptionWithoutTheValuesWhenTheIndexRefusesTheUserAndTheChecksFindNothing() {
		when(repository.findIdsByUsernameOrEmail(USERNAME, USERNAME)).thenReturn(Set.of());
		when(repository.findIdsByUsernameOrEmail(EMAIL, EMAIL)).thenReturn(Set.of());
		when(repository.insert(any())).thenThrow(new DuplicateKeyException("dup key " + USERNAME + " " + EMAIL));

		assertThatThrownBy(() -> managedUsers.make(NEW_USER)).isExactlyInstanceOf(IllegalStateException.class)
			.message()
			.doesNotContain(USERNAME, EMAIL);
		verify(repository, times(3)).insert(any());
	}

	@Test
	void makeWritesNothingWhenTheUsernameIsInUse() {
		when(repository.findIdsByUsernameOrEmail(USERNAME, USERNAME)).thenReturn(Set.of("other-user"));

		UserMakeResult result = managedUsers.make(NEW_USER);

		assertThat(result).isInstanceOf(UserMakeResult.UsernameTaken.class);
		verify(repository, never()).insert(any());
	}

}
