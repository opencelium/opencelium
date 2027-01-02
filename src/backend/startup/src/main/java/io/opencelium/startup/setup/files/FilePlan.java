package io.opencelium.startup.setup.files;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class FilePlan {

	private final List<PlannedFile> files = new ArrayList<>();

	private final List<PlannedAction> actions = new ArrayList<>();

	public void add(PlannedFile file) {
		requireNew(file.path());
		files.add(file);
	}

	public void add(PlannedAction action) {
		actions.add(action);
	}

	public List<PlannedFile> files() {
		return List.copyOf(files);
	}

	public List<PlannedAction> actions() {
		return List.copyOf(actions);
	}

	public boolean isEmpty() {
		return files.isEmpty() && actions.isEmpty();
	}

	private void requireNew(Path path) {
		if (files.stream().anyMatch(planned -> planned.path().equals(path))) {
			throw new IllegalArgumentException(path + " is already planned.");
		}
	}

}
