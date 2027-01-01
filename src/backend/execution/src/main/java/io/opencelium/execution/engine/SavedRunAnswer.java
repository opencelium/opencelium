package io.opencelium.execution.engine;

import java.util.List;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;

public sealed interface SavedRunAnswer {

	record Continue() implements SavedRunAnswer {

	}

	record End(RunEndState state, List<ReportedError> errors) implements SavedRunAnswer {

		public End {
			errors = List.copyOf(errors);
		}

	}

	record Delete() implements SavedRunAnswer {

	}

}
