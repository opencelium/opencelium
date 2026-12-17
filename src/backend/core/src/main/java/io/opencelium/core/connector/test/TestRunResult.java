package io.opencelium.core.connector.test;

import java.util.List;

import io.opencelium.core.connector.shared.TestResult;

/**
 * What a test of a connector did. Core sends its requests and keeps the result only for {@link Tested}. Each other
 * result is a test without a result: core keeps the stored result as it is, and it sends no request, except for
 * {@link NoAddress} after an authentication step whose value moved the address of a later request.
 */
sealed interface TestRunResult {

	/**
	 * Core sent its requests and has the result: each authentication step that the test request needs, up to the first
	 * that failed, and the test request when no step failed.
	 *
	 * @param result the result of the test, with the ID of the authentication step that failed and the message
	 * @param steps  each request of the test in its order, also each step that a kept value made unnecessary; the last
	 *               one decides the result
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

	/**
	 * A required item of the invoker has no value.
	 *
	 * @param items the name of each such item
	 */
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
	 *
	 * @param address the address as {@code scheme://host:port}; it holds no secret
	 */
	record NewAddress(String address) implements TestRunResult {

	}

}
