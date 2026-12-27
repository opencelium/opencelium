package io.opencelium.core.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.core.tenant.CurrentTenant;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * A database that does not answer is no damaged run record. So the search for the workflows with an open run fails then, and
 * its caller gives no turn with a result that is possibly wrong.
 */
class RunServiceCalculatedEndTest {

	private static final String RUN = "00000000000000000000000000000001";

	private final RunRepository database = mock(RunRepository.class);

	private final RunService service = new RunService(database, new OpenRuns(), null, new CurrentTenant(),
			Clock.fixed(Instant.parse("2030-01-02T02:00:00Z"), ZoneOffset.UTC));

	@Test
	void findWorkflowsWithAnOpenRunThrowsTheFailureWhenTheDatabaseGivesNoRunRecord() {
		given(database.findWithACalculatedEnd(any())).willReturn(List.of(RUN));
		given(database.findById(RUN)).willThrow(new DataAccessResourceFailureException("The database does not answer."));

		assertThatExceptionOfType(DataAccessResourceFailureException.class)
			.isThrownBy(service::findWorkflowsWithAnOpenRun);
	}

}
