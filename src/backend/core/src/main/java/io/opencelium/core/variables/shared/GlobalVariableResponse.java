package io.opencelium.core.variables.shared;

import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * The JSON form of the read form of 1 global variable, as the body of a response. Each field is in the body, also a
 * field with {@code null}. The revision number is not in the body: the header {@code ETag} gives it.
 *
 * @param key         the global variable key
 * @param name        the name
 * @param value       the value, a JSON value, or the mask for a secret global variable
 * @param description the description, or {@code null}
 * @param workflows   the workflow keys of the workflow limit, or {@code null} when each workflow can use the global
 *                    variable
 * @param secret      {@code true} for a secret global variable
 * @param addresses   the addresses of the secret, or {@code null} for a global variable that is not secret
 * @param owner       the username of the owner, or {@code null} when the owner does not exist any more
 * @param access      the access level of the OpenCelium user who reads, in lower case
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "GlobalVariable", description = "The read form of a global variable. Each field is in the body, also a"
		+ " field with null.")
public record GlobalVariableResponse(@Schema(description = "The global variable key.") String key,
		@Schema(description = "The name.") String name,
		@Schema(description = "The value, any JSON value. A number has each digit that the make or the change gave. The"
				+ " value of a secret global variable is always " + FieldRules.SECRET_MASK + ".")
		Object value,
		@Schema(description = "The description, or null.") String description,
		@Schema(description = "The workflow limit: the keys of the only workflows that can use the global variable. Null"
				+ " when each workflow can use it. The key of a deleted workflow stays in the list.")
		List<String> workflows,
		@Schema(description = "True for a secret global variable: core keeps its value encrypted, and no response shows"
				+ " it.") boolean secret,
		@Schema(description = "The addresses that a request can send the secret to, each 1 time as scheme://host:port,"
				+ " with the port also when it is the default port, for example https://chat.example.com:443. Null for"
				+ " a global variable that is not secret.") List<String> addresses,
		@Schema(description = "The username of the owner, or null when the owner does not exist any more.")
		String owner,
		@Schema(description = "The access level of the OpenCelium user who reads: view, execute, edit, delete or"
				+ " admin.") String access) {

	/**
	 * @param status   the status code of the response
	 * @param variable the read form of the global variable
	 * @return the response with the read form as its body and the revision number as a strong entity tag in the header
	 *         {@code ETag}
	 */
	public static ResponseEntity<GlobalVariableResponse> of(HttpStatus status, GlobalVariableView variable) {
		// Spring keeps a value that starts and ends with a quote as it is, so the header gets exactly this text.
		return ResponseEntity.status(status)
			.eTag("\"" + variable.revision() + "\"")
			.body(new GlobalVariableResponse(variable.key(), variable.name(), variable.value(), variable.description(),
					variable.workflows(), variable.secret(), variable.addresses(), variable.owner(),
					variable.access().name().toLowerCase(Locale.ROOT)));
	}

	/**
	 * Without the name, the value, the description, the workflow limit, the addresses and the owner: Spring writes the
	 * body of a response to the log.
	 */
	@Override
	public String toString() {
		return "GlobalVariableResponse[key=" + key + ", access=" + access + "]";
	}

}
