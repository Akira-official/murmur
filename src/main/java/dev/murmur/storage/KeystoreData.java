package dev.murmur.storage;

import java.util.ArrayList;
import java.util.List;

/** JSON model of the keystore's encrypted contents. SECRET. Plain fields for Gson. */
public final class KeystoreData {
	public static final int CURRENT_VERSION = 1;

	public int version = CURRENT_VERSION;
	public IdentityData identity;
	public List<GroupKeyData> groupKeys = new ArrayList<>();
	public List<ContactData> contacts = new ArrayList<>();

	public static final class IdentityData {
		/** base64url PKCS#8 */
		public String x25519Private;
		/** base64url PKCS#8 */
		public String ed25519Private;
		/** base64url raw 32 bytes */
		public String x25519Public;
		/** base64url raw 32 bytes */
		public String ed25519Public;
	}

	public static final class GroupKeyData {
		/** Export form, murmur-key-v1:... */
		public String key;
		public String label;
		public boolean primary;
		public long createdAt;
	}

	public static final class ContactData {
		/** Export form, murmur-id-v1:... */
		public String identity;
		/** True once the user confirmed the fingerprint out-of-band. */
		public boolean verified;
		public long addedAt;
	}
}
