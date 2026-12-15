package io.opencelium.core.connector.store;

import java.util.List;

import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.values.ValueError;

/** The result of the make of a connector. Core keeps nothing for each result other than {@link Made}. */
sealed interface MakeResult {

	/**
	 * Core kept the new connector.
	 *
	 * @param connector the read form of the new connector
	 */
	record Made(ConnectorView connector) implements MakeResult {

	}

	/**
	 * A field breaks a rule of the body table, or a value breaks a value rule. The 1 result names both kinds.
	 *
	 * @param fields 1 error for each field of the body that breaks a rule of the body table
	 * @param items  1 error for each item that breaks a value rule; empty when core examined no value
	 */
	record Invalid(List<FieldError> fields, List<ValueError> items) implements MakeResult {

		public Invalid {
			fields = List.copyOf(fields);
			items = List.copyOf(items);
		}

	}

	/**
	 * No invoker of the current tenant has the invoker key, or the owner has no access level on the invoker.
	 *
	 * @param invokerKey the invoker key of the body
	 */
	record InvokerNotFound(String invokerKey) implements MakeResult {

	}

	/** The owner has a connector with the connector name, not case-sensitive. */
	record NameInUse() implements MakeResult {

	}

}
