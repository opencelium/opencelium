package io.opencelium.core.connector.test;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.connector.shared.TestResult;

sealed interface TestRunResult {

	record Tested(TestResult result, List<TestStep> steps) implements TestRunResult {

		public Tested {
			steps = List.copyOf(steps);
		}

	}

	record NotFound() implements TestRunResult {

	}

	record NoTestOperation() implements TestRunResult {

	}

	/** {@code name} is {@code null} for an incorrect reference, which has no correct name. */
	record GlobalVariableNotUsable(String item, @Nullable String name) implements TestRunResult {

	}

	record ValuesMissing(List<String> items) implements TestRunResult {

		public ValuesMissing {
			items = List.copyOf(items);
		}

	}

	/** Core can have sent authentication steps before: the value of a step can move the address of a later request. */
	record NoAddress() implements TestRunResult {

	}

	record NewAddress(String address) implements TestRunResult {

	}

}
