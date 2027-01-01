package io.opencelium.core.dispatch.queue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import io.opencelium.common.transport.JobMessageTransport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/// A late write of a run record can call after the close of core. A new transport then brings a new engine, which opens the
/// working file a second time and deletes its data.
class StoredEndsTest {

	private static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

	private final List<RecordingTransport> made = new CopyOnWriteArrayList<>();

	@Test
	void endIsStoredMakesNoNewTransportWhenCoreIsClosed() {
		AnnotationConfigApplicationContext core = new AnnotationConfigApplicationContext();
		core.registerBean(QueueSignal.class);
		core.registerBean(JobMessageTransport.class, () -> new RecordingTransport(made));
		core.registerBean(StoredEnds.class);
		core.refresh();
		StoredEnds ends = core.getBean(StoredEnds.class);
		core.close();

		ends.endIsStored(RUN);

		assertThat(made).as("the transports").hasSize(1);
		assertThat(made.getFirst().confirmed).as("the confirmed runs").containsExactly(RUN);
	}

	/// The thread of the write must go on with the next run record.
	@Test
	void endIsStoredThrowsNothingWhenTheEngineDoesNotDeleteTheData() {
		try (AnnotationConfigApplicationContext core = new AnnotationConfigApplicationContext()) {
			core.registerBean(QueueSignal.class);
			core.registerBean(JobMessageTransport.class, () -> new RecordingTransport(made) {

				@Override
				public void confirmEnd(String run) {
					throw new IllegalStateException("The test lets the delete fail.");
				}

			});
			core.registerBean(StoredEnds.class);
			core.refresh();

			assertThatCode(() -> core.getBean(StoredEnds.class).endIsStored(RUN)).doesNotThrowAnyException();
		}
	}

	private static class RecordingTransport implements JobMessageTransport {

		private final List<String> confirmed = new CopyOnWriteArrayList<>();

		RecordingTransport(List<RecordingTransport> made) {
			made.add(this);
		}

		@Override
		public void send(byte[] jobMessage) {
			throw new UnsupportedOperationException("The end of a run sends no job message.");
		}

		@Override
		public void stop(String run) {
			throw new UnsupportedOperationException("The end of a run stops no run.");
		}

		@Override
		public void confirmEnd(String run) {
			confirmed.add(run);
		}

	}

}
