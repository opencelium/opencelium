package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.transport.ReportedError;

public sealed interface LoopStart {

	record Rounds(int number, int concurrency) implements LoopStart {

	}

	record Failed(List<ReportedError> errors) implements LoopStart {

		public Failed {
			errors = List.copyOf(errors);
		}

	}

	record Stopped() implements LoopStart {

	}

}
