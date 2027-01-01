package io.opencelium.core.workflow.legacy;

/// A field binding fills a method without a body, so core cannot know the other fields of that body.
final class IncompleteOldTemplateException extends RuntimeException {

	private final String index;

	private final String step;

	IncompleteOldTemplateException(OldStep method) {
		this.index = TextCut.forAnError((String) method.fields().get("index"));
		this.step = TextCut.forAnError(method.title());
	}

	String index() {
		return index;
	}

	String step() {
		return step;
	}

}
