package io.opencelium.common.transport;

public final class WorkerName {

	/// A character outside the basic plane counts as 1 character.
	public static final int MOST_CHARACTERS = 255;

	private WorkerName() {
	}

	public static boolean isCorrect(String name) {
		return !name.isEmpty() && name.codePointCount(0, name.length()) <= MOST_CHARACTERS && name.equals(name.strip())
				&& name.codePoints().noneMatch(Character::isISOControl);
	}

}
