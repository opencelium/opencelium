package io.opencelium.core.variables.edit;

import java.util.List;

import io.opencelium.core.variables.shared.FieldError;
import io.opencelium.core.variables.shared.GlobalVariableError;
import io.opencelium.core.variables.shared.GlobalVariableView;
import io.opencelium.core.variables.use.GlobalVariableUses;

sealed interface ChangeResult {

	record Changed(GlobalVariableView variable) implements ChangeResult {

	}

	record Invalid(List<FieldError> errors) implements ChangeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	record InUse(GlobalVariableUses uses) implements ChangeResult {

	}

	record Refused(GlobalVariableError error) implements ChangeResult {

	}

}
