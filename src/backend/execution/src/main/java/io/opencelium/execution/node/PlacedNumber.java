package io.opencelium.execution.node;

/**
 * 1 number of a node with more than {@value ValueText#MAX_DIGITS} digits, with its place in the workflow. A number of a few
 * characters can have so many digits, for example {@code 1E6000}. A JSON body can have such a number, but a script cannot
 * get it, because a script gets a large number as a text with each digit.
 */
public final class PlacedNumber implements PlacedPart {

	private final String nodePath;

	private final JsonPlace place;

	/**
	 * @param nodePath the JSON Pointer of the node in the workflow
	 * @param place    the place of the number in the node
	 */
	PlacedNumber(String nodePath, JsonPlace place) {
		this.nodePath = nodePath;
		this.place = place;
	}

	/** @return the JSON Pointer of the number in the workflow, for example {@code /draft/nodes/script_1/inputs/limit} */
	public String path() {
		return nodePath + place.pointer();
	}

}
