package io.opencelium.core.connector.edit;

import java.util.List;

import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.values.ValueError;

/**
 * The result of a change of the fields or of the values of a connector. Core keeps nothing for each result other than
 * {@link Changed}. The text of a result shows no field of the connector, because a log line can show it.
 */
sealed interface ChangeResult {

	/**
	 * Core kept the change.
	 *
	 * @param connector the read form of the changed connector, with the next revision number
	 */
	record Changed(ConnectorView connector) implements ChangeResult {

	}

	/** No connector of the current tenant has the key, or the sender has no access level on it. */
	record NotFound() implements ChangeResult {

	}

	/** The request has no revision number: the header {@code If-Match} is missing or is {@code *}. */
	record RevisionRequired() implements ChangeResult {

	}

	/** The revision number of the request is not the stored one, or the header is no strong entity tag of one. */
	record RevisionMismatch() implements ChangeResult {

	}

	/**
	 * A field of the body breaks a rule, or the body has a field outside the change.
	 *
	 * @param errors 1 error for each field that breaks a rule
	 */
	record Invalid(List<FieldError> errors) implements ChangeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	/**
	 * A value of the body breaks a value rule of its item, or the change does not give a kept credential again.
	 *
	 * @param errors 1 error for each item that breaks a rule
	 */
	record InvalidValues(List<ValueError> errors) implements ChangeResult {

		public InvalidValues {
			errors = List.copyOf(errors);
		}

	}

	/**
	 * No invoker of the current tenant has the invoker key of the connector, or the sender has no access level on it.
	 *
	 * @param invokerKey the invoker key of the connector
	 */
	record InvokerNotFound(String invokerKey) implements ChangeResult {

	}

	/** The owner of the connector has another connector with the new connector name, not case-sensitive. */
	record NameInUse() implements ChangeResult {

	}

}
