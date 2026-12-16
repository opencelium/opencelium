package io.opencelium.core.connector.test;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.connector.shared.ConnectorError;
import io.opencelium.core.connector.shared.TestResultResponse;

/**
 * The endpoint of the test of a connector. A session JWT is sufficient. The endpoint makes 1 call of
 * {@link ConnectorTestService}, which holds the rules, and changes the result into a response: the status code 200
 * with the result of a test that sent its request, and the status code 409 with the error code of the first case of a
 * test without a request. A connector key that no connector has and the key of a connector without an access level for
 * the OpenCelium user get the same response, the status code 404 and the error {@code connector-not-found}. An access
 * level below {@code execute} is a refusal of the access control, which the endpoint does not catch, so that the
 * access-denied handler of the security chain answers it with the status code 403 and the error {@code access-denied}.
 */
@RestController
@Tag(name = "Connector tests", description = "The test of a connector: core sends the test operation of its invoker"
		+ " with the values of the connector and keeps the result. A test needs the access level execute on the"
		+ " connector and no access level on the invoker.")
class ConnectorTestController {

	private static final String TEST_PATH = ApiPath.PREFIX + "/connectors/{key}/test";

	private final ConnectorTestService tests;

	ConnectorTestController(ConnectorTestService tests) {
		this.tests = tests;
	}

	@PostMapping(TEST_PATH)
	@Operation(summary = "Test a connector",
			description = "Sends the test operation of the invoker with the values of the connector, without a body"
					+ " and without the header If-Match. Core keeps the result, which the read and the list show in"
					+ " the field test, and the connector keeps its revision number.")
	@ApiResponse(responseCode = "200", description = "The result of the test: status, testedAt, reason and"
			+ " statusCode.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = TestResultResponse.class)))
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
		return switch (tests.test(principal, key)) {
			case TestRunResult.Tested tested -> ResponseEntity.ok(TestResultResponse.of(tested.result()));
			case TestRunResult.NotFound _ -> ConnectorError.CONNECTOR_NOT_FOUND.response();
			case TestRunResult.NoTestOperation _ -> ConnectorError.NO_TEST_OPERATION.response();
			case TestRunResult.ValuesMissing missing -> ConnectorError.VALUES_MISSING
				.responseWithMissing(missing.items());
			case TestRunResult.NoAddress _ -> ConnectorError.NO_ADDRESS.response();
			case TestRunResult.NewAddress newAddress -> ConnectorError.NEW_ADDRESS
				.responseWithAddress(newAddress.address());
		};
	}

}
