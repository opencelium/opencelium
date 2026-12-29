package io.opencelium.core.share.move;

public record NameRevision(String key, String name, String nameKey, long revision) {

	/** Without the name: a log line can show this text, and a name can hold a value of the resource. */
	@Override
	public String toString() {
		return "NameRevision[key=" + key + ", revision=" + revision + "]";
	}

}
