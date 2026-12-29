package io.opencelium.core.connector.store;

import java.util.List;

import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.values.ValueError;

/** The result of the change of the values of a connector. Core keeps the change only for {@link Changed}. */
public sealed interface ValuesChangeResult {

	/** Core kept the change. */
	record Changed(ConnectorView connector) implements ValuesChangeResult {

	}

	/** A value breaks a value rule, or the change does not give a kept credential again. */
	record Invalid(List<ValueError> errors) implements ValuesChangeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	/**
	 * No invoker of the current tenant has the invoker key of the connector, or the sender has no access level on it.
	 */
	record InvokerNotFound(String invokerKey) implements ValuesChangeResult {

	}

	/** No connector of the current tenant has the key, or the sender has no access level on it. */
	record NotFound() implements ValuesChangeResult {

	}

	/** The stored revision number is not the revision number of the request: another write changed the connector. */
	record RevisionMismatch() implements ValuesChangeResult {

	}

}
