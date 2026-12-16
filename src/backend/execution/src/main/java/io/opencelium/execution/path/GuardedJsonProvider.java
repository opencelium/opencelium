package io.opencelium.execution.path;

import java.util.Collection;

import com.jayway.jsonpath.spi.json.JsonSmartJsonProvider;

/**
 * The default JSON provider of Jayway, which reads the maps and the lists that the body gives, with a check of the
 * limits of the evaluation in each access of the walk. A path such as {@code $..*..*..name} on a deep document makes a
 * number of accesses that grows with the power of the depth, and the walk of Jayway has no limit of its own. The
 * exception that the check gives is no failure of the path: {@link ReadableResponse} reads it as the end of a limit.
 * The provider holds no part of the document.
 */
final class GuardedJsonProvider extends JsonSmartJsonProvider {

	private final EvaluationGuard guard;

	GuardedJsonProvider(EvaluationGuard guard) {
		this.guard = guard;
	}

	@Override
	public boolean isArray(Object obj) {
		guard.check();
		return super.isArray(obj);
	}

	@Override
	public boolean isMap(Object obj) {
		guard.check();
		return super.isMap(obj);
	}

	@Override
	public int length(Object obj) {
		guard.check();
		return super.length(obj);
	}

	@Override
	public Iterable<?> toIterable(Object obj) {
		guard.check();
		return super.toIterable(obj);
	}

	@Override
	public Collection<String> getPropertyKeys(Object obj) {
		guard.check();
		return super.getPropertyKeys(obj);
	}

	@Override
	public Object getArrayIndex(Object obj, int idx) {
		guard.check();
		return super.getArrayIndex(obj, idx);
	}

	@Override
	public Object getMapValue(Object obj, String key) {
		guard.check();
		return super.getMapValue(obj, key);
	}

	@Override
	public void setArrayIndex(Object array, int index, Object newValue) {
		guard.check();
		super.setArrayIndex(array, index, newValue);
	}

	@Override
	public Object unwrap(Object obj) {
		guard.check();
		return super.unwrap(obj);
	}

}
