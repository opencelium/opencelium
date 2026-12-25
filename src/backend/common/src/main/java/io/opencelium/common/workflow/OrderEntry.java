package io.opencelium.common.workflow;

import java.util.List;

/**
 * 1 entry of the order of a workflow. An entry names 1 node by its alias, and the type of the node gives the lists of
 * entries that the entry holds. The order is a list of entries, and it holds no edge: the place of an entry says which
 * nodes execute before it.
 */
public sealed interface OrderEntry {

	/** @return the alias of the node that the entry names */
	String alias();

	/**
	 * The entry of a node that sends a request. It holds no list.
	 *
	 * @param alias the alias of the node
	 */
	record Step(String alias) implements OrderEntry {

	}

	/**
	 * The entry of a script node, which sends no request and gives a result. It holds no list.
	 *
	 * @param alias the alias of the script node
	 */
	record Script(String alias) implements OrderEntry {

	}

	/**
	 * The entry of an IF. A run executes 1 of its 2 lists.
	 *
	 * @param alias     the alias of the IF
	 * @param then      the entries for a condition that is true
	 * @param otherwise the entries for a condition that is false, the list {@code else} of a workflow
	 */
	record If(String alias, List<OrderEntry> then, List<OrderEntry> otherwise) implements OrderEntry {

		public If {
			then = List.copyOf(then);
			otherwise = List.copyOf(otherwise);
		}

	}

	/**
	 * The entry of a LOOP. A run executes its list 1 time for each round.
	 *
	 * @param alias the alias of the LOOP
	 * @param body  the entries of each round
	 */
	record Loop(String alias, List<OrderEntry> body) implements OrderEntry {

		public Loop {
			body = List.copyOf(body);
		}

	}

	/**
	 * The entry of a Parallel. A run executes its lists at the same time.
	 *
	 * @param alias    the alias of the Parallel
	 * @param branches the entries of each branch
	 */
	record Parallel(String alias, List<List<OrderEntry>> branches) implements OrderEntry {

		public Parallel {
			branches = branches.stream().map(List::copyOf).toList();
		}

	}

}
