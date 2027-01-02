package io.opencelium.core.monitoring.record;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantRunnerFixture;

import static org.assertj.core.api.Assertions.assertThat;

/** Core tries a failed write of a run record again at a short interval, and the application log must not get a line each time. */
@ExtendWith(OutputCaptureExtension.class)
class RunWritesTest {

	private static final String TEXT_OF_THE_FAILURE = "a value of the run";

	private boolean databaseFails;

	private final RunWrites writes = new RunWrites("run-1", TenantId.of("acme"), TenantRunnerFixture.inTheCloudMode(),
			Thread.ofVirtual().factory(), this::write);

	@Test
	void writeNowLogsOnlyTheFirstFailureUntilAWriteIsSuccessful(CapturedOutput output) {
		databaseFails = true;
		writes.writeNow();
		writes.writeNow();
		writes.writeNow();
		assertThat(linesOfTheRun(output)).as("the log lines after 3 failures").hasSize(1);

		databaseFails = false;
		writes.writeNow();
		databaseFails = true;
		writes.writeNow();

		assertThat(linesOfTheRun(output)).as("the log lines after a success and 1 more failure")
			.hasSize(2)
			.allMatch(line -> line.contains(DataAccessResourceFailureException.class.getName()));
		assertThat(output.getAll()).as("the application log").doesNotContain(TEXT_OF_THE_FAILURE);
	}

	private void write() {
		if (databaseFails) {
			throw new DataAccessResourceFailureException(TEXT_OF_THE_FAILURE);
		}
	}

	private static List<String> linesOfTheRun(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains("run-1")).toList();
	}

}
