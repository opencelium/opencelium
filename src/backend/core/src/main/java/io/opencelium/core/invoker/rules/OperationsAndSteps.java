package io.opencelium.core.invoker.rules;

import java.util.List;
import java.util.stream.Stream;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;

final class OperationsAndSteps {

	private OperationsAndSteps() {
	}

	static Iterable<Operation> of(Invoker invoker) {
		List<Operation> steps = invoker.authentication() == null ? List.of() : invoker.authentication();
		return () -> Stream.concat(steps.stream(), invoker.operations().stream()).iterator();
	}

}
