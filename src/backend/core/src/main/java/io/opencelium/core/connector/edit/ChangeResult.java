package io.opencelium.core.connector.edit;

import java.util.List;

import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.values.ValueError;

sealed interface ChangeResult {

	record Changed(ConnectorView connector) implements ChangeResult {

	}

	record NotFound() implements ChangeResult {

	}

	record RevisionRequired() implements ChangeResult {

	}

	record RevisionMismatch() implements ChangeResult {

	}

	record Invalid(List<FieldError> errors) implements ChangeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	record InvalidValues(List<ValueError> errors) implements ChangeResult {

		public InvalidValues {
			errors = List.copyOf(errors);
		}

	}

	record InvokerNotFound(String invokerKey) implements ChangeResult {

	}

	record NameInUse() implements ChangeResult {

	}

}
