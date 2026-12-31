package io.opencelium.execution.reference;

/// The list whose elements a reference names: the rounds of a LOOP, the requests of a node with a divided list, or a
/// list in a value.
public record SourceList(String text) {

	/// Only the class: a path can hold a credential, for example in a filter.
	@Override
	public String toString() {
		return "SourceList[]";
	}

}
