package io.opencelium.startup.setup.files;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import io.opencelium.startup.setup.exit.SetupCancelledException;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

public final class FilePlanWriter {

	private static final String STAGE_INFIX = ".tmp-";

	private static final String BACKUP_INFIX = ".bak-";

	private static final String BACKUP_SUFFIX = ".bak";

	static final String NO_POSIX_WARNING = "This file system has no POSIX permissions; the files keep the default"
			+ " permissions.";

	private final Consumer<String> warnings;

	private final boolean posixPermissions;

	public FilePlanWriter(Consumer<String> warnings) {
		this(warnings, FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
	}

	FilePlanWriter(Consumer<String> warnings, boolean posixPermissions) {
		this.warnings = Objects.requireNonNull(warnings, "warnings");
		this.posixPermissions = posixPermissions;
	}

	public void write(FilePlan plan) {
		write(plan, () -> {
		});
	}

	public void write(FilePlan plan, Runnable filesInPlace) {
		if (plan.isEmpty()) {
			return;
		}
		if (!posixPermissions) {
			warnings.accept(NO_POSIX_WARNING);
		}
		var run = new Run();
		List<PlannedAction> started = new ArrayList<>();
		try {
			for (PlannedFile file : plan.files()) {
				run.current = file.path();
				run.stage(file);
			}
			for (PlannedFile file : plan.files()) {
				run.current = file.path();
				run.move(file);
			}
			filesInPlace.run();
			for (PlannedAction action : plan.actions()) {
				started.add(action);
				action.run();
			}
		}
		catch (IOException ex) {
			throw run.rollBack(ex);
		}
		catch (SetupActionException ex) {
			throw run.rollBack(ex.getMessage(), ex, undo(started));
		}
		catch (SetupCancelledException ex) {
			List<String> left = undo(started);
			left.forEach(warnings);
			run.undoFiles();
			throw left.isEmpty() ? ex : new SetupCancelledException("Setup cancelled.");
		}
		// Also an Error, because the console throws an IOError when it cannot read an answer.
		catch (RuntimeException | Error ex) {
			throw run.rollBack("The setup stopped with an unexpected error: " + ex.getClass().getSimpleName()
					+ placeOf(ex) + ".", ex, undo(started));
		}
		run.keepBackups();
	}

	/** Gives what is left. An undo that fails must not stop the next undo and the rollback of the files. */
	private static List<String> undo(List<PlannedAction> started) {
		List<String> left = new ArrayList<>();
		for (PlannedAction action : started.reversed()) {
			try {
				action.undo().ifPresent(left::add);
			}
			catch (RuntimeException | Error ex) {
				left.add("Cannot undo \"" + action.description() + "\": " + ex.getClass().getSimpleName()
						+ ". Please check it by hand.");
			}
		}
		return left;
	}

	/** For a bug report, because no log has the stack trace. A frame has no text of the exception, so no secret. */
	private static String placeOf(Throwable unexpected) {
		StackTraceElement[] frames = unexpected.getStackTrace();
		return frames.length == 0 ? "" : " at " + frames[0];
	}

	private final class Run {

		private final Map<Path, Path> staged = new LinkedHashMap<>();

		private final Map<Path, Path> backups = new LinkedHashMap<>();

		private final List<Path> moved = new ArrayList<>();

		private final List<Path> madeDirectories = new ArrayList<>();

		private Path current;

		private void stage(PlannedFile file) throws IOException {
			Path target = file.path().toAbsolutePath();
			makeDirectories(target.getParent());
			// In the directory of the target, because an atomic move works only in 1 file system. On a POSIX file
			// system, the file has owner-only permissions from its creation, so that no other user can read the
			// content, not even for a moment.
			Path stagedFile = Files.createTempFile(target.getParent(), target.getFileName() + STAGE_INFIX, "");
			staged.put(file.path(), stagedFile);
			Files.writeString(stagedFile, file.content());
			if (posixPermissions) {
				Files.setPosixFilePermissions(stagedFile, file.permissions());
			}
		}

		private void move(PlannedFile file) throws IOException {
			keepAside(file.path());
			Files.move(staged.get(file.path()), file.path(), ATOMIC_MOVE, REPLACE_EXISTING);
			staged.remove(file.path());
			moved.add(file.path());
		}

		private void keepAside(Path target) throws IOException {
			if (!Files.isRegularFile(target)) {
				return;
			}
			Path absolute = target.toAbsolutePath();
			// The empty file reserves the name, so that the rename never replaces a file that this run did not make.
			Path backup = Files.createTempFile(absolute.getParent(), absolute.getFileName() + BACKUP_INFIX, "");
			Files.move(target, backup, ATOMIC_MOVE, REPLACE_EXISTING);
			backups.put(target, backup);
		}

		private void keepBackups() {
			backups.forEach((target, backup) -> {
				Path kept = target.resolveSibling(target.getFileName() + BACKUP_SUFFIX);
				if (posixPermissions) {
					try {
						// The old env file holds the old database password, and a file that a person wrote can be
						// readable by everyone.
						Files.setPosixFilePermissions(backup, PlannedFile.OWNER_ONLY);
					}
					catch (IOException ex) {
						warnings.accept("Cannot make the previous " + target + " readable by its owner only; please"
								+ " check the permissions of " + kept + ".");
					}
				}
				try {
					Files.move(backup, kept, ATOMIC_MOVE, REPLACE_EXISTING);
				}
				catch (IOException ex) {
					warnings.accept("Cannot rename the previous " + target + " to " + kept + "; it is kept at " + backup
							+ ".");
				}
			});
		}

		private void makeDirectories(Path directory) throws IOException {
			Deque<Path> missing = new ArrayDeque<>();
			for (Path dir = directory; dir != null && !Files.exists(dir); dir = dir.getParent()) {
				missing.push(dir);
			}
			Files.createDirectories(directory);
			madeDirectories.addAll(missing);
		}

		private SetupWriteException rollBack(IOException cause) {
			int touched = staged.size() + moved.size();
			return new SetupWriteException(current, cause, touched, undoFiles(), backups);
		}

		private SetupWriteException rollBack(String message, Throwable failure, List<String> left) {
			int touched = staged.size() + moved.size();
			return new SetupWriteException(message, current, failure, touched, undoFiles(), backups, left);
		}

		private int undoFiles() {
			int undone = 0;
			for (Path file : staged.values()) {
				undone += delete(file) ? 1 : 0;
			}
			for (Path file : moved) {
				if (!backups.containsKey(file)) {
					undone += delete(file) ? 1 : 0;
				}
			}
			// Not only for the moved files: a move can fail after it kept the old file aside.
			for (Path target : List.copyOf(backups.keySet())) {
				boolean restored = restore(target);
				undone += restored && moved.contains(target) ? 1 : 0;
			}
			for (Path directory : madeDirectories.reversed()) {
				delete(directory);
			}
			return undone;
		}

		private boolean restore(Path target) {
			try {
				Files.move(backups.get(target), target, ATOMIC_MOVE, REPLACE_EXISTING);
				backups.remove(target);
				return true;
			}
			catch (IOException ex) {
				return false;
			}
		}

	}

	/** A directory that is not empty stays, as does anything that cannot be deleted; the report counts the rest. */
	private static boolean delete(Path path) {
		try {
			Files.deleteIfExists(path);
			return true;
		}
		catch (IOException ex) {
			return false;
		}
	}

}
