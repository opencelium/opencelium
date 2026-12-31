package io.opencelium.execution.path;

import java.util.List;

public sealed interface ElementTexts {

	/// 1 entry for each element of the source list, in its order: a [PathValue.JsonText], or the reason why it has none.
	record OfEachElement(List<PathValue> values) implements ElementTexts {

	}

	record NotReadable() implements ElementTexts {

	}

	record AboveLimit(ExceededLimit limit) implements ElementTexts {

	}

}
