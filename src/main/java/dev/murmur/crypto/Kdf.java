package dev.murmur.crypto;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

/**
 * Argon2id password hashing (RFC 9106) via BouncyCastle's lightweight API. Slow on purpose: always call it
 * off the game thread.
 */
public final class Kdf {
	/** Defaults: 64 MiB, 3 passes, 1 lane (RFC 9106 "second recommended" profile). */
	public record Params(int memoryKiB, int iterations, int parallelism) {
		public static final Params DEFAULT = new Params(64 * 1024, 3, 1);

		/** Bounds used when reading a keystore, so a crafted file can't demand absurd resources. */
		public boolean isSane() {
			return memoryKiB >= 8 * 1024 && memoryKiB <= 1024 * 1024 && iterations >= 1 && iterations <= 20
					&& parallelism >= 1 && parallelism <= 8;
		}
	}

	private Kdf() {
	}

	public static byte[] argon2id(char[] password, byte[] salt, Params params, int outLen) {
		Argon2Parameters p = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
				.withVersion(Argon2Parameters.ARGON2_VERSION_13)
				.withMemoryAsKB(params.memoryKiB())
				.withIterations(params.iterations())
				.withParallelism(params.parallelism())
				.withSalt(salt)
				.build();
		Argon2BytesGenerator gen = new Argon2BytesGenerator();
		gen.init(p);
		byte[] out = new byte[outLen];
		gen.generateBytes(password, out);
		return out;
	}
}
