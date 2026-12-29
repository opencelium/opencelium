package io.opencelium.execution.paging;

import java.net.URI;

import io.opencelium.execution.path.ConditionsResult;
import io.opencelium.execution.path.ReceivedResponse;

public sealed interface PageResult {

	record Next(long number) implements PageResult {

	}

	record NextCursor(Object value) implements PageResult {

		/** Without the value: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "NextCursor[]";
		}

	}

	record NextUrl(URI url) implements PageResult {

		/** Without the URL, which can hold a credential: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "NextUrl[]";
		}

	}

	record RepeatedPage() implements PageResult {

	}

	record AnotherAddress() implements PageResult {

	}

	record TooLongValue() implements PageResult {

	}

	record Last(ReceivedResponse response) implements PageResult {

	}

	record ConditionApplies(ConditionsResult.Applies conditions) implements PageResult {

	}

	record AboveLimit() implements PageResult {

	}

	record UnknownFormat() implements PageResult {

	}

}
