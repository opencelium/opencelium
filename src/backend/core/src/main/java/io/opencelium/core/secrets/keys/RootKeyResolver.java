package io.opencelium.core.secrets.keys;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.modulith.NamedInterface;

import io.opencelium.core.config.BootstrapPropertyException;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;

@NamedInterface(name = "root-key", propagate = false)
public final class RootKeyResolver {

	public static final String ENV_VARIABLE = "OC_MASTER_KEY";

	public static final String DATA_DIR_FILE_NAME = "master.key";

	/**
	 * A master key or a long part of one: only characters of base64, with a capital letter and a digit or a sign, or
	 * with 4 capital letters. A path seldom has both. The backslash is the {@code /} of a key on Windows.
	 */
	private static final Pattern LOOKS_LIKE_KEY = Pattern
			.compile("(?=.*[A-Z])(?=.*[0-9+=]|(?:[^A-Z]*[A-Z]){4})[A-Za-z0-9+/\\\\=]{20,}");

	/**
	 * The line break of a copy, the quotes that {@code docker run --env-file} keeps, the prefix {@code file:} of the
	 * setup file, and the drive that Windows puts before a key that starts with {@code /}.
	 */
	private static final Pattern NOT_OF_THE_KEY = Pattern.compile("^[\\s\"']*(?:file|[A-Za-z]):|[\\s\"']");

	private static final String KEY_FORMAT = "The master key is the base64 of exactly 32 random bytes,"
			+ " for example the output of: openssl rand -base64 32";

	private static final Log log = LogFactory.getLog(RootKeyResolver.class);

	private final DeploymentMode mode;

	private final Function<String, String> environment;

	private final Optional<Path> masterKeyFile;

	private final Path dataDirFile;

	private final RootKeyGenerator generator;

	public RootKeyResolver(DeploymentMode mode, Function<String, String> environment, Optional<Path> masterKeyFile,
			Path dataDir, RootKeyGenerator generator) {
		this.mode = mode;
		this.environment = environment;
		this.masterKeyFile = masterKeyFile;
		this.dataDirFile = dataDir.resolve(DATA_DIR_FILE_NAME);
		this.generator = generator;
	}

	RootKey resolve(BooleanSupplier wrappedDeksExist) {
		Optional<RootKey> found = load();
		if (found.isPresent()) {
			RootKey key = found.get();
			log.info("Master key loaded from " + location(key.source()) + " (key id " + key.id() + ")");
			return key;
		}
		String missing = "No master key was found: " + ENV_VARIABLE + " is not set, "
				+ OpenCeliumProperties.MASTER_KEY_FILE + " is not set, and " + dataDirFile + " does not exist.";
		if (!mode.generatesMasterKey()) {
			throw new BootstrapPropertyException(OpenCeliumProperties.MASTER_KEY_FILE, missing + " In "
					+ mode.propertyValue() + " mode no key is generated: every node must start with the same key.",
					"Set " + ENV_VARIABLE + ", or point " + OpenCeliumProperties.MASTER_KEY_FILE
							+ " at the key file, then start again. " + KEY_FORMAT, null);
		}
		if (wrappedDeksExist.getAsBoolean()) {
			throw KeyStartupException.restoreOrReset(missing
					+ " The database already holds encrypted data keys, so no new key is generated.");
		}
		RootKey key = generate();
		log.warn(backupWarning(dataDirFile));
		return key;
	}

	public Optional<RootKeySource> probe() {
		return load().map(key -> {
			try (key) {
				return key.source();
			}
		});
	}

	/** The result never quotes {@code value}: it can be a master key. */
	public static Optional<String> textProblem(String value, String what) {
		byte[] text = value.getBytes(StandardCharsets.US_ASCII);
		try {
			Arrays.fill(decode(text, what), (byte) 0);
			return Optional.empty();
		}
		catch (IllegalArgumentException ex) {
			return Optional.of(ex.getMessage() + ".");
		}
		finally {
			Arrays.fill(text, (byte) 0);
		}
	}

	public static Optional<String> fileProblem(Path file) {
		try {
			fromFile(file, RootKeySource.FILE, OpenCeliumProperties.MASTER_KEY_FILE, null).close();
			return Optional.empty();
		}
		catch (BootstrapPropertyException ex) {
			return Optional.of(ex.getMessage());
		}
	}

	private Optional<RootKey> load() {
		String fromEnvironment = environment.apply(ENV_VARIABLE);
		if (fromEnvironment != null && masterKeyFile.isPresent()) {
			throw new BootstrapPropertyException(OpenCeliumProperties.MASTER_KEY_FILE,
					"Both " + ENV_VARIABLE + " and " + OpenCeliumProperties.MASTER_KEY_FILE + " are set;"
							+ " the master key must come from exactly one of them.",
					"Unset " + ENV_VARIABLE + " or remove " + OpenCeliumProperties.MASTER_KEY_FILE + ", then start again.",
					null);
		}
		if (fromEnvironment != null) {
			return Optional.of(fromEnvironment(fromEnvironment));
		}
		if (masterKeyFile.isPresent()) {
			return Optional.of(fromFile(masterKeyFile.get(), RootKeySource.FILE, OpenCeliumProperties.MASTER_KEY_FILE,
					"Point " + OpenCeliumProperties.MASTER_KEY_FILE + " at the master key file, then start again. "
							+ KEY_FORMAT));
		}
		if (Files.exists(dataDirFile)) {
			return Optional.of(fromFile(dataDirFile, RootKeySource.DATA_DIR, OpenCeliumProperties.DATA_DIR,
					"Restore " + dataDirFile + " from your backup, then start again. Only on a fresh install without"
							+ " stored secrets may you delete it instead, so that a new key is generated."));
		}
		return Optional.empty();
	}

	private static RootKey fromEnvironment(String value) {
		byte[] text = value.getBytes(StandardCharsets.US_ASCII);
		try {
			byte[] material = decode(text, ENV_VARIABLE);
			return new RootKey(RootKey.INITIAL_ID, RootKeySource.ENV, material);
		}
		catch (IllegalArgumentException ex) {
			throw new BootstrapPropertyException(ENV_VARIABLE, ex.getMessage() + ".",
					"Set " + ENV_VARIABLE + " to the original master key, or unset it. " + KEY_FORMAT, null);
		}
		finally {
			Arrays.fill(text, (byte) 0);
		}
	}

	private static RootKey fromFile(Path file, RootKeySource source, String property, String action) {
		if (!Files.exists(file) && looksLikeKey(file)) {
			throw new BootstrapPropertyException(property, "The master key file does not exist. The value looks like a"
					+ " master key, not a path, so it is not shown.",
					"Give a master key in " + ENV_VARIABLE + " and remove " + property + ", or point " + property
							+ " at the master key file, then start again. " + KEY_FORMAT, null);
		}
		if (!Files.isRegularFile(file)) {
			throw new BootstrapPropertyException(property, "Master key file " + file
					+ (Files.exists(file) ? " is not a regular file." : " does not exist."), action, null);
		}
		byte[] text;
		try {
			text = Files.readAllBytes(file);
		}
		catch (IOException ex) {
			throw new BootstrapPropertyException(property, "Master key file " + file + (ex instanceof AccessDeniedException
					? " cannot be read by this user." : " cannot be read: " + ex + "."), action, ex);
		}
		try {
			return new RootKey(RootKey.INITIAL_ID, source, decode(text, "Master key file " + file));
		}
		catch (IllegalArgumentException ex) {
			throw new BootstrapPropertyException(property, ex.getMessage() + ".", action, null);
		}
		finally {
			Arrays.fill(text, (byte) 0);
		}
	}

	private static boolean looksLikeKey(Path file) {
		// The start makes an absolute path of the value.
		Path workingDirectory = Path.of("").toAbsolutePath();
		Path asWritten = file.startsWith(workingDirectory) ? workingDirectory.relativize(file) : file;
		return LOOKS_LIKE_KEY.matcher(NOT_OF_THE_KEY.matcher(asWritten.toString()).replaceAll("")).matches();
	}

	private static byte[] decode(byte[] text, String what) {
		byte[] trimmed = strip(text);
		try {
			if (trimmed.length == 0) {
				throw new IllegalArgumentException(what + " is empty");
			}
			byte[] key;
			try {
				key = Base64.getDecoder().decode(trimmed);
			}
			catch (IllegalArgumentException ex) {
				// Not attached as cause: the decoder's message quotes the offending character.
				throw new IllegalArgumentException(what + " is not valid base64");
			}
			if (key.length != RootKey.LENGTH) {
				Arrays.fill(key, (byte) 0);
				throw new IllegalArgumentException(
						what + " decodes to " + key.length + " bytes, expected " + RootKey.LENGTH);
			}
			return key;
		}
		finally {
			Arrays.fill(trimmed, (byte) 0);
		}
	}

	private static byte[] strip(byte[] text) {
		int from = 0;
		int to = text.length;
		while (from < to && Character.isWhitespace(text[from])) {
			from++;
		}
		while (to > from && Character.isWhitespace(text[to - 1])) {
			to--;
		}
		return Arrays.copyOfRange(text, from, to);
	}

	private RootKey generate() {
		try {
			return generator.generate(dataDirFile);
		}
		catch (IOException ex) {
			throw new BootstrapPropertyException(OpenCeliumProperties.DATA_DIR,
					"Cannot write a new master key to " + dataDirFile + ": " + ex + ".", ex);
		}
	}

	private String location(RootKeySource source) {
		return switch (source) {
			case ENV -> "environment variable " + ENV_VARIABLE;
			case FILE -> masterKeyFile.orElseThrow() + " (" + OpenCeliumProperties.MASTER_KEY_FILE + ")";
			case DATA_DIR, GENERATED -> dataDirFile.toString();
		};
	}

	private static String backupWarning(Path file) {
		List<String> lines = List.of(
				"BACK UP THIS FILE NOW, and keep the copy off this server.",
				"It decrypts every secret OpenCelium stores. If it is lost,",
				"the secrets are lost too: a new key cannot read them.");
		int width = lines.stream().mapToInt(String::length).max().orElseThrow();
		String border = "+" + "-".repeat(width + 2) + "+";
		var box = new StringBuilder("A new master key was generated: ").append(file).append('\n').append(border)
				.append('\n');
		lines.forEach(line -> box.append("| ").append(line).append(" ".repeat(width - line.length())).append(" |\n"));
		return box.append(border).toString();
	}

}
