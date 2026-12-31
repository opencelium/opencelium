package io.opencelium.core.connector.variables;

import io.opencelium.core.connector.values.AddressTexts;

/// The 2 parts have the values of the global variables, which can be private: no document, response or log line may get
/// them. An item whose new value has no text is in neither of them.
public record FilledForNewValue(AddressTexts textsBefore, FillResult.Filled after) {

}
