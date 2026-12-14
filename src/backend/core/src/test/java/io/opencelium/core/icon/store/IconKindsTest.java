package io.opencelium.core.icon.store;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.icon.IconAccess;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.IconOperation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The fixed list of the kinds of subject selects the access implementation of a kind by the name of the kind in the
 * path: {@code users} gives the access of the OpenCelium users, and a name that is no kind gives nothing, which the
 * endpoint answers with 404. Each kind needs exactly 1 access implementation: a kind without one, or with 2, stops the
 * start with a message that names the kind. Each test gives the list 1 access implementation for each other kind, so
 * that the case of the kind of the test is the only problem of the list.
 */
class IconKindsTest {

	@Test
	void accessOfGivesTheAccessOfTheUsersWhenThePathNamesUsers() {
		List<IconAccess> accesses = oneAccessForEachKind();
		IconAccess users = accesses.get(IconKind.USERS.ordinal());

		IconKinds kinds = new IconKinds(accesses);

		assertThat(kinds.accessOf("users")).containsSame(users);
	}

	@ParameterizedTest
	@ValueSource(strings = { "workflows", "user", "me" })
	void accessOfGivesNothingWhenThePathNamesNoKind(String pathSegment) {
		IconKinds kinds = new IconKinds(oneAccessForEachKind());

		assertThat(kinds.accessOf(pathSegment)).isEmpty();
	}

	@Test
	void constructorStopsTheStartWithTheKindWhenTheKindHasNoAccess() {
		List<IconAccess> withoutUsers = new ArrayList<>(oneAccessForEachKind());
		withoutUsers.remove(IconKind.USERS.ordinal());

		assertThatThrownBy(() -> new IconKinds(withoutUsers)).isExactlyInstanceOf(IllegalStateException.class)
			.satisfies(stop -> assertThat(stop.getMessage()).as("the message").containsIgnoringCase("users"));
	}

	@Test
	void constructorStopsTheStartWithTheKindWhenTheKindHasTwoAccesses() {
		List<IconAccess> withTwoForUsers = new ArrayList<>(oneAccessForEachKind());
		withTwoForUsers.add(new FakeAccess(IconKind.USERS));

		assertThatThrownBy(() -> new IconKinds(withTwoForUsers)).isExactlyInstanceOf(IllegalStateException.class)
			.satisfies(stop -> assertThat(stop.getMessage()).as("the message").containsIgnoringCase("users"));
	}

	/** @return 1 access implementation for each kind, in the order of the kinds */
	private static List<IconAccess> oneAccessForEachKind() {
		return Arrays.stream(IconKind.values()).<IconAccess>map(FakeAccess::new).toList();
	}

	/** An access implementation of a kind that knows no subject. */
	private record FakeAccess(IconKind kind) implements IconAccess {

		@Override
		public Optional<String> subjectOf(String userId, String id, IconOperation operation) {
			return Optional.empty();
		}

	}

}
