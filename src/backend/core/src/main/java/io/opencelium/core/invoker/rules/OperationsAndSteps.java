package io.opencelium.core.invoker.rules;

import java.util.List;
import java.util.stream.Stream;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;

/**
 * The operations and the authentication steps of a file, for the rule sets that apply to both. An authentication step
 * follows each rule of an operation, so a rule set of an operation reaches the steps and the operations through this
 * class, in 1 loop.
 * <p>
 * The walk builds no list of the operations and the steps: a file can have millions of them.
 */
final class OperationsAndSteps {

	private OperationsAndSteps() {
	}

	/**
	 * @param invoker the invoker model of a file whose structure is correct
	 * @return the authentication steps, in the order of the file, and then the operations, in the order of the file;
	 *         the steps are none when the file has no element {@code authentication}
	 */
	static Iterable<Operation> of(Invoker invoker) {
		List<Operation> steps = invoker.authentication() == null ? List.of() : invoker.authentication();
		return () -> Stream.concat(steps.stream(), invoker.operations().stream()).iterator();
	}

}
