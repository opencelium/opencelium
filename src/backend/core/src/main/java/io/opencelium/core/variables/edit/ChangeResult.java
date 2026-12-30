package io.opencelium.core.variables.edit;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.variables.shared.FieldError;
import io.opencelium.core.variables.shared.GlobalVariableError;
import io.opencelium.core.variables.shared.GlobalVariableView;
import io.opencelium.core.variables.use.GlobalVariableUses;
import io.opencelium.core.variables.use.UsingConnectors;

sealed interface ChangeResult {

	/// `waiting` has the connectors that wait, and it is `null` for a change without a value.
	record Changed(GlobalVariableView variable, @Nullable UsingConnectors waiting) implements ChangeResult {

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
