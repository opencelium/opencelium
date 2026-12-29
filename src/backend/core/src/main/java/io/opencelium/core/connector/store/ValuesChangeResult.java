package io.opencelium.core.connector.store;

import java.util.List;

import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.values.ValueError;

public sealed interface ValuesChangeResult {

	record Changed(ConnectorView connector) implements ValuesChangeResult {

	}

	record Invalid(List<ValueError> errors) implements ValuesChangeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	record InvokerNotFound(String invokerKey) implements ValuesChangeResult {

	}

	record NotFound() implements ValuesChangeResult {

	}

	record RevisionMismatch() implements ValuesChangeResult {

	}

}
