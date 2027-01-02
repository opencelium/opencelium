package io.opencelium.execution.heartbeat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.files.PrivateFiles;
import io.opencelium.execution.secrets.CorePublicKeyCheck;

/// The one owner of the file `worker.state`: each write replaces the full file, so 2 owners would lose a value of the other.
public final class WorkerStateFile {

	private static final String FILE_NAME = "worker.state";

	private final Path file;

	private long number;

	private byte @Nullable [] coreKey;

	/// The file has 1 line with the last number of a heartbeat, and then 1 line with the public key of core, if the worker
	/// keeps one.
	public WorkerStateFile(Path dataDirectory) {
		this.file = dataDirectory.resolve(FILE_NAME);
		if (Files.notExists(file)) {
			return;
		}
		try {
			String content = Files.readString(file, StandardCharsets.US_ASCII);
			List<String> lines = content.lines().toList();
			// A file that was cut off has no line feed at its end.
			if (!content.endsWith("\n") || lines.size() > 2) {
				throw damaged();
			}
			number = Long.parseLong(lines.getFirst());
			if (lines.size() == 2) {
				coreKey = Base64.getDecoder().decode(lines.getLast());
				if (!CorePublicKeyCheck.isPublicKeyOfACore(coreKey)) {
					throw damaged();
				}
			}
		}
		// Without the cause: the text of the exception can hold the content of the file.
		catch (IOException | IllegalArgumentException ex) {
			throw damaged();
		}
	}

	/// 0 before the first heartbeat.
	synchronized long number() {
		return number;
	}

	synchronized byte @Nullable [] coreKey() {
		return coreKey;
	}

	synchronized void keepNumber(long next) {
		write(next, coreKey);
		number = next;
	}

	/// False when the worker keeps a public key already: only the first one counts.
	synchronized boolean keepFirstCoreKey(byte[] key) {
		if (coreKey != null) {
			return false;
		}
		write(number, key);
		coreKey = key;
		return true;
	}

	private void write(long next, byte @Nullable [] key) {
		String content = next + "\n" + (key == null ? "" : Base64.getEncoder().encodeToString(key) + "\n");
		try {
			PrivateFiles.replace(file, content.getBytes(StandardCharsets.US_ASCII));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private WorkerStateException damaged() {
		return new WorkerStateException("The file " + file
				+ " with the last heartbeat number and the public key of core cannot be read, or it is damaged.");
	}

}
