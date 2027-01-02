package io.opencelium.execution.heartbeat;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.host.BootstrapPropertyException;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// Core ignores a heartbeat whose number is not higher than the last one of the worker.
class HeartbeatNumberTest {

	private static final long TEN_O_CLOCK = 1_798_884_000_000L;

	private static final long AN_HOUR = 3_600_000;

	@TempDir
	Path tmp;

	private final MovedClock clock = new MovedClock(Instant.parse("2027-01-02T10:00:00Z"));

	@Test
	void nextGivesTheMillisecondsOfTheClockWhenTheyAreHigherThanTheLastNumber() {
		HeartbeatNumber number = new HeartbeatNumber(tmp, clock);

		assertThat(number.next()).as("the first number").isEqualTo(TEN_O_CLOCK);

		clock.moveTo(Instant.parse("2027-01-02T10:00:10Z"));
		assertThat(number.next()).as("the number 10 seconds later").isEqualTo(TEN_O_CLOCK + 10_000);
	}

	@Test
	void nextGivesTheLastNumberPlus1WhenTheClockGoesBackOrStandsStill() {
		HeartbeatNumber number = new HeartbeatNumber(tmp, clock);
		number.next();

		clock.moveTo(Instant.parse("2027-01-02T09:00:00Z"));
		assertThat(number.next()).as("the number after the clock went back").isEqualTo(TEN_O_CLOCK + 1);
		assertThat(number.next()).as("the number at the same time").isEqualTo(TEN_O_CLOCK + 2);
	}

	@Test
	void nextGivesTheLastNumberPlus1WhenTheWorkerStartsAgainAndTheClockWentBack() {
		new HeartbeatNumber(tmp, clock).next();
		clock.moveTo(Instant.parse("2026-01-02T10:00:00Z"));

		assertThat(new HeartbeatNumber(tmp, clock).next()).as("the number after the first start").isEqualTo(TEN_O_CLOCK + 1);
		assertThat(new HeartbeatNumber(tmp, clock).next()).as("the number after the second start").isEqualTo(TEN_O_CLOCK + 2);
	}

	/// A counter in the file would give the old numbers again.
	@Test
	void nextGivesAHigherNumberThanBeforeWhenTheDataDirectoryComesFromABackup() throws IOException {
		Path dataDirectory = Files.createDirectory(tmp.resolve("data"));
		Path backup = Files.createDirectory(tmp.resolve("backup"));
		HeartbeatNumber number = new HeartbeatNumber(dataDirectory, clock);
		number.next();
		DataDirectoryFiles.copy(dataDirectory, backup);
		clock.moveTo(Instant.parse("2027-01-02T11:00:00Z"));
		long last = number.next();

		clock.moveTo(Instant.parse("2027-01-02T11:00:10Z"));
		long afterTheBackup = new HeartbeatNumber(backup, clock).next();

		assertThat(last).isEqualTo(TEN_O_CLOCK + AN_HOUR);
		assertThat(afterTheBackup).isEqualTo(TEN_O_CLOCK + AN_HOUR + 10_000);
	}

	/// Without the last number, a clock that went back gives a lower one, and core would ignore the worker without an error.
	@ParameterizedTest
	@ValueSource(strings = { "", "The last number is in the log.\n" })
	void constructorStopsTheStartAndKeepsTheFileWhenTheStateIsDamaged(String damaged) throws IOException {
		Files.writeString(state(), damaged);

		assertStopsTheStart();

		assertThat(Files.readString(state())).isEqualTo(damaged);
	}

	@Test
	void constructorStopsTheStartAndKeepsTheFileWhenTheSystemUserCannotReadTheState() throws IOException {
		assumeTrue(posixAndNotRoot(), "needs POSIX permissions and a user that they apply to");
		Files.writeString(state(), "a state of another system user");
		Files.setPosixFilePermissions(state(), Set.of());

		assertStopsTheStart();

		Files.setPosixFilePermissions(state(), PosixFilePermissions.fromString("rw-------"));
		assertThat(Files.readString(state())).isEqualTo("a state of another system user");
	}

	/// The second name keeps the old file when a new file takes its place. A write into the old file changes both, and a crash in
	/// the middle of it would leave a file without the last number.
	@Test
	void nextReplacesTheFullFileWithTheLastNumber() throws IOException {
		HeartbeatNumber number = new HeartbeatNumber(tmp, clock);
		number.next();
		String first = Files.readString(state());
		Path secondName = Files.createLink(tmp.resolve("second-name"), state());

		number.next();

		assertThat(Files.readString(state())).as("the file after the second number").isNotEqualTo(first);
		assertThat(Files.readString(secondName)).as("the replaced file").isEqualTo(first);
	}

	private Path state() {
		return tmp.resolve("worker.state");
	}

	private void assertStopsTheStart() {
		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> new HeartbeatNumber(tmp, clock))
			.withMessageContaining(state().toString());
	}

	private static boolean posixAndNotRoot() {
		return FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
				&& !"root".equals(System.getProperty("user.name"));
	}

}
