package io.opencelium.core.authz;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.config.DeploymentMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The lock state of the sender of a run, here {@value #ANNA}, at the turn of the run.
 * <ul>
 * <li>The sender counts as locked when the database holds it as locked, also with the role {@code ADMIN}. It also counts as
 * locked when the database holds no such OpenCelium user: the contract of the stored senders gives nothing for a deleted
 * OpenCelium user and for one with a delete mark.</li>
 * <li>In the cloud mode, core knows no lock, also for a sender that the database does not hold.</li>
 * </ul>
 * The stored senders are a fake of the contract that holds 1 OpenCelium user or none. No test has a login, as at a turn.
 */
class RunSenderTest {

	private static final String ANNA = "user-anna";

	@ParameterizedTest(name = "{0}")
	@MethodSource("lockedSenders")
	void isSenderLockedGivesTrueWhenTheDatabaseHoldsTheSenderAsLockedOrNotAtAll(String description,
			StoredSenders senders) {
		assertThat(isLocked(DeploymentMode.SELF_HOST, senders)).as(description).isTrue();
	}

	static Stream<Arguments> lockedSenders() {
		return Stream.of(arguments("a locked member", onlyAnna(true, Roles.MEMBER)),
				arguments("a locked admin", onlyAnna(true, Roles.ADMIN)),
				arguments("a deleted OpenCelium user", noUser()));
	}

	@Test
	void isSenderLockedGivesFalseWhenTheStoredSenderIsNotLocked() {
		assertThat(isLocked(DeploymentMode.SELF_HOST, onlyAnna(false, Roles.MEMBER))).as("a member").isFalse();
		assertThat(isLocked(DeploymentMode.SELF_HOST, onlyAnna(false, Roles.ADMIN))).as("an admin").isFalse();
	}

	@Test
	void isSenderLockedGivesFalseWhenTheModeIsCloudAndTheStoredSenderIsLocked() {
		assertThat(isLocked(DeploymentMode.CLOUD, onlyAnna(true, Roles.MEMBER))).isFalse();
	}

	@Test
	void isSenderLockedGivesFalseWhenTheModeIsCloudAndTheDatabaseDoesNotHoldTheSender() {
		assertThat(isLocked(DeploymentMode.CLOUD, noUser())).isFalse();
	}

	private static boolean isLocked(DeploymentMode mode, StoredSenders senders) {
		return ResourceAccessFixture.of(mode, senders).isSenderLocked(ANNA);
	}

	private static StoredSenders onlyAnna(boolean locked, String role) {
		StoredSender anna = new StoredSender(locked, Set.of(role));
		return userId -> ANNA.equals(userId) ? Optional.of(anna) : Optional.empty();
	}

	private static StoredSenders noUser() {
		return userId -> Optional.empty();
	}

}
