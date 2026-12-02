package io.opencelium.core.setup.files;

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
import java.util.Optional;
import java.util.function.Consumer;

import io.opencelium.core.setup.exit.SetupCancelledException;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/**
 * Writes a file plan so that a failure never leaves a half-written configuration. Every file is first staged as
 * {@code <target>.tmp-<random>} in its target directory, with its content and permissions; only then is each
 * staged file moved onto its target in one atomic step. A file that is in the place of a target is renamed to
 * {@code <target>.bak-<random>} just before that move, so the rollback can put it back as it was, with its
 * permissions. A missing target directory is made. Then the actions of the plan run in order. After the last action
 * each replaced file becomes {@code <target>.bak}, readable by its owner only, in the place of an older one: a batch
 * run has no confirmation, and a file that an operator edited by hand must not vanish. When anything fails, the
 * writer undoes the actions that ran, the failed one included and the last one first, while the files are still in
 * place. Then it deletes the staged files, puts back the files it replaced, deletes the other targets this run moved
 * and the directories it made that are empty again, and throws {@link SetupWriteException} naming the target or the
 * action that failed. A cancel at a question of an action rolls back in the same way and stays a cancel, so the
 * wizard can say that nothing was written.
 */
public final class FilePlanWriter {

	private static final String STAGE_INFIX = ".tmp-";

	private static final String BACKUP_INFIX = ".bak-";

	private static final String BACKUP_SUFFIX = ".bak";

	static final String NO_POSIX_WARNING = "This file system has no POSIX permissions; the files keep the default"
			+ " permissions.";

	private final Consumer<String> warnings;

	private final boolean posixPermissions;

	/**
	 * @param warnings where a warning line goes; the wizard prints it on the console
	 */
	public FilePlanWriter(Consumer<String> warnings) {
		this(warnings, FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
	}

	FilePlanWriter(Consumer<String> warnings, boolean posixPermissions) {
		this.warnings = Objects.requireNonNull(warnings, "warnings");
		this.posixPermissions = posixPermissions;
	}

	/**
	 * @throws SetupWriteException     when a file cannot be written or an action fails; the rollback has run by then
	 * @throws SetupCancelledException when the user cancels at a question of an action; the rollback has run by then
	 */
	public void write(FilePlan plan) {
		write(plan, () -> {
		});
	}

	/**
	 * @param filesInPlace runs when every file is in its place, before the first action
	 * @throws SetupWriteException     when a file cannot be written or an action fails; the rollback has run by then
	 * @throws SetupCancelledException when the user cancels at a question of an action; the actions that ran are
	 *                                 undone and the files rolled back, so nothing is written
	 */
	public void write(FilePlan plan, Runnable filesInPlace) {
		if (plan.isEmpty()) {
			return;
		}
		if (!posixPermissions) {
			warnings.accept(NO_POSIX_WARNING);
		}
		var run = new Run();
		try {
			for (PlannedFile file : plan.files()) {
				run.current = file.path();
				run.stage(file);
			}
			for (PlannedFile file : plan.files()) {
				run.current = file.path();
				run.move(file);
			}
		}
		catch (IOException ex) {
			throw run.rollBack(ex);
		}
		filesInPlace.run();
		List<PlannedAction> started = new ArrayList<>();
		try {
			for (PlannedAction action : plan.actions()) {
				started.add(action);
				action.run();
			}
		}
		catch (SetupActionException ex) {
			List<String> left = started.reversed().stream().map(PlannedAction::undo).flatMap(Optional::stream)
					.toList();
			throw run.rollBack(ex, plan.files().getFirst().path(), left);
		}
		catch (SetupCancelledException ex) {
			started.reversed().stream().map(PlannedAction::undo).flatMap(Optional::stream).forEach(warnings);
			run.undoFiles();
			throw ex;
		}
		run.keepBackups();
	}

	/** What one write has done so far, so the rollback knows what to undo. */
	private final class Run {

		/** The staged file of each target that is not moved yet. */
		private final Map<Path, Path> staged = new LinkedHashMap<>();

		/** The file that was in the place of each replaced target, kept aside until the last move is done. */
		private final Map<Path, Path> backups = new LinkedHashMap<>();

		private final List<Path> moved = new ArrayList<>();

		/** Top down, so the rollback removes them bottom up. */
		private final List<Path> madeDirectories = new ArrayList<>();

		private Path current;

		private void stage(PlannedFile file) throws IOException {
			Path target = file.path().toAbsolutePath();
			makeDirectories(target.getParent());
			// Made with owner-only permissions, so the content is never readable by others, not even briefly.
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

		/**
		 * Renames a regular file at {@code target} to its backup. The backup name is reserved with an empty file
		 * first, so the rename never replaces a file this run did not make.
		 */
		private void keepAside(Path target) throws IOException {
			if (!Files.isRegularFile(target)) {
				return;
			}
			Path absolute = target.toAbsolutePath();
			Path backup = Files.createTempFile(absolute.getParent(), absolute.getFileName() + BACKUP_INFIX, "");
			Files.move(target, backup, ATOMIC_MOVE, REPLACE_EXISTING);
			backups.put(target, backup);
		}

		/**
		 * After the last action: each replaced file becomes {@code <target>.bak}, readable by its owner only before it
		 * gets that name. The old env file holds the old database password, and a file written by hand can be readable
		 * by everyone. A backup that cannot be renamed stays where it is, and the warning names it.
		 */
		private void keepBackups() {
			backups.forEach((target, backup) -> {
				Path kept = target.resolveSibling(target.getFileName() + BACKUP_SUFFIX);
				if (posixPermissions) {
					try {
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
			// A path that exists but is not a directory fails here, naming it.
			Files.createDirectories(directory);
			madeDirectories.addAll(missing);
		}

		private SetupWriteException rollBack(IOException cause) {
			int touched = staged.size() + moved.size();
			return new SetupWriteException(current, cause, touched, undoFiles(), backups);
		}

		/**
		 * @param firstFile the first file of the plan, where the report sends the user to look
		 * @param left      what the undo of the actions could not remove
		 */
		private SetupWriteException rollBack(SetupActionException failure, Path firstFile, List<String> left) {
			int touched = staged.size() + moved.size();
			return new SetupWriteException(failure.getMessage(), firstFile, failure, touched, undoFiles(), backups,
					left);
		}

		/** @return how many of the staged and moved files are deleted or put back */
		private int undoFiles() {
			int undone = 0;
			for (Path file : staged.values()) {
				undone += delete(file) ? 1 : 0;
			}
			for (Path file : moved) {
				undone += (backups.containsKey(file) ? restore(file) : delete(file)) ? 1 : 0;
			}
			for (Path directory : madeDirectories.reversed()) {
				delete(directory);
			}
			return undone;
		}

		/** Puts the previous file back in the place of {@code target}; when that fails, its backup stays. */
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
