package io.opencelium.core.trigger.call;

import java.util.List;

import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.dispatch.PathLimitsForTriggers;
import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.webhook.ExpectedParameter;
import io.opencelium.execution.path.EvaluationThreads;

class ParameterCheck {

	private final EvaluationThreads evaluations;

	private final PathLimitsForTriggers limits;

	ParameterCheck(EvaluationThreads evaluations, PathLimitsForTriggers limits) {
		this.evaluations = evaluations;
		this.limits = limits;
	}

	List<FieldError> examine(List<ExpectedParameter> parameters, RunStartData startData) {
		throw new UnsupportedOperationException();
	}

}
