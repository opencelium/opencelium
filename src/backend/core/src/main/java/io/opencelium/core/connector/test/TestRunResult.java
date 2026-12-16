package io.opencelium.core.connector.test;

import java.util.List;

import io.opencelium.core.connector.shared.TestResult;

/**
 * What a test of a connector did. Core sends a request and keeps the result only for {@link Tested}. Each other result
 * is a test without a request: core sends nothing and keeps the stored result as it is.
 */
sealed interface TestRunResult {

	/**
	 * Core sent the request of the test operation and has the result.
	 *
	 * @param result the result of the test
	 */
	record Tested(TestResult result) implements TestRunResult {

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

	/** The URL of the request of the test has no address. */
	record NoAddress() implements TestRunResult {

	}

	/**
	 * The address of the request of the test is not an accepted address of the connector.
	 *
	 * @param address the address as {@code scheme://host:port}; it holds no secret
	 */
	record NewAddress(String address) implements TestRunResult {

	}

}
