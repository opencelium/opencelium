package io.opencelium.core.connector.store;

public sealed interface FieldsChangeResult {

	record Changed(long revision, boolean testReset) implements FieldsChangeResult {

	}

	record NameInUse() implements FieldsChangeResult {

	}

	record NotFound() implements FieldsChangeResult {

	}

	record RevisionMismatch() implements FieldsChangeResult {

	}

}
