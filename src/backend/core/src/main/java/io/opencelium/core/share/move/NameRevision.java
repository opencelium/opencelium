package io.opencelium.core.share.move;

/**
 * The key, the name, the name key and the revision number of a stored resource: the fields that the move to a new owner
 * reads, so that the content of the resource stays in the database. The text of the value shows no name, because a log
 * line can show it and a name can hold a value of the resource.
 *
 * @param key      the key of the resource
 * @param name     the name of the resource
 * @param nameKey  the stored name key, which the unique index of the owner compares
 * @param revision the revision number of the stored resource
 */
public record NameRevision(String key, String name, String nameKey, long revision) {

	@Override
	public String toString() {
		return "NameRevision[key=" + key + ", revision=" + revision + "]";
	}

}
