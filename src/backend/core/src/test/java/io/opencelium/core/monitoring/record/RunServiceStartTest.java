package io.opencelium.core.monitoring.record;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantRunnerFixture;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class RunServiceStartTest {

	private static final Instant NOW = Instant.parse("2030-01-02T03:00:00Z");

	private final RunRepository runs = mock(RunRepository.class);

	private final StoredRunService service = new StoredRunService(runs, null, null, new CurrentTenant(),
			Clock.fixed(NOW, ZoneOffset.UTC), () -> {
				throw new DataAccessResourceFailureException("no answer");
			});

	/// The sender gets an error and starts the workflow again, so a stored run would be a second one. A webhook also
	/// deletes the start data of such a run.
	@Test
	void keepWaitingStoresNoRunWhenCoreCannotReadTheReasonOfTheWait() {
		given(runs.insert(any())).willReturn(true);

		assertThatExceptionOfType(DataAccessResourceFailureException.class)
			.isThrownBy(() -> TenantRunnerFixture.inTheCloudMode().run(TenantId.of("acme"),
					() -> service.keepWaiting("run-1", "w-1", "Sync tickets", "alice-id", StartedBy.user("alice"), NOW,
							NOW.plusSeconds(60), false)));

		verify(runs, never()).insert(any());
	}

}
