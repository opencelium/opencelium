package io.opencelium.execution.engine;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.JobMessageStart;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;
import io.opencelium.execution.testsupport.fake.RecordedReports;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;

import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.aJobMessage;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.newRunKey;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The run intake accepts a job message that the engine can open, before the latest start time of its run,
 * 2030-01-02T03:00:00Z.
 * <ul>
 * <li>It reports each job message that the engine cannot open, with the run ID that the bytes name: a changed job message,
 * an unknown format number, and a signature of another key.</li>
 * <li>It reports nothing for bytes that name no run.</li>
 * <li>It does not accept a job message at the latest start time or later. This is no refused job message, because core
 * calculates the end of the wait itself.</li>
 * </ul>
 */
class RunIntakeTest {

	private static final String BEFORE_THE_LATEST_START_TIME = "2030-01-02T02:59:59.999Z";

	private final SealedJobMessages core = new SealedJobMessages();

	private final RecordedReports reports = new RecordedReports();

	@Test
	void acceptGivesTheDataOfTheRunAndReportsNothingWhenTheLatestStartTimeIsLater() {
		Optional<OpenedJobMessage> accepted = intakeAt(BEFORE_THE_LATEST_START_TIME).accept(core.seal(aJobMessage()));

		assertEquals(Optional.of(aJobMessage()), accepted.map(OpenedJobMessage::message));
		assertEquals(List.of(), reports.refused());
	}

	@Test
	void acceptReportsTheRunWhenOneByteOfTheDataIsChanged() {
		byte[] jobMessage = core.seal(aJobMessage());
		jobMessage[jobMessage.length - SealedJobMessages.SIGNATURE_LENGTH - 1] ^= 1;

		assertRefused(jobMessage);
	}

	/** Each other part is correct, also the signature. */
	@Test
	void acceptReportsTheRunWhenTheFormatNumberIsUnknown() {
		assertRefused(core.seal(2, RUN, SealedJobMessages.textOf(aJobMessage()), newRunKey()));
	}

	@Test
	void acceptReportsTheRunWhenAnotherKeyMadeTheSignature() {
		assertRefused(new SealedJobMessages().signAgain(core.seal(aJobMessage())));
	}

	/** A later version of core can put other parts after the start, or fewer bytes than format 1 has. */
	@ParameterizedTest(name = "{0} bytes after the start")
	@ValueSource(ints = { 0, 10, 1000 })
	void acceptReportsTheRunWhenTheBytesAfterTheStartHaveAnotherForm(int length) {
		byte[] start = new JobMessageStart(2, RUN).toBytes();

		assertRefused(Arrays.copyOf(start, start.length + length));
	}

	@ParameterizedTest(name = "{0} bytes")
	@ValueSource(ints = { 0, 1, 1000 })
	void acceptGivesNothingAndReportsNothingWhenTheBytesNameNoRun(int length) {
		Optional<OpenedJobMessage> accepted = intakeAt(BEFORE_THE_LATEST_START_TIME).accept(new byte[length]);

		assertEquals(Optional.empty(), accepted);
		assertEquals(List.of(), reports.refused());
	}

	@ParameterizedTest(name = "at {0}")
	@ValueSource(strings = { "2030-01-02T03:00:00Z", "2030-01-02T03:00:00.001Z", "2030-02-01T00:00:00Z" })
	void acceptGivesNothingAndReportsNoRefusalWhenTheLatestStartTimeIsThere(String now) {
		Optional<OpenedJobMessage> accepted = intakeAt(now).accept(core.seal(aJobMessage()));

		assertEquals(Optional.empty(), accepted);
		assertEquals(List.of(), reports.refused());
	}

	/** The intake gives no data of the run, and it reports the run 1 time. */
	private void assertRefused(byte[] jobMessage) {
		assertEquals(Optional.empty(), intakeAt(BEFORE_THE_LATEST_START_TIME).accept(jobMessage));
		assertEquals(List.of(RUN), reports.refused());
	}

	private RunIntake intakeAt(String now) {
		return new RunIntake(new JobMessageOpen(core.keys()), reports, Clock.fixed(Instant.parse(now), ZoneOffset.UTC));
	}

}
