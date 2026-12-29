package io.opencelium.core.share.move;

/**
 * The fields of a stored resource that the move to a new owner reads, so that the content of the resource stays in the
 * database. The text of the value shows no name, because a log line can show it and a name can hold a value of the
 * resource.
 *
 * @param nameKey the form of the name that the unique index of the owner compares
 */
public record NameRevision(String key, String name, String nameKey, long revision) {

	@Override
	public String toString() {
		return "NameRevision[key=" + key + ", revision=" + revision + "]";
	}

}
