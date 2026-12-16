package io.opencelium.core.connector.test;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;

/** The endpoint of the test of a connector. A session JWT is sufficient. */
@RestController
@Tag(name = "Connector tests", description = "The test of a connector: core sends the test operation of its invoker"
		+ " with the values of the connector and keeps the result. A test needs the access level execute on the"
		+ " connector and no access level on the invoker.")
class ConnectorTestController {

	private static final String TEST_PATH = ApiPath.PREFIX + "/connectors/{key}/test";

	@PostMapping(TEST_PATH)
	@Operation(summary = "Test a connector",
			description = "Sends the test operation of the invoker with the values of the connector, without a body"
					+ " and without the header If-Match. Core keeps the result, which the read and the list show in"
					+ " the field test, and the connector keeps its revision number.")
	@ApiResponse(responseCode = "200", description = "The result of the test: status, testedAt, reason and"
			+ " statusCode.")
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " execute on the connector.")
	@ApiResponse(responseCode = "404", description = "connector-not-found: no connector has the key, or the"
			+ " OpenCelium user has no access level on it.")
	@ApiResponse(responseCode = "409", description = "Core sends no request and keeps the stored result."
			+ " no-test-operation: the invoker has no test operation. values-missing: a required item has no value;"
			+ " the field missing names each such item. no-address: the URL of a request of the test has no address."
			+ " new-address: the address of a request of the test is not an accepted address; the field address"
			+ " gives it.")
	ResponseEntity<?> test(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The connector key.") @PathVariable String key) {
		throw new UnsupportedOperationException();
	}

}
