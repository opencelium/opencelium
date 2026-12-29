package io.opencelium.core.variables.store;

import java.util.List;

import io.opencelium.core.variables.shared.FieldError;
import io.opencelium.core.variables.shared.GlobalVariableView;

sealed interface MakeResult {

	record Made(GlobalVariableView variable) implements MakeResult {

	}

	record Invalid(List<FieldError> errors) implements MakeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	record UnknownWorkflow() implements MakeResult {

	}

	record TooMany() implements MakeResult {

	}

	record NameInUse() implements MakeResult {

	}

}
