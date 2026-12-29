package io.opencelium.core.connector.store;

/** The result of the change of the fields of a connector. Core keeps the change only for {@link Changed}. */
public sealed interface FieldsChangeResult {

	/** Core kept the change. */
	record Changed(long revision, boolean testReset) implements FieldsChangeResult {

	}

	/** The owner of the connector has another connector with the new connector name, not case-sensitive. */
	record NameInUse() implements FieldsChangeResult {

	}

	/** No connector of the current tenant has the key now, or the sender has no access level on it any more. */
	record NotFound() implements FieldsChangeResult {

	}

	/** The stored revision number is not the revision number of the read: another write changed the connector. */
	record RevisionMismatch() implements FieldsChangeResult {

	}

}
