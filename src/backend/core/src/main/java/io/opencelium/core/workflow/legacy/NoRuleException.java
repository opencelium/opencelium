package io.opencelium.core.workflow.legacy;

import io.opencelium.core.workflow.rules.OpenPlaceCause;

/// A part that the converter cannot convert. Without a message: it must hold no text of the file.
final class NoRuleException extends RuntimeException {

	private final OpenPlaceCause openPlaceCause;

	NoRuleException(OpenPlaceCause openPlaceCause) {
		super(null, null, false, false);
		this.openPlaceCause = openPlaceCause;
	}

	OpenPlaceCause openPlaceCause() {
		return openPlaceCause;
	}

}
