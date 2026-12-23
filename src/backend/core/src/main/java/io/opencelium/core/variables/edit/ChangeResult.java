package io.opencelium.core.variables.edit;

import java.util.List;

import io.opencelium.core.variables.shared.FieldError;
import io.opencelium.core.variables.shared.GlobalVariableError;
import io.opencelium.core.variables.shared.GlobalVariableView;
import io.opencelium.core.variables.use.UsingWorkflows;

/** The result of a change of a global variable. Core keeps nothing for each result other than {@link Changed}. */
sealed interface ChangeResult {

	/**
	 * Core kept the change.
	 *
	 * @param variable the read form of the changed global variable for the sender, with the next revision number
	 */
	record Changed(GlobalVariableView variable) implements ChangeResult {

	}

	/**
	 * At least 1 field of the body breaks a rule.
	 *
	 * @param errors 1 error for each field that breaks a rule
	 */
	record Invalid(List<FieldError> errors) implements ChangeResult {

		public Invalid {
			errors = List.copyOf(errors);
		}

	}

	/**
	 * The change makes a reference of a workflow to the global variable incorrect.
	 *
	 * @param workflows each such workflow: named when the sender can read it, or only counted
	 */
	record InUse(UsingWorkflows workflows) implements ChangeResult {

	}

	/**
	 * The request breaks a condition that has its own error, for example an old revision number, a body that core cannot
	 * read, an unknown workflow key or a name in use.
	 *
	 * @param error the error that the response gives
	 */
	record Refused(GlobalVariableError error) implements ChangeResult {

	}

}
