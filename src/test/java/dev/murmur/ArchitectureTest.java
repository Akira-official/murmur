package dev.murmur;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Enforces the plan's rules: crypto/codec stay game-free, and no code logs secrets. */
class ArchitectureTest {
	private static final Path SRC = Path.of("src/main/java/dev/murmur");

	private static List<Path> javaFiles(Path dir) throws IOException {
		try (Stream<Path> s = Files.walk(dir)) {
			return s.filter(p -> p.toString().endsWith(".java")).toList();
		}
	}

	@Test
	void cryptoAndCodecHaveNoGameDependencies() throws IOException {
		Pattern forbidden = Pattern.compile("^import\\s+(static\\s+)?(net\\.minecraft|net\\.fabricmc|com\\.mojang|org\\.slf4j)\\.",
				Pattern.MULTILINE);
		List<String> offenders = new ArrayList<>();
		for (String pkg : List.of("crypto", "codec")) {
			for (Path p : javaFiles(SRC.resolve(pkg))) {
				if (forbidden.matcher(Files.readString(p)).find()) {
					offenders.add(p.toString());
				}
			}
		}
		assertTrue(offenders.isEmpty(), "game/logging imports in pure packages: " + offenders);
	}

	@Test
	void noPrintingOrLoggingOfSecretsAnywhere() throws IOException {
		// Crude but effective grep test: no stdout/stderr, no stack trace dumps, and logger calls never
		// mention key/text/plaintext/payload variables.
		Pattern print = Pattern.compile("System\\.(out|err)|printStackTrace");
		// Matches logger calls whose *arguments* (after the format string) reference secret-ish variables.
		Pattern secretLog = Pattern.compile(
				"LOGGER\\.\\w+\\(\"[^\"]*\"\\s*,[^;]*\\b(key|groupKey|text|raw|plain|payload|export|secret|line|message|decoded)\\b[^;]*\\);");
		List<String> offenders = new ArrayList<>();
		for (Path p : javaFiles(SRC)) {
			String src = Files.readString(p);
			if (print.matcher(src).find() || secretLog.matcher(src).find()) {
				offenders.add(p.toString());
			}
		}
		assertTrue(offenders.isEmpty(), "possible secret logging in: " + offenders);
	}
}
