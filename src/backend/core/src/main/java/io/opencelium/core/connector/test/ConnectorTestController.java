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

import io.opencelium.core.auth.InUserLine;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiDocs;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.connector.shared.ConnectorError;

@RestController
@Tag(name = "Connector tests", description = "The test of a connector: core sends the test operation of its invoker"
		+ " with the values of the connector and keeps the result. A test needs the access level execute on the"
		+ " connector and no access level on the invoker.")
class ConnectorTestController {

	static final String TEST_PATH = ApiPath.PREFIX + "/connectors/{key}/test";

	private final ConnectorTestService tests;

	ConnectorTestController(ConnectorTestService tests) {
		this.tests = tests;
	}

	@PostMapping(TEST_PATH)
	@InUserLine
	@Operation(summary = "Test a connector",
			description = "Sends the test operation of the invoker with the values of the connector, without a body"
					+ " and without the header If-Match. Core replaces each reference to a global variable with its"
					+ " value. For this, the access level of the connector owner on the global variable counts, not the"
					+ " one of the sender. Before the test operation, core sends each authentication step of the"
					+ " invoker that it needs, in the order of the step references, and gives the values of their"
					+ " step items to the test operation. A step item with a lifetime keeps its value as the connector"
					+ " session until the end of the lifetime, which the read shows in the field session: a later test of"
					+ " an OpenCelium user with the access level execute uses the kept value and sends no step for it."
					+ " A step that fails ends the test. Core keeps the result, which the read and the list show in the"
					+ " field test, and the connector keeps its revision number. A failed request has a fixed message of"
					+ " its reason; it names no value, header or body." + ApiDocs.DELETED_SENDER)
	@ApiResponse(responseCode = "200", description = "The result of the test: status, testedAt, reason, statusCode, step"
			+ " and message, and the list steps with each request of the test in its order. The field step is the ID of"
			+ " the authentication step that failed, and null when no authentication step failed. The field message is"
			+ " the fixed message of the reason, and null for ok. The read and the list show the result without the"
			+ " list steps.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = ConnectorTestResponse.class)))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " execute on the connector." + ApiDocs.INACTIVE_SENDER)
	@ApiResponse(responseCode = "404", description = "connector-not-found: no connector has the key, or the"
			+ " OpenCelium user has no access level on it.")
	@ApiResponse(responseCode = "409", description = "The test gives no result, and core keeps the stored"
			+ " result. With each code except no-address, core sends no request. no-test-operation: the invoker has"
			+ " no test operation. global-variable-not-usable: a value of the connector has a reference to a global"
			+ " variable that the connector owner cannot use, or that breaks another rule of a reference; the field"
			+ " detail names the item and, except for an incorrect reference, the global variable. A connector with a"
			+ " secret global variable also gets this code when it does not check the TLS certificate. The same applies"
			+ " to an own proxy together with an accepted address with http. values-missing: a"
			+ " required item has no value; the field missing names each such item. no-address: the URL of a request of"
			+ " the test, of the test operation or of a needed authentication step, has no address. Core does not send"
			+ " this request, but it can have sent other"
			+ " requests of the test before, because a protected value or the value of a step can change the address"
			+ " of a later request. new-address: the address of a request of the test is not an accepted address, or it"
			+ " is not an address of each secret global variable of the connector; the field address gives it.")
	@ApiResponse(responseCode = "503", description = "tests-busy: core does only " + ConnectorTestLine.TESTS_OF_A_USER
			+ " tests at the same time for each OpenCelium user, and this test waited 5 seconds for the end of another"
			+ " one. Core gives this response at once when too many tests of the user wait already, or when too many tests"
			+ " of all users run. Core sends no request and keeps the stored result. Try again later.")
	ResponseEntity<?> test(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The connector key.") @PathVariable String key) {
		return switch (tests.test(principal, key)) {
			case TestRunResult.Tested tested -> ResponseEntity
				.ok(ConnectorTestResponse.of(tested.result(), tested.steps()));
			case TestRunResult.NotFound _ -> ConnectorError.CONNECTOR_NOT_FOUND.response();
			case TestRunResult.NoTestOperation _ -> ConnectorError.NO_TEST_OPERATION.response();
			case TestRunResult.GlobalVariableNotUsable(String item, String name) ->
				ConnectorError.GLOBAL_VARIABLE_NOT_USABLE.responseWithGlobalVariable(item, name);
			case TestRunResult.ValuesMissing missing -> ConnectorError.VALUES_MISSING
				.responseWithMissing(missing.items());
			case TestRunResult.NoAddress _ -> ConnectorError.NO_ADDRESS.response();
			case TestRunResult.NewAddress newAddress -> ConnectorError.NEW_ADDRESS
				.responseWithAddress(newAddress.address());
		};
	}

}
