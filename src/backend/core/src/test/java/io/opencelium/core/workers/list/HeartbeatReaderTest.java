package io.opencelium.core.workers.list;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.transport.Heartbeat;
import io.opencelium.common.transport.HeartbeatMessage;
import io.opencelium.core.testsupport.TestWorker;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

@ExtendWith(OutputCaptureExtension.class)
class HeartbeatReaderTest {

	private static final String TEXT_OF_THE_FAILURE = "a value of the database";

	@TempDir
	Path tmp;

	private final List<Heartbeat> taken = new ArrayList<>();

	private Runnable database = () -> {
	};

	private final HeartbeatReader reader = new HeartbeatReader(heartbeat -> {
		database.run();
		taken.add(heartbeat);
	});

	private TestWorker worker;

	@BeforeEach
	void makeTheWorker() {
		worker = TestWorker.in(tmp.resolve("worker"), "worker-1", "1.2.0");
	}

	@Test
	void readGivesTheHeartbeatToTheListWhenTheProofIsCorrect() {
		reader.read(worker.heartbeat(7));

		assertThat(taken).usingRecursiveFieldByFieldElementComparator()
			.containsExactly(new Heartbeat("worker-1", "1.2.0", worker.keys().publicKeys(), 7, null));
	}

	@Test
	void readGivesOnlyTheNextCorrectHeartbeatToTheListWhenTheMessagesBeforeItAreFalse() {
		TestWorker otherSender = TestWorker.in(tmp.resolve("other"), "worker-1", "1.2.0");
		Heartbeat heartbeat = new Heartbeat("worker-1", "1.2.0", worker.keys().publicKeys(), 7, null);

		reader.read(HeartbeatMessage.write(heartbeat, otherSender.keys()::sign));
		reader.read("no heartbeat".getBytes(UTF_8));
		reader.read(worker.heartbeat(8));

		assertThat(taken).extracting(Heartbeat::number).containsExactly(8L);
	}

	/// An exception that leaves the reader ends the heartbeats of all workers, or its text comes into the log.
	@Test
	void readLogsOnlyTheClassAndTakesTheNextHeartbeatWhenTheDatabaseFails(CapturedOutput output) {
		database = () -> {
			throw new DataAccessResourceFailureException(TEXT_OF_THE_FAILURE);
		};
		assertThatNoException().isThrownBy(() -> reader.read(worker.heartbeat(7)));
		assertThat(output.getAll().lines()).as("the lines of the application log")
			.anyMatch(line -> (line.contains("WARN") || line.contains("ERROR"))
					&& line.contains(DataAccessResourceFailureException.class.getName()));
		assertThat(output).doesNotContain(TEXT_OF_THE_FAILURE);

		database = () -> {
		};
		reader.read(worker.heartbeat(8));

		assertThat(taken).extracting(Heartbeat::number).containsExactly(8L);
	}

}
