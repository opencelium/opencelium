package io.opencelium.core.connector.test;

import java.util.List;

import io.opencelium.core.connector.shared.TestResult;

/**
 * What a test of a connector did. Core has a result and keeps it only for {@link Tested}. Each other
 * result is a test without a result: core keeps the stored result as it is, and it sends no request, except for
 * {@link NoAddress} after an authentication step whose value moved the address of a later request.
 */
sealed interface TestRunResult {

	/**
	 * Core has the result of the requests: each authentication step that the test request needs, up to the first that
	 * failed, and the test request when no step failed. Core did not send a request that a value makes incorrect, so it
	 * can have a result without a sent request.
	 */
	record Tested(TestResult result, List<TestStep> steps) implements TestRunResult {

		public Tested {
			steps = List.copyOf(steps);
		}

	}

	/** No connector of the current tenant has the key, or the sender has no access level on it. */
	record NotFound() implements TestRunResult {

	}

	/** The invoker has no test operation. */
	record NoTestOperation() implements TestRunResult {

	}

	/** A required item of the invoker has no value. */
	record ValuesMissing(List<String> items) implements TestRunResult {

		public ValuesMissing {
			items = List.copyOf(items);
		}

	}

	/** The URL of a request of the test, of the test operation or of a needed authentication step, has no address. */
	record NoAddress() implements TestRunResult {

	}

	/**
	 * The address of a request of the test, of the test operation or of a needed authentication step, is not an accepted
	 * address of the connector.
	 */
	record NewAddress(String address) implements TestRunResult {

	}

}
