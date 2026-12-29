package io.opencelium.core.connector.store;

import java.util.List;

import io.opencelium.core.connector.shared.ConnectorView;
import io.opencelium.core.connector.shared.FieldError;
import io.opencelium.core.connector.values.ValueError;

sealed interface MakeResult {

	record Made(ConnectorView connector) implements MakeResult {

	}

	record Invalid(List<FieldError> fields, List<ValueError> items) implements MakeResult {

		public Invalid {
			fields = List.copyOf(fields);
			items = List.copyOf(items);
		}

	}

	record InvokerNotFound(String invokerKey) implements MakeResult {

	}

	record NameInUse() implements MakeResult {

	}

}
