package dev.murmur.crypto;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.NamedParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.XECPublicKeySpec;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.KeyAgreement;

/**
 * This player's long-term identity: an X25519 key pair for pairwise key agreement and an Ed25519 key pair
 * for signing every message. All from the JDK (no third-party code).
 */
public final class Identity implements MessageCrypto.Signer {
	private static final byte[] PAIR_LABEL = "murmur/v2/pair-context".getBytes(StandardCharsets.US_ASCII);

	private final PrivateKey xPrivate;
	private final PrivateKey edPrivate;
	private final byte[] xPublic;
	private final byte[] edPublic;

	private Identity(PrivateKey xPrivate, PrivateKey edPrivate, byte[] xPublic, byte[] edPublic) {
		this.xPrivate = xPrivate;
		this.edPrivate = edPrivate;
		this.xPublic = xPublic.clone();
		this.edPublic = edPublic.clone();
	}

	public static Identity generate() {
		try {
			KeyPair x = KeyPairGenerator.getInstance("X25519").generateKeyPair();
			KeyPair ed = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
			return new Identity(x.getPrivate(), ed.getPrivate(), raw(x.getPublic(), PublicIdentity.X25519_X509_PREFIX),
					raw(ed.getPublic(), PublicIdentity.ED25519_X509_PREFIX));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("X25519/Ed25519 unavailable", e);
		}
	}

	/**
	 * Restores an identity from stored PKCS#8 private keys and raw public keys, and checks that the
	 * public keys really belong to the private keys (so a corrupted keystore can't produce a broken identity).
	 */
	public static Identity restore(byte[] xPrivatePkcs8, byte[] edPrivatePkcs8, byte[] xPublic, byte[] edPublic) {
		try {
			PrivateKey xp = KeyFactory.getInstance("XDH").generatePrivate(new PKCS8EncodedKeySpec(xPrivatePkcs8));
			PrivateKey ep = KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(edPrivatePkcs8));
			Identity id = new Identity(xp, ep, xPublic, edPublic);
			id.selfCheck();
			return id;
		} catch (GeneralSecurityException e) {
			throw new IllegalArgumentException("invalid stored identity", e);
		}
	}

	private void selfCheck() throws GeneralSecurityException {
		// Ed25519: sign and verify with the stored public key.
		byte[] probe = "murmur/self-check".getBytes(StandardCharsets.US_ASCII);
		PublicIdentity pub = publicIdentity("Self", new UUID(0, 0));
		if (!pub.verify(probe, sign(probe))) {
			throw new GeneralSecurityException("Ed25519 key mismatch");
		}
		// X25519: X25519(k, 9) is the public key.
		KeyAgreement ka = KeyAgreement.getInstance("XDH");
		ka.init(xPrivate);
		PublicKey base = KeyFactory.getInstance("XDH")
				.generatePublic(new XECPublicKeySpec(NamedParameterSpec.X25519, BigInteger.valueOf(9)));
		ka.doPhase(base, true);
		byte[] derived = ka.generateSecret();
		boolean ok = MessageDigest.isEqual(derived, xPublic);
		Arrays.fill(derived, (byte) 0);
		if (!ok) {
			throw new GeneralSecurityException("X25519 key mismatch");
		}
	}

	public byte[] xPrivatePkcs8() {
		return xPrivate.getEncoded();
	}

	public byte[] edPrivatePkcs8() {
		return edPrivate.getEncoded();
	}

	public byte[] xPublic() {
		return xPublic.clone();
	}

	public byte[] edPublic() {
		return edPublic.clone();
	}

	public PublicIdentity publicIdentity(String name, UUID uuid) {
		return new PublicIdentity(name, uuid, xPublic, edPublic);
	}

	public String fingerprint() {
		return publicIdentity("Self", new UUID(0, 0)).fingerprint();
	}

	@Override
	public byte[] sign(byte[] data) {
		try {
			Signature sig = Signature.getInstance("Ed25519");
			sig.initSign(edPrivate);
			sig.update(data);
			return sig.sign();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("Ed25519 signing failed", e);
		}
	}

	/** Verifies a signature made by this identity (used for our own echoed messages). */
	public boolean verifyOwn(byte[] data, byte[] signature) {
		return publicIdentity("Self", new UUID(0, 0)).verify(data, signature);
	}

	/**
	 * Derives the pairwise channel with a contact: X25519 shared secret, then HKDF bound to both
	 * identities' public keys in canonical order. Both sides get the same channel.
	 */
	public ChannelKeys pairChannel(PublicIdentity peer) {
		byte[] shared = null;
		try {
			KeyAgreement ka = KeyAgreement.getInstance("XDH");
			ka.init(xPrivate);
			ka.doPhase(peer.xPublicKey(), true);
			shared = ka.generateSecret();
			if (isAllZero(shared)) {
				throw new IllegalArgumentException("weak peer key");
			}
			byte[] mine = PublicIdentity.concat(xPublic, edPublic);
			byte[] theirs = PublicIdentity.concat(peer.x25519(), peer.ed25519());
			boolean mineFirst = Arrays.compareUnsigned(mine, theirs) <= 0;
			byte[] context = PublicIdentity.concat(PAIR_LABEL,
					PublicIdentity.concat(mineFirst ? mine : theirs, mineFirst ? theirs : mine));
			return ChannelKeys.pair(shared, context, peer.name());
		} catch (GeneralSecurityException e) {
			throw new IllegalArgumentException("key agreement failed", e);
		} finally {
			if (shared != null) {
				Arrays.fill(shared, (byte) 0);
			}
		}
	}

	private static boolean isAllZero(byte[] b) {
		int acc = 0;
		for (byte x : b) {
			acc |= x;
		}
		return acc == 0;
	}

	private static byte[] raw(PublicKey key, byte[] prefix) {
		byte[] enc = key.getEncoded();
		if (enc.length != prefix.length + 32 || !Arrays.equals(Arrays.copyOf(enc, prefix.length), prefix)) {
			throw new IllegalStateException("unexpected public key encoding");
		}
		return Arrays.copyOfRange(enc, prefix.length, enc.length);
	}

	@Override
	public String toString() {
		return "Identity[" + fingerprint() + "]";
	}
}
