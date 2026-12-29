package io.opencelium.common.workflow;

import java.util.List;

public sealed interface OrderEntry {

	String alias();

	record Step(String alias) implements OrderEntry {

	}

	record Script(String alias) implements OrderEntry {

	}

	record If(String alias, List<OrderEntry> then, List<OrderEntry> otherwise) implements OrderEntry {

		public If {
			then = List.copyOf(then);
			otherwise = List.copyOf(otherwise);
		}

	}

	record Loop(String alias, List<OrderEntry> body) implements OrderEntry {

		public Loop {
			body = List.copyOf(body);
		}

	}

	record Parallel(String alias, List<List<OrderEntry>> branches) implements OrderEntry {

		public Parallel {
			branches = branches.stream().map(List::copyOf).toList();
		}

	}

}
