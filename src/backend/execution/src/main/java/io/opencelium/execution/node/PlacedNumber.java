package io.opencelium.execution.node;

/**
 * A number with more than {@value ValueText#MAX_DIGITS} digits. The caller refuses it only in an input of a script,
 * because a script gets each digit as a text. A JSON body can have it, and the action examines the other fields.
 */
public final class PlacedNumber implements PlacedPart {

	private final String nodePath;

	private final JsonPlace place;

	PlacedNumber(String nodePath, JsonPlace place) {
		this.nodePath = nodePath;
		this.place = place;
	}

	public String path() {
		return nodePath + place.pointer();
	}

}
