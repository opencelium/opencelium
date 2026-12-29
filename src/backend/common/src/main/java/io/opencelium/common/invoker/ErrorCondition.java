package io.opencelium.common.invoker;

public record ErrorCondition(String path, Boolean exists, String equals, String contains) {

	/** Also without the path: a filter in it can hold a credential. */
	@Override
	public String toString() {
		return "ErrorCondition[path=" + ModelSupport.masked(path) + ", exists=" + exists + ", equals="
				+ ModelSupport.masked(equals) + ", contains=" + ModelSupport.masked(contains) + "]";
	}

}
